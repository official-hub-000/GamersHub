#!/usr/bin/env python3
"""Gate: can pressing Start kill the process?

## The bug this exists for

`MediaProjection.createVirtualDisplay` throws `IllegalStateException` on target SDK 34 and up when
the projection has no registered `MediaProjection.Callback`:

    Must register a callback before starting capture, to manage resources in response to
    MediaProjection states.
        at android.media.projection.MediaProjection.createVirtualDisplay(MediaProjection.java:214)

The service called it with no callback registered, on a background thread with nothing to catch it.
Pressing Start ended the process. The user's report was "the app crashed when I pressed Start", and
nothing in the app could have told them why — the exception went to the default handler.

Two things had to be true at once for that to be fatal: a required API call missing, and a
background thread with no safety net. This gate checks both, because either alone is a latent crash.

## What it checks

1. `registerCallback` is called before `createVirtualDisplay` in `startLoop`.
2. `createVirtualDisplay` is inside a `try`.
3. The render thread body is wrapped, so a throw becomes a message.
4. `addView` on every overlay window is wrapped (BadTokenException is a process death).
5. Nothing that starts a service from an Activity result callback is unguarded.

Run: python3 tools/check_gl.py && python3 tools/check_android.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "app/src/main/java/com/gsfg"

failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


def strip_comments(text: str) -> str:
    """Remove comments, preserving length so offsets and line numbers stay meaningful."""
    text = re.sub(r"/\*.*?\*/", lambda m: re.sub(r"[^\n]", " ", m.group(0)), text, flags=re.S)
    return re.sub(r"//[^\n]*", lambda m: " " * len(m.group(0)), text)


def read(path: Path) -> str:
    return strip_comments(path.read_text(encoding="utf-8")) if path.exists() else ""


def enclosing_try_contains(text: str, index: int) -> bool:
    """Is the statement at `index` inside a try block?"""
    before = text[:index]
    # Nearest unmatched 'try {' going backwards. Cheap but correct for well-braced code.
    depth = 0
    i = index
    while i > 0:
        i -= 1
        if before[i] == "}":
            depth += 1
        elif before[i] == "{":
            if depth == 0:
                # Find what precedes this opening brace.
                head = before[max(0, i - 40):i].strip()
                return head.endswith("try")
            depth -= 1
    return False


def check_projection_callback() -> None:
    text = read(JAVA / "core/UpscaleService.kt")
    if not text:
        fail("UpscaleService.kt not found")
        return
    reg = text.find("registerCallback")
    create = text.find("createVirtualDisplay")
    if reg < 0:
        fail("no MediaProjection.Callback is ever registered: createVirtualDisplay throws "
             "IllegalStateException on targetSdk 34+, which kills the process")
        return
    if create < 0:
        ok("no createVirtualDisplay call to guard")
        return
    if reg > create:
        fail("registerCallback appears after createVirtualDisplay: the callback must be registered "
             "first or the call throws")
        return
    if not enclosing_try_contains(text, create):
        fail("createVirtualDisplay is not inside a try: it throws SecurityException on stale "
             "consent and IllegalStateException without a callback, either of which is fatal")
        return
    ok("MediaProjection.Callback is registered before createVirtualDisplay, inside a try")


def check_threads_are_wrapped() -> None:
    text = read(JAVA / "core/UpscaleService.kt")
    if "private fun renderLoopBody()" not in text:
        fail("renderLoop is not split from a body that can be caught: an uncaught throw on the "
             "render thread terminates the process")
        return
    # The thread that runs it must also be protected.
    m = re.search(r'Thread\(\{\s*\n?\s*try', text)
    if not m:
        fail("the render Thread is started without a try around its body")
        return
    ok("the render thread's body is wrapped so a throw becomes a message")


def check_overlay_addview_is_wrapped() -> None:
    offenders = 0
    for path in sorted(JAVA.rglob("*.kt")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for m in re.finditer(r"wm\.addView\(", text):
            # runCatching { wm.addView(...) } or inside a try
            window = text[max(0, m.start() - 60):m.start()]
            if "runCatching" in window or enclosing_try_contains(text, m.start()):
                continue
            line = text[:m.start()].count("\n") + 1
            fail(f"{path.name}:{line} wm.addView is not wrapped: BadTokenException here is a "
                 f"process death")
            offenders += 1
    if offenders == 0:
        ok("every overlay addView is wrapped")


def check_service_start_is_wrapped() -> None:
    text = read(JAVA / "MainActivity.kt")
    if not text:
        fail("MainActivity.kt not found")
        return
    for call in ("UpscaleService.start(", "PanelService.start("):
        idx = text.find(call)
        if idx < 0:
            continue
        window = text[max(0, idx - 80):idx]
        if "runCatching" not in window:
            fail(f"MainActivity calls {call.rstrip('(')} without runCatching: a foreground-service "
                 f"start that the system refuses throws, on the UI thread")
            return
    ok("service starts from the Activity are guarded")


def check_crash_is_recorded() -> None:
    """The app must be able to name its own crashes on the next launch."""
    text = read(JAVA / "MainActivity.kt")
    if "setDefaultUncaughtExceptionHandler" not in text:
        fail("no uncaught-exception handler: a crash is only visible as a system dialog full of "
             "ActivityThread frames, naming nothing in this app")
        return
    if "reportPreviousCrash" not in text:
        fail("the recorded crash is never shown")
        return
    # It must run after the views exist, or it writes into a lateinit TextView that is still null.
    on_create = text.find("override fun onCreate")
    setup = text.find("setContentView(configView())", on_create)
    report = text.find("reportPreviousCrash()", on_create)
    if on_create >= 0 and report >= 0 and setup >= 0 and report < setup:
        fail("reportPreviousCrash runs before setContentView: `status` is still uninitialised and "
             "that is a crash on launch")
        return
    ok("crashes are recorded and reported once the views exist")


def main() -> int:
    print("Android runtime gate")
    check_projection_callback()
    check_threads_are_wrapped()
    check_overlay_addview_is_wrapped()
    check_service_start_is_wrapped()
    check_crash_is_recorded()

    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        return min(len(failures), 100)
    print("ok — pressing Start reports failures instead of dying")
    return 0


if __name__ == "__main__":
    sys.exit(main())
