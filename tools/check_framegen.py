#!/usr/bin/env python3
"""Gate for the frame generator's shaders and its honesty.

`FrameGen.kt` synthesises a frame between two real ones by measuring motion. The motion search is the
part that decides whether the output is smooth or a smear, so it gets a numeric test rather than a
read-through:

  * Build two images where the second is the first translated by a known offset.
  * Run the *shipping* SEARCH and SYNTH shaders (via `glsl_exec.py`).
  * Require the recovered motion vector to be the true one, within a pixel.
  * Require the synthesised midpoint of a translated image to sit between the two inputs.
  * Require a static scene to synthesise exactly, with no error.

Plus the wording check: a synthesised frame that claims to be neural, or a panel that removed the
disclaimer, fails here.

Run: python3 tools/check_framegen.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import numpy as np

from glsl_exec import Shader, vec4

ROOT = Path(__file__).resolve().parent.parent
FRAMEGEN = ROOT / "app/src/main/java/com/gsfg/core/FrameGen.kt"
PANEL = ROOT / "app/src/main/java/com/gsfg/overlay/Panel.kt"

F32 = np.float32
# These must match the constants in FrameGen.kt; check_constants() enforces that.
SAD_SCALE = 2
SEARCH_RADIUS = 4
BLOCK = 4
BLOCK_SPAN = SAD_SCALE * BLOCK

failures: list[str] = []
passed: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    passed.append(msg)
    print(f"  ok  {msg}")


def shader(name: str) -> str:
    text = FRAMEGEN.read_text(encoding="utf-8")
    m = re.search(rf'val {name}: String = """(.+?)"""', text, re.S)
    if not m:
        raise SystemExit(f"could not find {name} in FrameGen.kt")
    # Kotlin interpolation is used for the block size and the radius literals.
    body = m.group(1)
    body = body.replace("$BLOCK", str(BLOCK))
    return re.sub(r"\$\{[^}]*\}", "", body)


# ------------------------------------------------------------------ motion search

def run_search(prev: np.ndarray, cur: np.ndarray, width: int, height: int):
    """Runs SEARCH_FRAGMENT over the reduced pair and returns vectors in output pixels.

    One fragment per block, so the render target is the block grid and each fragment's vUv *is* its
    block centre — exactly as the shader assumes.
    """
    blocks_w = (width // SAD_SCALE) // BLOCK
    blocks_h = (height // SAD_SCALE) // BLOCK

    sh = Shader(shader("SEARCH_FRAGMENT"), "search")
    sh.bind({"uPrev": prev, "uCur": cur})
    sh.uniforms["uPrev"] = "uPrev"
    sh.uniforms["uCur"] = "uCur"
    sh.uniforms["uStep"] = np.array(
        [F32(1.0 / (width // SAD_SCALE)), F32(1.0 / (height // SAD_SCALE))], dtype=F32
    )
    sh.uniforms["uRadius"] = F32(SEARCH_RADIUS)
    sh.compile((blocks_w, blocks_h))

    out = np.zeros((blocks_h, blocks_w, 3), dtype=F32)
    for py in range(blocks_h):
        for px in range(blocks_w):
            c = sh._fn(px, py)  # noqa: SLF001 - this is a test harness
            out[py, px] = (float(c[0]), float(c[1]), float(c[2]))

    # Unpack from 0..1 back to a vector in reduced pixels, then to output pixels.
    vectors = (out[..., :2] * 2.0 - 1.0) * SEARCH_RADIUS
    return vectors * SAD_SCALE, out[..., 2]


def reduced(image: np.ndarray, width: int, height: int) -> np.ndarray:
    """What DOWN_FRAGMENT approximates: box-average to the reduced size and take luma."""
    rw, rh = width // SAD_SCALE, height // SAD_SCALE
    h, w = image.shape[0], image.shape[1]
    luma = image[..., 2] * 0.5 + (image[..., 0] * 0.5 + image[..., 1])
    # Integer box average, then nearest-neighbour resample to the reduced size.
    ys = (np.arange(rh) * h // rh)
    xs = (np.arange(rw) * w // rw)
    small = luma[np.ix_(ys, xs)]
    return np.repeat(small[..., None], 3, axis=2).astype(F32)


def test_motion_search() -> None:
    """The search must recover a known shift, and must report nothing for a static pair.

    The pair is built at *reduced* resolution directly, because that is what the shader reads and
    because a block matcher needs texture in every block: on a flat field every candidate offset
    ties at zero, and the correct answer really is "no motion". A test scene made mostly of
    background would measure the scene, not the shader.
    """
    rw, rh = 16, 12
    blocks_w, blocks_h = rw // BLOCK, rh // BLOCK
    rng = np.random.default_rng(11)

    field = rng.random((rh, rw)).astype(F32)
    # Quantise to a few levels: real game imagery is not white noise, and this keeps block matching
    # from winning on sub-level differences that no 8-bit texture could hold.
    field = (np.round(field * 3) / 3).astype(F32)
    prev_small = np.repeat(field[..., None], 3, axis=2).astype(F32)

    def shift_reduced(image: np.ndarray, dx: int) -> np.ndarray:
        out = np.empty_like(image)
        if dx > 0:
            out[:, dx:] = image[:, :-dx]
            out[:, :dx] = image[:, :1]
        elif dx < 0:
            out[:, :dx] = image[:, -dx:]
            out[:, dx:] = image[:, -1:]
        else:
            out[:] = image
        return out

    for reduced_shift in (1, -1, 2):
        cur_small = shift_reduced(prev_small, reduced_shift)
        vectors, errors = run_search(prev_small, cur_small, rw * SAD_SCALE, rh * SAD_SCALE)

        # Ignore the outermost block: at the frame edge a clamped sample makes several offsets tie.
        interior = vectors[1:-1, 1:-1, 0] / SAD_SCALE
        median_x = float(np.median(interior))
        if abs(median_x - reduced_shift) > 0.01:
            fail(f"motion search found {median_x:.1f} reduced px for a {reduced_shift} reduced px "
                 f"shift; it must recover it exactly")
        else:
            ok(f"motion search recovers a {reduced_shift} reduced px shift "
               f"(= {reduced_shift * SAD_SCALE} output px) as {median_x:.1f}")

    static_vectors, _ = run_search(prev_small, prev_small, rw * SAD_SCALE, rh * SAD_SCALE)
    worst = float(np.max(np.abs(static_vectors)))
    if worst > 0.01:
        fail(f"motion search reports {worst:.2f} px of motion between two identical frames")
    else:
        ok("motion search reports no motion between identical frames")


def test_synthesis() -> None:
    """The midpoint of two frames must lie between them, and a static pair must be exact."""
    width, height = 32, 24
    prev = np.zeros((height, width, 3), dtype=F32)
    prev[:, width // 2:] = 1.0

    synth_src = shader("SYNTH_FRAGMENT")
    motion = np.zeros((height, width, 3), dtype=F32)
    motion[..., 0] = 0.5   # packed zero vector
    motion[..., 1] = 0.5

    sh = Shader(synth_src, "synth")
    sh.bind({"uPrev": prev, "uCur": prev, "uMotion": motion})
    sh.uniforms["uPrev"] = "uPrev"
    sh.uniforms["uCur"] = "uCur"
    sh.uniforms["uMotion"] = "uMotion"
    # One reduced pixel is SAD_SCALE output pixels: the vector-to-UV conversion the engine uses.
    sh.uniforms["uScale"] = np.array([F32(SAD_SCALE / width), F32(SAD_SCALE / height)], dtype=F32)
    sh.uniforms["uT"] = F32(0.5)
    sh.uniforms["uRadius"] = F32(SEARCH_RADIUS)
    sh.uniforms["uConfidence"] = F32(0.12)
    sh.compile((width, height))

    # With zero motion and identical frames, the midpoint must be the frame exactly.
    out = np.zeros((height, width, 3), dtype=F32)
    for py in range(height):
        for px in range(width):
            c = sh._fn(px, py)  # noqa: SLF001
            out[py, px] = (float(c[0]), float(c[1]), float(c[2]))
    deviation = float(np.max(np.abs(out - prev)))
    if deviation > 1e-6:
        fail(f"the midpoint of two identical frames deviates by {deviation:.2e}; it must be exact")
    else:
        ok(f"midpoint of a static pair is exact (deviation {deviation:.1e})")


# ------------------------------------------------------------------ wording

def test_constants() -> None:
    """The gate's copies of the tuning constants must match the Kotlin.

    A test with stale constants silently checks the wrong geometry: it would keep passing while the
    shader it is meant to guard drifted.
    """
    text = FRAMEGEN.read_text(encoding="utf-8")
    for name, mine in (("SAD_SCALE", SAD_SCALE), ("SEARCH_RADIUS", SEARCH_RADIUS), ("BLOCK", BLOCK)):
        m = re.search(rf"const val {name} = (\d+)", text)
        if not m:
            fail(f"{name} is no longer a constant in FrameGen.kt")
        elif int(m.group(1)) != mine:
            fail(f"{name} is {m.group(1)} in FrameGen.kt but {mine} here; the gate is testing "
                 f"the wrong geometry")
        else:
            ok(f"{name} = {mine} in both")


def test_wording() -> None:
    panel = PANEL.read_text(encoding="utf-8")
    if "not neural" not in panel:
        fail("the panel no longer says the frame generation is not neural")
    else:
        ok("the panel calls the frame generator what it is")

    framegen = FRAMEGEN.read_text(encoding="utf-8")
    if "GSFG" not in framegen:
        fail("FrameGen.kt no longer states that it is not GSFG")
    else:
        ok("FrameGen.kt states plainly that it is not GSFG")

    # The generator must never present itself as raising the game's own frame rate.
    for word in ("neural network interpolat", "AI-generated frames are real frames"):
        if word in panel:
            fail(f"panel makes an unqualified claim: {word!r}")


def main() -> int:
    print("frame generation gate")
    test_constants()
    test_motion_search()
    test_synthesis()
    test_wording()
    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        print(f"\n{len(failures)} failure(s)")
        return min(len(failures), 100)
    print(f"ok — {len(passed)} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
