#!/usr/bin/env python3
"""Gate: is a GL context current before the first GL call?

## The bug this exists for

The service created an EGL context, then immediately compiled shaders, generated textures and built
framebuffers — all *before* calling `eglMakeCurrent`. Every one of those calls is a silent no-op with
no context bound:

    glCreateShader(...)  ->  0
    glGenTextures(...)   ->  0
    glGetShaderInfoLog(0) ->  ""        <-- and here is why it was invisible

The failure reported itself as `"FSR shader failed:"` followed by a blank line, because the info log
of shader object 0 is empty. Nothing was upscaling; the app had never rendered a frame.

## What this checks

1. In `renderLoop`, a `makeCurrent` (or an equivalent `makeCurrent` through EglCore) must appear
   before the first `glCreate*` / `glGen*` / `glBind*` / `Pipeline().also`.
2. `releaseSurface` must re-bind the offscreen surface rather than leaving the context with no
   surface — otherwise the objects built at startup become unreachable mid-session.
3. Any compile/link failure message must not be able to render as an empty string.

Run: python3 tools/check_gl.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVICE = ROOT / "app/src/main/java/com/gsfg/core/UpscaleService.kt"

failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


GL_NOOP = re.compile(
    r"\b(glCreateShader|glCreateProgram|glGenTextures|glGenFramebuffers|glBindTexture|"
    r"glShaderSource|glCompileShader|glTexImage2D|glRenderbufferStorage|"
    r"[A-Za-z]+\.Pipeline\(\)|Fsr\.Pipeline\(\)|Fx\.Pipeline\(\)|FrameGen\.Engine\()"
)

MAKE_CURRENT = re.compile(r"[.\s]makeCurrent\s*\(")


def strip_comments(text: str) -> str:
    """Remove // and /* */ comments, preserving line structure so line numbers stay right."""
    text = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def body_of(text: str, signature: str) -> str:
    """The body of the function whose signature line contains `signature`."""
    start = text.find(signature)
    if start < 0:
        return ""
    brace = text.find("{", start)
    if brace < 0:
        return ""
    depth = 0
    for i in range(brace, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return text[brace:i]
    return text[brace:]


def check_context_before_gl() -> None:
    text = strip_comments(SERVICE.read_text(encoding="utf-8"))
    body = body_of(text, "private fun renderLoop()")
    if not body:
        fail("UpscaleService.renderLoop not found")
        return

    first_gl = GL_NOOP.search(body)
    if not first_gl:
        ok("renderLoop makes no GL calls to guard")
        return
    first_current = MAKE_CURRENT.search(body)
    if not first_current:
        fail("renderLoop calls GL (glCreateShader etc.) without ever calling makeCurrent — every "
             "such call is a no-op and the shader log comes back empty")
        return
    if first_current.start() > first_gl.start():
        line = body[:first_gl.start()].count("\n")
        fail(f"renderLoop's first GL call ({first_gl.group(1)}) is at body line {line + 1}, "
             f"before makeCurrent — that call does nothing")
        return
    ok("renderLoop makes the context current before its first GL call")


def check_pbuffer_exists() -> None:
    text = SERVICE.read_text(encoding="utf-8")
    if "createPbufferSurface" not in text:
        fail("no offscreen (pbuffer) surface: there is no way to make the context current before "
             "MediaProjection delivers a frame")
        return
    if not re.search(r"pbuffer\s*=\s*egl!!?\.createPbufferSurface\(\)", text):
        fail("a pbuffer surface is declared but never created in renderLoop")
        return
    ok("an offscreen surface exists and is created at startup")


def check_release_keeps_a_surface() -> None:
    text = SERVICE.read_text(encoding="utf-8")
    body = body_of(text, "private fun releaseSurface()")
    if not body:
        fail("UpscaleService.releaseSurface not found")
        return
    if not MAKE_CURRENT.search(body):
        fail("releaseSurface destroys the window surface without re-binding the offscreen one: "
             "the startup GL objects stay alive but become unreachable")
        return
    ok("releaseSurface falls back to the offscreen surface")


def check_failures_are_legible() -> None:
    """A compile failure must never be able to print an empty explanation.

    The original symptom was `"FSR shader failed:"` with nothing after it, because the info log of
    shader object 0 is "". The guarantee has to live where the log is produced: Fsr must substitute
    text when the driver is silent.
    """
    fsr = ROOT / "app/src/main/java/com/gsfg/core/Fsr.kt"
    if not fsr.exists():
        fail("Fsr.kt not found")
        return
    text = fsr.read_text(encoding="utf-8")
    if "no compile log" not in text:
        fail("Fsr.compile does not substitute a message when the driver returns an empty log — a "
             "blank explanation is how the original failure hid")
        return
    if "glGetShaderInfoLog" not in text:
        fail("Fsr no longer reads the shader info log at all")
        return
    if "would not create a shader object" not in text:
        fail("Fsr.compile does not distinguish 'no shader object' (the no-context symptom) from a "
             "real compile error")
        return
    ok("compile failures always produce a legible explanation")


def check_shader_failure_does_not_kill_capture() -> None:
    """A shader that will not compile must not stop frames being presented.

    The original code did `if (!it.build(...)) { ... running.set(false); return }`, which aborted the
    render loop. Capture was fine; the user saw "waiting for capture" and a blank overlay because the
    loop had already exited over a shader.
    """
    text = SERVICE.read_text(encoding="utf-8")
    # Find each pipeline build guard and require it not to clear `running` inside.
    for m in re.finditer(r"(glOes|gl2d|fx|gen|engine)\s*=\s*[^\n]*\.also\s*\{", text):
        chunk = text[m.end():m.end() + 700]
        if re.search(r"running\.set\(false\)", chunk.split("\n        }")[0]):
            line = text[:m.start()].count("\n") + 1
            fail(f"{SERVICE.name}:{line} stops the render loop when building {m.group(1)} fails — a "
                 f"shader failure must degrade to a passthrough, not end the capture")
            return
    ok("a failed shader build does not stop capture")


def main() -> int:
    print("OpenGL context gate")
    check_context_before_gl()
    check_pbuffer_exists()
    check_release_keeps_a_surface()
    check_failures_are_legible()
    check_shader_failure_does_not_kill_capture()

    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        return min(len(failures), 100)
    print("ok — no GL call can run without a current context")
    return 0


if __name__ == "__main__":
    sys.exit(main())
