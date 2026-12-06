"""
Synthetic frame pairs with exact ground truth.

This is not gameplay footage. It is a procedural scene built so that the correct answer at t=0.5 is
known exactly: two depth layers, each with its own constant velocity, composited at time t by
sampling each layer at the position its motion puts it. Where the moving foreground uncovers
background, the midframe contains a region present in neither input frame — a real disocclusion,
which is the case a frame interpolator has to get right and the case a naive blend smears.

Because the scene is analytic, `render(t)` is exact for any t. That is the whole point: the training
target is not an estimate.

Limitations, stated plainly:
  * No real footage, no real camera, no lighting changes, no motion blur, no compression artefacts.
  * Two layers only. Real scenes have many, and the hard errors live at multiple depth boundaries.
  * Constant velocity per layer, so no acceleration.
A model trained here will score lower on real footage. Any number this produces should be read as
"it learned this distribution", not "it will look like this in a game".
"""

from __future__ import annotations

import numpy as np

W = 128          # width of a rendered frame
H = 96           # height
SS = 2           # supersample factor for edge quality when rasterising the foreground mask


def _texture(rng: np.random.Generator, w: int = 512, h: int = 512) -> np.ndarray:
    """A natural-ish texture: multi-octave value noise plus hard edges.

    Hard edges matter: a bilinear interpolator's failures are most visible on them, and a network
    trained only on smooth noise will look better than it is.
    """
    out = np.zeros((h, w, 3), np.float64)
    base = rng.random((h // 64 + 2, w // 64 + 2, 3))
    for octave, weight in enumerate((0.55, 0.27, 0.13, 0.05)):
        cells = 2 ** octave
        grid = rng.random((h // 8 * cells // cells + 2, w // 8 * cells // cells + 2, 3))
        # bilinear upsample this octave to full size
        gh, gw = grid.shape[0], grid.shape[1]
        ys = np.linspace(0, gh - 1.001, h)
        xs = np.linspace(0, gw - 1.001, w)
        y0 = ys.astype(int); x0 = xs.astype(int)
        fy = (ys - y0)[:, None, None]; fx = (xs - x0)[None, :, None]
        g00 = grid[y0][:, x0]; g01 = grid[y0][:, x0 + 1]
        g10 = grid[y0 + 1][:, x0]; g11 = grid[y0 + 1][:, x0 + 1]
        top = g00 * (1 - fx) + g01 * fx
        bot = g10 * (1 - fx) + g11 * fx
        out += weight * (top * (1 - fy) + bot * fy)
    # a few hard-edged rectangles, so there are straight lines to smear
    for _ in range(rng.integers(4, 9)):
        x0 = rng.integers(0, w - 40); y0 = rng.integers(0, h - 40)
        x1 = x0 + rng.integers(12, 60); y1 = y0 + rng.integers(12, 60)
        out[y0:y1, x0:x1] = rng.random(3) * 0.6 + 0.2
    return np.clip(out, 0, 1)


def _foreground_mask(rng: np.random.Generator, w: int, h: int) -> np.ndarray:
    """A soft-edged blob: a disc or rounded box, supersampled so the edge is a real gradient."""
    big = np.zeros((h * SS, w * SS), np.float64)
    cx = rng.uniform(0.3, 0.7) * w * SS
    cy = rng.uniform(0.3, 0.7) * h * SS
    if rng.random() < 0.5:
        r = rng.uniform(0.12, 0.22) * min(w, h) * SS
        yy, xx = np.mgrid[0:h * SS, 0:w * SS]
        big = ((xx - cx) ** 2 + (yy - cy) ** 2 < r * r).astype(np.float64)
    else:
        hw = rng.uniform(0.10, 0.20) * w * SS
        hh = rng.uniform(0.10, 0.20) * h * SS
        yy, xx = np.mgrid[0:h * SS, 0:w * SS]
        big = ((np.abs(xx - cx) < hw) & (np.abs(yy - cy) < hh)).astype(np.float64)
    return big.reshape(h, SS, w, SS).mean(axis=(1, 3))


def sample_bilinear(img: np.ndarray, dx: np.ndarray, dy: np.ndarray) -> np.ndarray:
    """Sample img at (x+dx, y+dy) with bilinear interpolation, clamped at the border."""
    h, w = img.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float64)
    sx = np.clip(xx + dx, 0, w - 1.001)
    sy = np.clip(yy + dy, 0, h - 1.001)
    x0 = sx.astype(int); y0 = sy.astype(int)
    fx = (sx - x0)[..., None]; fy = (sy - y0)[..., None]
    x1 = np.minimum(x0 + 1, w - 1); y1 = np.minimum(y0 + 1, h - 1)
    return (img[y0, x0] * (1 - fx) * (1 - fy) + img[y0, x1] * fx * (1 - fy)
            + img[y1, x0] * (1 - fx) * fy + img[y1, x1] * fx * fy)


class Scene:
    """Two layers, constant velocity each, composite at any t."""

    def __init__(self, seed: int):
        rng = np.random.default_rng(seed)
        self.bg = _texture(rng)
        self.fg = _texture(rng)
        self.mask = _foreground_mask(rng, W, H)
        # The part of each texture the frame window looks at. Movement shifts this origin.
        self.origin = np.array([rng.integers(80, 512 - W - 80),
                                rng.integers(80, 512 - H - 80)], dtype=np.float64)
        # Displacements in pixels per frame interval.
        amp = rng.uniform(2.0, 9.0)
        ang_bg = rng.uniform(0, 2 * np.pi)
        ang_fg = ang_bg + rng.uniform(-1.6, 1.6)
        self.v_bg = np.array([np.cos(ang_bg), np.sin(ang_bg)]) * amp * rng.uniform(0.3, 1.0)
        self.v_fg = np.array([np.cos(ang_fg), np.sin(ang_fg)]) * amp * rng.uniform(0.6, 1.2)
        # A slow mask drift, so its own edge is not a perfectly static outline.
        self.v_mask = self.v_fg * rng.uniform(0.85, 1.0)

    def _window(self, tex: np.ndarray, dx: float, dy: float) -> np.ndarray:
        """The W x H window of `tex` that a displacement of (dx, dy) selects.

        The displacement is applied to the *window origin*, so a moving layer slides under a fixed
        camera: pixels at the frame edge get fresh content rather than smeared border values.
        """
        h, w = tex.shape[:2]
        ox = np.clip(self.origin[0] - dx, 0, w - W - 1)
        oy = np.clip(self.origin[1] - dy, 0, h - H - 1)
        x0, y0 = int(ox), int(oy)
        return tex[y0:y0 + H, x0:x0 + W]

    def render(self, t: float) -> np.ndarray:
        """Exact frame at time t in [0, 1]."""
        bgy, bgx = self.v_bg[1] * t, self.v_bg[0] * t
        fgy, fgx = self.v_fg[1] * t, self.v_fg[0] * t
        my, mx = self.v_mask[1] * t, self.v_mask[0] * t

        bg_now = self._window(self.bg, bgx, bgy)
        fg_now = self._window(self.fg, fgx, fgy)
        # Move the mask by resampling *it* with the same constant velocity.
        m = sample_bilinear(self.mask[..., None], mx, my)[..., 0]
        m = np.clip(m, 0, 1)[..., None]
        return np.clip(fg_now * m + bg_now * (1 - m), 0, 1)

    def pair(self) -> tuple[np.ndarray, np.ndarray]:
        return self.render(0.0), self.render(1.0)

    def truth(self) -> np.ndarray:
        return self.render(0.5)
