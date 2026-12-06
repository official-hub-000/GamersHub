#!/usr/bin/env python3
"""Checks that run without an Android SDK.

CI has no Android toolchain in this environment, so a compile error is only found on the build
runner. These checks catch the failure modes that a compiler would not: a shader that cannot
compile on ES 2.0, a GLSL version directive that would break on old drivers, and — most
importantly — a claim in the UI that is not backed by something the code actually does.

Exit code is the number of problems found, so it fails the build.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "app/src/main/java/com/gsfg"

problems: list[str] = []


def fail(where: str, what: str) -> None:
    problems.append(f"{where}: {what}")


# ---------------------------------------------------------------- shaders

def shader_bodies() -> dict[str, tuple[Path, str]]:
    """Every raw-string GLSL body in the Kotlin sources, keyed by the constant name."""
    out: dict[str, tuple[Path, str]] = {}
    for path in JAVA.rglob("*.kt"):
        text = path.read_text(encoding="utf-8")
        # val NAME: String = """ ... """
        for m in re.finditer(r'val\s+(\w+)\s*:\s*String\s*=\s*"""(.+?)"""', text, re.S):
            out[m.group(1)] = (path, m.group(2))
    return out


def check_shaders() -> None:
    bodies = shader_bodies()
    if not bodies:
        fail("shaders", "no GLSL bodies found — the regex or the sources changed unexpectedly")
        return

    # A vertex shader and a fragment shader are distinguished by gl_Position / gl_FragColor.
    for name, (path, body) in bodies.items():
        rel = path.relative_to(ROOT)

        if "#version" in body:
            # ES 2.0 shaders take no #version directive; a stray one is rejected at compile time.
            fail(rel, f"{name}: contains a #version directive; ES 2.0 shaders must not have one")

        kind = "vertex" if "gl_Position" in body else "fragment"

        # ES 2.0 fragment shaders have no default float precision and must declare one. Vertex
        # shaders default to highp, so requiring the directive there would be wrong.
        if kind == "fragment" and "precision" not in body:
            fail(rel, f"{name}: no precision qualifier, which ES 2.0 fragment shaders require")
        if kind == "fragment" and "gl_FragColor" not in body:
            fail(rel, f"{name}: fragment shader does not write gl_FragColor")
        if kind == "vertex" and "gl_Position" not in body:
            fail(rel, f"{name}: vertex shader does not write gl_Position")
        if kind == "fragment" and "gl_Position" in body:
            fail(rel, f"{name}: fragment shader writes gl_Position")

        # Any uniform the shader declares must be looked up in Kotlin, otherwise it silently stays
        # at its default — a bug that looks like a visual glitch, not an error.
        for uniform in re.findall(r"uniform\s+\w+\s+(\w+)\s*;", body):
            if f'"{uniform}"' not in path.read_text(encoding="utf-8"):
                fail(rel, f"{name}: uniform '{uniform}' is never looked up with glGetUniformLocation")
        # ...and every sampler the shader reads must be bound to a distinct unit.
        for attribute in re.findall(r"attribute\s+\w+\s+(\w+)\s*;", body):
            if f'"{attribute}"' not in path.read_text(encoding="utf-8"):
                fail(rel, f"{name}: attribute '{attribute}' is never looked up with glGetAttribLocation")

    # The two FSR entry points must both exist; one without the other is a half-upscaler.
    fsr = (JAVA / "core/Fsr.kt").read_text(encoding="utf-8")
    for fn in ("easuFragment", "RCAS_FRAGMENT", "easuCon"):
        if fn not in fsr:
            fail("core/Fsr.kt", f"missing {fn}")


# ------------------------------------------------------------------ honesty

def check_claims() -> None:
    """The panel must not present a number as measured when it is not, and must not claim GSFG."""

    panel = (JAVA / "overlay/Panel.kt").read_text(encoding="utf-8")
    main = (JAVA / "MainActivity.kt").read_text(encoding="utf-8")
    service = (JAVA / "core/UpscaleService.kt").read_text(encoding="utf-8")

    # The frame generator must always be described as what it is.
    if "not neural" not in panel:
        fail("overlay/Panel.kt",
             "the frame-generation toggle no longer says 'not neural'; it must, because it is not")
    if "GSFG" not in panel and "GSFG" not in main:
        fail("MainActivity.kt",
             "the screen no longer says what this is not; the GSFG comparison must stay")

    # A GPU time may only be shown through the measured field, never a literal.
    if re.search(r'"\s*GPU[^"]*?\d+\s*ms', panel):
        fail("overlay/Panel.kt", "a hard-coded GPU time appears in a UI string")

    # The measured value must still be wired up, and must still admit how it was taken.
    for field in ("upscaleMs", "upscaleWhy", "presentedFps", "capturedFps", "generatedPerSec",
                  "neuralMs", "neuralWhy"):
        if field not in panel:
            fail("overlay/Panel.kt", f"the panel stopped showing {field}, a measured value")
        if field not in service:
            fail("core/UpscaleService.kt", f"{field} is gone from the service")

    # The upscaler must be described by its real name.
    if "EASU" not in panel or "RCAS" not in panel:
        fail("overlay/Panel.kt", "the upscaler is no longer named (EASU + RCAS)")

    check_neural_claims(panel)

    # The overlay must never take touches.
    manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
    if "SYSTEM_ALERT_WINDOW" not in manifest:
        fail("AndroidManifest.xml", "no overlay permission declared")
    if "mediaProjection" not in manifest:
        fail("AndroidManifest.xml", "the capture service is not declared as a mediaProjection FGS")
    if "FLAG_NOT_TOUCHABLE" not in service:
        fail("core/UpscaleService.kt",
             "the full-screen overlay is not FLAG_NOT_TOUCHABLE — it would eat every touch")


def check_neural_claims(panel: str) -> None:
    """The numbers the panel states about the network must be the trained model's own numbers.

    They are written into the Kotlin as literals, which means retraining the network would leave the
    screen describing a model that no longer exists. This compares them against the manifest that
    `tools/vfi/train.py` wrote, so that drift fails the build instead of shipping.
    """
    manifest_path = ROOT / "app/src/main/assets/models/vfi.json"
    if not manifest_path.exists():
        fail("assets/models/vfi.json", "the panel describes a network but there is no trained model")
        return
    import json
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    main_src = (JAVA / "MainActivity.kt").read_text(encoding="utf-8")

    # The parameter count, with the thousands separator the panel uses.
    count = f"{manifest['parameters']:,}"
    if count not in panel:
        fail("overlay/Panel.kt",
             f"the panel does not state the real parameter count ({count}) of the shipped model")
    if count not in main_src:
        fail("MainActivity.kt",
             f"the main screen does not state the real parameter count ({count})")

    # Every PSNR quoted on screen must match the manifest to two decimals — checked in both the
    # panel and the main screen, because the same claim in two places drifts independently.
    quoted = set(re.findall(r"(\d+\.\d+)\s*dB", panel + main_src))
    real = {f"{manifest[key]:.2f}" for key in
            ("psnr_model", "psnr_average", "psnr_previous_frame")}
    if not quoted:
        fail("overlay/Panel.kt", "the panel no longer states the network's measured PSNR")
    for value in quoted:
        if value not in real:
            fail("overlay/Panel.kt",
                 f"the panel quotes {value} dB, which is not a score in the trained model's "
                 f"manifest ({', '.join(sorted(real))})")

    # And it must not credit GameSir with the weights.
    if "not GameSir" not in panel:
        fail("overlay/Panel.kt",
             "the panel no longer says the weights are not GameSir's; they are ours, trained here")

    # The panel must say the network was trained on synthetic motion. A score on synthetic data
    # presented as a gameplay score would be the most misleading sentence in the app.
    if "synthetic" not in panel:
        fail("overlay/Panel.kt",
             "the panel no longer says the network was trained on synthetic motion")
    manifest_trained_on = manifest.get("trained_on_gameplay")
    if manifest_trained_on is not False:
        fail("assets/models/vfi.json",
             "the manifest no longer records that training was not on gameplay")


def main() -> int:
    check_shaders()
    check_claims()
    if problems:
        for p in problems:
            print(f"FAIL {p}")
        print(f"\n{len(problems)} problem(s)")
        return min(len(problems), 120)
    print(f"ok — {len(shader_bodies())} shaders checked, claims checked")
    return 0


if __name__ == "__main__":
    sys.exit(main())
