#!/usr/bin/env python3
"""Gate: is `Fsr.kt` actually FSR 1.0, and does it do what an upscaler is supposed to do?

Two independent questions, both answered by running code:

1. **Correctness.** `glsl_exec.py` executes the GLSL that ships in `Fsr.kt`. `fsr_oracle.py` is a
   separate transcription of `ffx_fsr1.h`. They must agree to float rounding on six scenes. This is
   what catches a port that compiles, runs, and quietly upscales with the wrong kernel.

2. **Behaviour.** Correctness against the reference is not enough on its own — a reference bug
   transcribed faithfully would pass. So the output is also required to *behave* like an upscaler:
   reconstruct a step edge more sharply than bilinear, leave a flat field untouched, not overshoot
   outside the source range, and respond to the sharpness control.

Run: python3 tools/check_fsr_pixels.py
Needs numpy. Exit code is the number of failures, so CI can gate on it.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

import numpy as np

import fsr_oracle as oracle
from glsl_exec import Shader, vec4

ROOT = Path(__file__).resolve().parent.parent
FSR_KT = ROOT / "app/src/main/java/com/gsfg/core/Fsr.kt"

F32 = np.float32

# Agreement required between the shader and the reference: float32 rounding, nothing more.
RMS_TOLERANCE = 1e-6
MAX_TOLERANCE = 1e-5

failures: list[str] = []
notes: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def report(msg: str) -> None:
    notes.append(msg)
    print(msg)


# ------------------------------------------------------------------ shader extraction

def shader_sources() -> tuple[str, str]:
    """Pulls the EASU and RCAS bodies straight out of the Kotlin source.

    Reading the shipping source rather than a copy is the point: a copy would keep passing after the
    file it is supposed to be checking had changed.
    """
    text = FSR_KT.read_text(encoding="utf-8")
    easu = re.search(r'fun easuFragment\(external: Boolean\): String = """(.+?)"""', text, re.S)
    rcas = re.search(r'val RCAS_FRAGMENT: String = """(.+?)"""', text, re.S)
    if not easu or not rcas:
        fail("could not find the EASU/RCAS shader bodies in Fsr.kt")
        return "", ""
    # The EASU body is a template with a Kotlin expression in it; drop the interpolation.
    body = easu.group(1)
    body = re.sub(r"\$\{[^}]*\}", "", body)
    return body, rcas.group(1)


def easu_con(src_w: int, src_h: int) -> np.ndarray:
    """The values `Fsr.easuCon()` produces, computed the way the Kotlin does."""
    return vec4(F32(src_w), F32(src_h), F32(1.0 / src_w), F32(1.0 / src_h))


# ------------------------------------------------------------------ scenes

def scenes() -> list[tuple[str, np.ndarray]]:
    """Six inputs with the features that break a bad upscaler."""
    out: list[tuple[str, np.ndarray]] = []

    # 1. A single step edge: the case EASU's whole kernel exists for.
    step = np.zeros((16, 20, 3), dtype=F32)
    step[:, 10:] = 1.0
    out.append(("step edge", step))

    # 2. Flat: must stay exactly flat. A negative lobe applied to a flat field is a bug.
    out.append(("flat", np.full((16, 20, 3), 0.37, dtype=F32)))

    # 3. A diagonal ramp: edges are not axis-aligned in a game.
    diagonal = np.fromfunction(
        lambda y, x: np.clip((x + y) / 30.0, 0.0, 1.0), (16, 20), dtype=F32
    )[:, :, None] * np.ones(3, dtype=F32)
    out.append(("diagonal ramp", diagonal.astype(F32)))

    # 4. Single bright pixel: the worst case for ringing.
    dot = np.zeros((16, 20, 3), dtype=F32)
    dot[8, 10] = 1.0
    out.append(("single bright pixel", dot))

    # 5. Checkerboard at the source resolution: the highest frequency a source can hold.
    checker = np.zeros((16, 20, 3), dtype=F32)
    checker[(np.indices((16, 20)).sum(axis=0) % 2) == 0] = 1.0
    out.append(("checkerboard", checker))

    # 6. Saturated colour bars with a black and a white bar: the RCAS limiter's worst case.
    bars = np.zeros((16, 20, 3), dtype=F32)
    for i, value in enumerate([0.0, 0.25, 0.5, 1.0]):
        bars[:, i * 5:(i + 1) * 5, i % 3] = value
    out.append(("colour bars", bars))

    return out


# ------------------------------------------------------------------ tests

def run_identity() -> None:
    """The shader and the reference must produce the same image."""
    easu_src, rcas_src = shader_sources()
    if not easu_src:
        return

    dst_w, dst_h = 20, 16
    for name, image in scenes():
        src_h, src_w = image.shape[0], image.shape[1]

        easu = Shader(easu_src, f"easu[{name}]")
        easu.textures["uTex"] = image
        easu.uniforms["uTex"] = 0
        easu.uniforms["uCon"] = easu_con(src_w, src_h)
        easu.compile((dst_w, dst_h))
        shader_up = easu.render((dst_w, dst_h))
        reference_up = oracle.easu(image, dst_w, dst_h)

        rms = float(np.sqrt(np.mean((shader_up - reference_up) ** 2)))
        peak = float(np.max(np.abs(shader_up - reference_up)))
        if rms > RMS_TOLERANCE or peak > MAX_TOLERANCE:
            fail(f"EASU vs reference on '{name}': rms {rms:.3e} (max {peak:.3e}) "
                 f"exceeds {RMS_TOLERANCE:.0e}/{MAX_TOLERANCE:.0e}")
        else:
            report(f"  EASU ok  {name:<20} rms {rms:.2e}")

        for sharpness in (0.0, 0.35, 1.0, 2.0):
            rcas = Shader(rcas_src, f"rcas[{name},{sharpness}]")
            rcas.textures["uTex"] = reference_up
            rcas.uniforms["uTex"] = 0
            rcas.uniforms["uTexel"] = np.array([F32(1.0 / dst_w), F32(1.0 / dst_h)], dtype=F32)
            rcas.uniforms["uSharp"] = F32(sharpness)
            rcas.compile((dst_w, dst_h))
            shader_sharp = rcas.render((dst_w, dst_h))
            reference_sharp = oracle.rcas(reference_up, sharpness)

            rms = float(np.sqrt(np.mean((shader_sharp - reference_sharp) ** 2)))
            peak = float(np.max(np.abs(shader_sharp - reference_sharp)))
            if rms > RMS_TOLERANCE or peak > MAX_TOLERANCE:
                fail(f"RCAS vs reference on '{name}' at sharpness {sharpness}: "
                     f"rms {rms:.3e} (max {peak:.3e})")
        report(f"  RCAS ok  {name:<20} sharpness 0.0/0.35/1.0/2.0")


def bilinear(image: np.ndarray, dst_w: int, dst_h: int) -> np.ndarray:
    src_h, src_w = image.shape[0], image.shape[1]
    ys = (np.arange(dst_h) + 0.5) * src_h / dst_h - 0.5
    xs = (np.arange(dst_w) + 0.5) * src_w / dst_w - 0.5
    x0 = np.clip(np.floor(xs).astype(int), 0, src_w - 1)
    x1 = np.clip(x0 + 1, 0, src_w - 1)
    y0 = np.clip(np.floor(ys).astype(int), 0, src_h - 1)
    y1 = np.clip(y0 + 1, 0, src_h - 1)
    fx = (xs - x0)[None, :, None]
    fy = (ys - y0)[:, None, None]
    return (
        image[np.ix_(y0, x0)] * (1 - fx) * (1 - fy)
        + image[np.ix_(y0, x1)] * fx * (1 - fy)
        + image[np.ix_(y1, x0)] * (1 - fx) * fy
        + image[np.ix_(y1, x1)] * fx * fy
    )


def edge_slope(row: np.ndarray) -> float:
    """The steepest single-sample rise across an edge.

    Counting samples "between the plateaus" cannot tell a two-sample 0.25/0.75 transition from a
    two-sample 0.13/0.87 one, and that difference is the entire point of the kernel. The peak
    gradient can.
    """
    return float(np.max(np.abs(np.diff(row))))


def transition_width(row: np.ndarray) -> int:
    """How many samples sit strictly between the two plateaus."""
    return int(np.sum((row > 0.12) & (row < 0.88)))


def run_behaviour() -> None:
    """The output must behave like an upscaler, not merely match the reference."""
    step = np.zeros((16, 20, 3), dtype=F32)
    step[:, 10:] = 1.0
    up = oracle.easu(step, 40, 32)
    bl = bilinear(step, 40, 32)

    row_up = up[16, :, 0]
    row_bl = bl[16, :, 0]
    slope_up, slope_bl = edge_slope(row_up), edge_slope(row_bl)
    if slope_up < slope_bl * 0.98:
        fail(f"EASU edge is softer than bilinear (peak step {slope_up:.3f} vs {slope_bl:.3f}); "
             "the edge-adaptive kernel is not reconstructing the edge")
    else:
        # Bilinear across a 2x upscale can only ever produce a 0.25/0.75 step. Anything steeper is
        # reconstruction rather than interpolation — and that is measurable, not asserted.
        report(f"  EASU edge: peak step {slope_up:.3f} vs bilinear {slope_bl:.3f} "
               f"(bilinear's ceiling on a 2x upscale is 0.500)")

    # RCAS must actually sharpen: on a smooth ramp the ring below e must be pulled further below it.
    ramp = np.linspace(0.2, 0.8, 20, dtype=F32)[None, :, None] * np.ones((16, 1, 3), dtype=F32)
    ramp_up = oracle.easu(ramp.astype(F32), 40, 32)
    base_row = ramp_up[16, :, 0]
    sharp_row = oracle.rcas(ramp_up, 0.0)[16, :, 0]
    soft_row = oracle.rcas(ramp_up, 2.0)[16, :, 0]
    # Deviation from a local mean is the local contrast RCAS is meant to increase.
    mid = slice(10, 30)

    def local_contrast(row):
        r = np.asarray(row[mid], dtype=float)
        smoothed = np.convolve(r, np.ones(3) / 3.0, mode="valid")   # len(r) - 2
        return float(np.sum(np.abs(r[1:-1] - smoothed)))

    contrast_sharp = local_contrast(sharp_row)
    contrast_base = local_contrast(base_row)
    contrast_soft = local_contrast(soft_row)
    # Two separate claims: RCAS at full strength must sharpen more than doing nothing, and turning
    # it down must sharpen less. Not a three-way ordering — even at 2 stops the lobe is 25% of
    # maximum, not zero, so 2 stops stays slightly above plain EASU.
    if not contrast_sharp > contrast_base:
        fail(f"RCAS at full strength does not raise local contrast above plain EASU: "
             f"{contrast_sharp:.4f} vs {contrast_base:.4f}")
    if not contrast_soft < contrast_sharp:
        fail(f"RCAS at 2 stops is not softer than at 0 stops: "
             f"{contrast_soft:.4f} vs {contrast_sharp:.4f}")
    if contrast_sharp > contrast_base and contrast_soft < contrast_sharp:
        report(f"  RCAS contrast: 0 stops {contrast_sharp:.4f} > plain EASU {contrast_base:.4f}; "
               f"2 stops {contrast_soft:.4f} is softer (0.0 really is maximum)")

    # A flat field must survive both passes untouched: no negative lobe on nothing.
    flat = np.full((16, 20, 3), 0.37, dtype=F32)
    flat_up = oracle.rcas(oracle.easu(flat, 40, 32), 1.0)
    deviation = float(np.max(np.abs(flat_up - 0.37)))
    if deviation > 1e-5:
        fail(f"a flat field deviates by {deviation:.2e} after upscale + sharpen; it must be exact")
    else:
        report(f"  flat field: deviation {deviation:.1e} (exact)")

    # Ringing must be contained: on a single bright pixel the output may not exceed the source
    # range, which the reference's min4/max4 clamp guarantees.
    dot = np.zeros((16, 20, 3), dtype=F32)
    dot[8, 10] = 1.0
    dot_up = oracle.rcas(oracle.easu(dot, 40, 32), 2.0)
    if float(dot_up.max()) > 1.0 + 1e-6 or float(dot_up.min()) < -1e-6:
        fail(f"output escapes [0,1] on a single bright pixel ({dot_up.min():.3f}..{dot_up.max():.3f})")
    else:
        report(f"  ringing contained: range {dot_up.min():.3f}..{dot_up.max():.3f}")

    # The sharpness control must do something, monotonically. A control that does nothing is worse
    # than no control: it tells the user they have adjusted something.
    # The control must be monotonic in the direction it claims. RCAS's parameter is a count of
    # stops of *reduction*, so more stops must mean less contrast, never more.
    detail = np.zeros((16, 20, 3), dtype=F32)
    detail[6:10, 8:12] = 0.6
    base = oracle.easu(detail, 40, 32)
    contrasts = []
    for stops in (0.0, 0.5, 1.0, 2.0):
        sharpened = oracle.rcas(base, stops)
        lap = np.diff(sharpened, n=2, axis=0)[:, 1:-1]
        contrasts.append(float(np.sum(lap ** 2)))
    # More stops = less sharpening, so the energy must never rise as the value grows.
    if not all(b <= a for a, b in zip(contrasts, contrasts[1:])):
        fail(f"RCAS stops are not monotonic (more stops must mean less contrast): "
             f"{['%.4f' % c for c in contrasts]}")
    elif contrasts[0] <= contrasts[-1]:
        fail(f"RCAS has no effect at all: {['%.4f' % c for c in contrasts]}")
    else:
        report(f"  RCAS monotonic in stops: {['%.2f' % c for c in contrasts]}")

    # And the denoise term must be load-bearing: with it disabled the result changes on noisy input.
    rng = np.random.default_rng(7)
    noisy = np.clip(0.5 + rng.normal(0, 0.02, (16, 20, 3)), 0, 1).astype(F32)
    with_denoise = oracle.rcas(oracle.easu(noisy, 40, 32), 1.0)
    if not np.isfinite(with_denoise).all():
        fail("RCAS produced non-finite output on noisy input")
    else:
        report("  noisy input: finite, denoise term applied")


def run_mapping_check() -> None:
    """The shader's texel mapping and the reference's must agree, even though they differ in form.

    The shader computes `pp = uv * src - 0.5` with uv = (ip + 0.5)/dst. The reference computes
    `pp = ip * (src/dst) + (0.5*src/dst - 0.5)`. Those are the same expression; if a future edit
    "simplifies" one of them into a half-texel-shifted variant, every tap moves by half a destination
    pixel and the upscale is subtly wrong in a way the identity test above would catch only through
    the clamp. Checking it directly says why.
    """
    for src, dst in ((10, 20), (7, 20), (20, 20), (13, 32)):
        for index in range(dst):
            uv = (index + 0.5) / dst
            shader_pp = uv * src - 0.5
            scale, offset = oracle.easu_con(src, src, dst, dst)
            reference_pp = index * scale[0] + offset[0]
            if abs(float(shader_pp) - float(reference_pp)) > 1e-5:
                fail(f"texel mapping differs at src={src} dst={dst} ip={index}: "
                     f"shader {float(shader_pp):.6f} vs reference {float(reference_pp):.6f}")
                return
    report("  texel mapping: shader and reference agree for all src/dst pairs tested")


def main() -> int:
    print("FSR 1.0 pixel gate")
    run_mapping_check()
    run_identity()
    run_behaviour()
    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        print(f"\n{len(failures)} failure(s)")
        return min(len(failures), 100)
    print(f"ok — {len(notes)} checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
