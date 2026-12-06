#!/usr/bin/env python3
"""Training data for the interpolation network: synthetic motion with exact ground truth.

There is no camera here and no game footage, so the training signal has to be generated. That is a
real limitation and it is stated in the app: a network trained on synthetic motion transfers to real
frames imperfectly, and the panel says so rather than implying it was trained on gameplay.

What the generator produces is the part that matters for learning motion: frames made of independent
moving layers (so occlusion happens and the network has to cope with it), at several velocities and
both directions, with a known frame at t=0.5 that the network is asked to reproduce.

Requires numpy.
"""

from __future__ import annotations

import numpy as np

F32 = np.float32

SIZE = 64          # full-resolution edge length of one training sample
HALF = SIZE // 2


def _smooth_field(rng: np.random.Generator, size: int, freq: int) -> np.ndarray:
    """A low-frequency random field, bilinearly upsampled: the 'texture' of a layer."""
    grid = rng.random((freq + 1, freq + 1)).astype(F32)
    ys = np.linspace(0, freq, size, endpoint=False)
    xs = np.linspace(0, freq, size, endpoint=False)
    y0 = np.floor(ys).astype(int)
    x0 = np.floor(xs).astype(int)
    y1 = np.minimum(y0 + 1, freq)
    x1 = np.minimum(x0 + 1, freq)
    fy = (ys - y0)[:, None]
    fx = (xs - x0)[None, :]
    return (
        grid[np.ix_(y0, x0)] * (1 - fy) * (1 - fx)
        + grid[np.ix_(y0, x1)] * fy * (1 - fx)
        + grid[np.ix_(y1, x0)] * (1 - fy) * fx
        + grid[np.ix_(y1, x1)] * fy * fx
    ).astype(F32)


def _layer(rng: np.random.Generator, size: int = SIZE) -> np.ndarray:
    """One moving layer: blended octaves, plus a few hard rectangles for sharp edges."""
    out = np.zeros((size, size), dtype=F32)
    weight = 1.0
    total = 0.0
    for freq in (2, 4, 8, min(16, size // 2)):
        out += weight * _smooth_field(rng, size, freq)
        total += weight
        weight *= 0.55
    out /= total

    for _ in range(rng.integers(1, 4)):
        h = int(rng.integers(2, max(3, size // 2)))
        w = int(rng.integers(2, max(3, size // 2)))
        y = int(rng.integers(0, size - h))
        x = int(rng.integers(0, size - w))
        out[y:y + h, x:x + w] = rng.random()

    return np.clip(out, 0.0, 1.0).astype(F32)


def _shift(image: np.ndarray, dy: float, dx: float) -> np.ndarray:
    """Sub-pixel translation by bilinear resampling with edge clamping."""
    size = image.shape[0]
    ys = np.arange(size, dtype=F32) - dy
    xs = np.arange(size, dtype=F32) - dx
    y0 = np.floor(ys).astype(int)
    x0 = np.floor(xs).astype(int)
    fy = (ys - y0)[:, None]
    fx = (xs - x0)[None, :]
    y0c, y1c = np.clip(y0, 0, size - 1), np.clip(y0 + 1, 0, size - 1)
    x0c, x1c = np.clip(x0, 0, size - 1), np.clip(x0 + 1, 0, size - 1)
    return (
        image[np.ix_(y0c, x0c)] * (1 - fy) * (1 - fx)
        + image[np.ix_(y0c, x1c)] * (1 - fx) * fy
        + image[np.ix_(y1c, x0c)] * (1 - fy) * fx
        + image[np.ix_(y1c, x1c)] * fy * fx
    ).astype(F32)


def _composite(layers, velocities, t: float, size: int = SIZE) -> np.ndarray:
    """Paints layers back-to-front at time t: later layers partially cover earlier ones."""
    out = np.zeros((size, size), dtype=F32)
    for i, (layer, (vy, vx)) in enumerate(zip(layers, velocities)):
        # A partial blend, so occlusion is a real contest between layers rather than a replacement.
        moved = _shift(layer, vy * t, vx * t)
        alpha = 0.65 if i < len(layers) - 1 else 1.0
        out = out * (1 - alpha) + moved * alpha
    return np.clip(out, 0.0, 1.0).astype(F32)


def sample(rng: np.random.Generator, size: int = SIZE) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """One training triple: (prev, cur, middle), each (SIZE, SIZE) float32 luma in 0..1.

    `middle` is the exact frame at t=0.5 of the same motion, which is what the network must learn to
    reconstruct from prev and cur alone.
    """
    count = int(rng.integers(2, 4))
    layers = [_layer(rng, size) for _ in range(count)]
    # Velocities in pixels per frame: up to ~6 px at full resolution, i.e. 3 at half resolution.
    velocities = [
        (float(rng.uniform(-6, 6)), float(rng.uniform(-6, 6))) for _ in range(count)
    ]
    # A shared camera-ish component so some of the motion is coherent, as in a moving view.
    cam = (float(rng.uniform(-2, 2)), float(rng.uniform(-2, 2)))
    velocities = [(vy + cam[0], vx + cam[1]) for vy, vx in velocities]

    prev = _composite(layers, velocities, 0.0, size)
    cur = _composite(layers, velocities, 1.0, size)
    mid = _composite(layers, velocities, 0.5, size)
    return prev, cur, mid


def to_half_res(image: np.ndarray) -> np.ndarray:
    """2x2 box average: what the shader does to its inputs."""
    return image.reshape(HALF, 2, HALF, 2).mean(axis=(1, 3)).astype(F32)


def batch(rng: np.random.Generator, count: int):
    """A batch in the layout the model wants: (N,1,H,W) inputs and (N,1,2H,2W) target."""
    prevs = np.empty((count, 1, HALF, HALF), dtype=F32)
    curs = np.empty((count, 1, HALF, HALF), dtype=F32)
    mids = np.empty((count, 1, SIZE, SIZE), dtype=F32)
    for i in range(count):
        prev, cur, mid = sample(rng)
        prevs[i, 0] = to_half_res(prev)
        curs[i, 0] = to_half_res(cur)
        # One luma channel: the shader re-applies chroma from the two real frames.
        mids[i, 0] = mid
    return prevs, curs, mids
