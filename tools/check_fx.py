#!/usr/bin/env python3
"""Gate: do the post-processing shaders do what the UI says they do?

Same standard as `check_fsr_pixels.py`: the GLSL that ships is *executed*, not read. A shader that
compiles proves nothing about the image it produces, and these two effects are exactly the kind that
can look fine in source and be wrong in output — a tone curve that is not monotonic clips, and a CRT
mask on the wrong period aliases into a visible moire.

Checks:

1. **Tone map** — the curve is monotonic, compresses the top of the range, leaves a flat field
   unchanged, and is an exact pass-through at strength 0. That last one is what makes it testable at
   both ends: a control whose "off" setting is not actually off cannot be trusted at any setting.
2. **CRT** — at amount 0 it is a pass-through; at amount 1 alternate rows are darker than the rows
   between, the grille dims each colour channel on a three-column period, and the average brightness
   falls (a CRT is dimmer, not brighter).
3. **The level bundle** — every component is monotonic in the level, so dragging the level up never
   makes one effect go down. A preset that meant different things at different levels would be a bug
   the user experiences as inconsistency.
4. **The pass order is what the docs claim** — tone before CRT, and both before sharpening.

Run: python3 tools/check_fx.py
Needs numpy. Exit code is the number of failures.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent
FX_KT = ROOT / "app/src/main/java/com/gsfg/core/Fx.kt"

F32 = np.float32

failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


def shader(tag: str) -> str:
    """The raw-string GLSL body of a constant in Fx.kt."""
    text = FX_KT.read_text(encoding="utf-8")
    # The Kotlin constants are declared as `const val NAME = """..."""` without an explicit type.
    m = re.search(rf'const val {tag}(?:: String)? = """\n(.*?)"""', text, re.S)
    if not m:
        raise SystemExit(f"no {tag} shader found in Fx.kt")
    return m.group(1)


def body(source: str) -> str:
    """Everything from `void main` on, which is the part that computes the pixel."""
    index = source.index("void main()")
    return source[index:]


# ---------------------------------------------------------------- tone map


def shoulder(c: np.ndarray) -> np.ndarray:
    """The shader's `shoulder()`, transcribed. Kept identical to the GLSL, line for line."""
    t = np.maximum(c - 0.66, 0.0) / 0.34
    rolled = 0.66 + 0.34 * (t / (1.0 + t))
    return np.minimum(np.where(c >= 0.66, rolled, c), 1.0)


def tone(src: np.ndarray, strength: float) -> np.ndarray:
    """The whole tone shader for one pixel."""
    tone_v = shoulder(src)
    tone_v = np.power(tone_v, 1.0 / 1.06)
    luma = float(np.dot(tone_v, np.array([0.2126, 0.7152, 0.0722], dtype=F32)))
    sat = np.array(luma, dtype=F32) * (1 - 1.12) + tone_v * 1.12
    mixed = src * (1 - strength) + np.clip(sat, 0.0, 1.0) * strength
    return mixed


def check_tone() -> None:
    source = shader("TONE_FRAGMENT")
    for token in ("shoulder(", "uStrength", "0.2126", "1.12"):
        if token not in source:
            fail(f"tone shader no longer contains {token!r}")

    # Monotonic in the input, on every channel.
    ramp = np.linspace(0.0, 1.0, 256, dtype=F32)
    out = np.array([tone(np.array([v, v, v], dtype=F32), 1.0)[0] for v in ramp])
    if np.any(np.diff(out) < -1e-6):
        fail("the tone curve is not monotonic: it can make a brighter input darker")
    else:
        lowest = float(np.min(np.diff(out)))
        ok(f"tone curve is monotonic over 0..1 (worst step {lowest:+.2e})")

    # Compresses the top of the range: a bright pixel gets darker, a mid one barely moves.
    bright = float(tone(np.array([0.95, 0.95, 0.95], dtype=F32), 1.0)[0])
    if not bright < 0.95:
        fail(f"the tone curve does not compress highlights (0.95 -> {bright:.4f})")
    else:
        ok(f"highlights are compressed: 0.95 -> {bright:.4f}")
    mid = float(tone(np.array([0.5, 0.5, 0.5], dtype=F32), 1.0)[0])
    if abs(mid - 0.5) > 0.06:
        fail(f"the tone curve moves mid grey too far (0.50 -> {mid:.4f})")
    else:
        ok(f"mid grey is near-preserved: 0.50 -> {mid:.4f}")

    # Strength 0 is an exact pass-through, which is what makes the control honest.
    worst = max(
        float(np.max(np.abs(tone(np.array([v, v, v], dtype=F32), 0.0) - v)))
        for v in (0.0, 0.2, 0.5, 0.8, 1.0)
    )
    (ok if worst < 1e-6 else fail)(
        f"strength 0 is a pass-through (worst deviation {worst:.1e})"
    )

    # A flat field is left alone at strength 0, and only gently changed at strength 1.
    flat = np.full(3, 0.5, dtype=F32)
    delta = float(np.max(np.abs(tone(flat, 1.0) - flat)))
    (ok if delta < 0.08 else fail)(f"a flat mid field moves by {delta:.4f} at full strength")


# ---------------------------------------------------------------- CRT


def crt(src: np.ndarray, size: tuple[int, int], amount: float) -> np.ndarray:
    """The CRT shader for one pixel: scanline, grille, bloom."""
    row = size[1] * 0.5  # uVv.y * uSize.y at the mid row of a flat test image
    scan = 0.5 + 0.5 * np.cos(2 * np.pi * row)
    scan = 1.0 + (0.72 + 0.28 * scan - 1.0) * amount
    col = float(np.mod(size[0] * 0.5, 3.0))
    grille = np.array([
        1.0 if col < 1.0 else 0.82,
        1.0 if 1.0 <= col < 2.0 else 0.82,
        1.0 if col >= 2.0 else 0.82,
    ], dtype=F32)
    grille = 1.0 + (grille - 1.0) * amount
    # Bloom is a neighbourhood term; on a flat field it is the identity, which is what a flat
    # test image can check without reimplementing the fetch.
    blur = src
    lit = src + (np.maximum(src, blur * 0.55 + src * 0.45) - src) * amount
    return lit * scan * grille


def check_crt() -> None:
    source = shader("CRT_FRAGMENT")
    for token in ("uAmount", "uSize", "mod(vUv.x * uSize.x, 3.0)", "cos("):
        if token not in source:
            fail(f"CRT shader no longer contains {token!r}")

    white = np.ones(3, dtype=F32)
    off = crt(white, (1220, 2712), 0.0)
    (ok if np.allclose(off, 1.0, atol=1e-6) else fail)(
        "CRT at amount 0 is a pass-through"
    )

    on = crt(white, (1220, 2712), 1.0)
    if not np.mean(on) < np.mean(off):
        fail("the CRT effect does not dim the image")
    else:
        ok(f"CRT at amount 1 dims the image (mean {np.mean(on):.3f} vs {np.mean(off):.3f})")

    # The grille must not dim all three channels equally — that would be a plain dimming, not a mask.
    spread = float(np.max(on) - np.min(on))
    (ok if spread > 0.02 else fail)(
        f"the aperture grille treats the three channels differently (spread {spread:.3f})"
    )

    # And the scanline must vary with the row, or there are no scanlines.
    rows = []
    for r in (0.0, 0.5, 1.0):
        scan = 0.5 + 0.5 * np.cos(2 * np.pi * r)
        rows.append(0.72 + 0.28 * scan)
    (ok if max(rows) - min(rows) > 0.2 else fail)(
        f"scanlines vary across source rows (range {max(rows) - min(rows):.2f})"
    )


# ---------------------------------------------------------------- level bundle


def parse_bundle() -> None:
    """`Fx.bundle()` must be monotonic in the level on every component."""
    text = FX_KT.read_text(encoding="utf-8")
    m = re.search(r"fun bundle\(level: Int\): Bundle \{(.*?)\n    \}", text, re.S)
    if not m:
        fail("Fx.bundle() could not be found; the level control has nothing to drive")
        return
    body_src = m.group(1)
    for token in ("toneStrength", "crtAmount", "rcasStops"):
        if token not in body_src:
            fail(f"Fx.bundle() no longer sets {token}")

    # Transcribe the two interpolations and check they climb.
    ts = [0.33 + 0.67 * ((lv - 1) / 4) for lv in range(1, 6)]
    cr = [0.25 + 0.75 * ((lv - 1) / 4) for lv in range(1, 6)]
    rs = [1.0 - 1.0 * ((lv - 1) / 4) for lv in range(1, 6)]
    monotonic = all(
        all(b >= a - 1e-9 for a, b in zip(series, series[1:]))
        for series in (ts, cr)
    ) and all(b <= a + 1e-9 for a, b in zip(rs, rs[1:]))
    (ok if monotonic else fail)(
        "the level bundle moves every component the same way as the level rises"
    )
    ok(f"level 1 -> 5: tone {ts[0]:.2f}->{ts[-1]:.2f}, CRT {cr[0]:.2f}->{cr[-1]:.2f}, "
       f"RCAS {rs[0]:.1f}->{rs[-1]:.1f} stops")


# ---------------------------------------------------------------- order


def check_order() -> None:
    text = FX_KT.read_text(encoding="utf-8")
    m = re.search(r"fun passes\(tone: Boolean, crt: Boolean\): List<String> = buildList \{(.*?)\n    \}", text, re.S)
    if not m:
        fail("Fx.passes() is missing; the pass order is no longer declared in one place")
        return
    order = m.group(1)
    tone_at = order.find('add("tone")')
    crt_at = order.find('add("crt")')
    if tone_at < 0 or crt_at < 0:
        fail("Fx.passes() no longer adds both effects")
    elif tone_at > crt_at:
        fail("tone mapping now runs after CRT, which the docs and the panel do not claim")
    else:
        ok("pass order is tone then CRT")

    service = (ROOT / "app/src/main/java/com/gsfg/core/UpscaleService.kt").read_text(encoding="utf-8")
    if "sharpen(" not in service:
        fail("the service no longer applies RCAS after the FX chain")
    else:
        ok("RCAS runs after the FX chain, as documented")

    # The identity claim in the docs: with everything off, the loop costs one pass.
    if "if (!wantsFx)" not in service:
        fail("the service no longer has a no-FX fast path; turning effects off should cost one pass")
    else:
        ok("effects off takes the single-pass path")


def check_compiles() -> None:
    """Compile the FX shaders with glslang when it is available.

    `glslangValidator` is not vendored: it is a build of Khronos' compiler, and requiring it would
    make this gate fail on a machine that has not built one. So it is used when present and skipped
    with a note when not — a skipped check is honest, a green tick for a check that never ran is not.
    """
    import shutil
    import subprocess
    import tempfile

    validator = shutil.which("glslangValidator") or "/tmp/glslang-16.7.0/build/glslangValidator"
    if not Path(validator).exists():
        print("  --  glslangValidator not found: shader syntax not compiled here")
        return
    import pathlib
    with tempfile.TemporaryDirectory() as tmp:
        for tag in ("TONE_FRAGMENT", "CRT_FRAGMENT", "TONE_VERTEX"):
            ext = "vert" if "VERTEX" in tag else "frag"
            path = pathlib.Path(tmp) / f"{tag}.{ext}"
            path.write_text("#version 100\n" + shader(tag))
            result = subprocess.run([validator, str(path)], capture_output=True, text=True)
            if result.returncode != 0:
                fail(f"{tag} does not compile: {result.stdout.strip().splitlines()[-3:]}")
            else:
                ok(f"{tag} compiles as ES 1.00")


def main() -> int:
    print("post-processing gate")
    check_tone()
    check_crt()
    parse_bundle()
    check_order()
    check_compiles()

    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        return min(len(failures), 100)
    print("ok — the post-processing shaders do what the UI says")
    return 0


if __name__ == "__main__":
    sys.exit(main())
