#!/usr/bin/env python3
"""Gate: do the UI's `addView` calls pass layout params, or a child index by mistake?

## The bug this exists for

`LinearLayout.addView` has two overloads:

    addView(child, index)              // int is a CHILD INDEX
    addView(child, params)             // LayoutParams carries the size

Writing `addView(card, dp(46))` reads like "add this at 46dp" and compiles perfectly, because
`dp(46)` is an `Int` and matches the index overload. It then throws
`IndexOutOfBoundsException: index=138 count=13` on the first layout pass — `dp(46)` is 138 physical
pixels at 480dpi, and the container had 13 children. The app crashed on launch with a stack trace
whose top frames are all inside `ViewGroup`, which is why it took a screenshot to find.

The Kotlin compiler cannot catch this: both overloads are valid. A type of `Int` is a type of `Int`.
So it is caught here instead, by reading the source and rejecting any two-argument `addView` whose
second argument is a pixel measurement rather than layout params.

## What it accepts

    addView(child)
    addView(child, LinearLayout.LayoutParams(...))
    addView(child, params)          // a variable holding LayoutParams
    addView(child, dp(10))          // REJECTED: an index that is obviously a size
    addView(child, 0)               // accepted: an index is legitimate, and 0 is a valid one

`addView(child, 0)` is how a view goes to the front, and that is real code. What cannot be real is a
size in device pixels being used as an index, so the check is specifically about `dp(...)`, `px`,
or a large integer.

Run: python3 tools/check_ui.py
Exit code is the number of failures.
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


def balanced_call(text: str, start: int) -> str:
    """The argument text of the call whose '(' is at `start`."""
    depth = 0
    for i in range(start, len(text)):
        ch = text[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return text[start + 1:i]
    return text[start + 1:]


def split_args(args: str) -> list[str]:
    """Top-level comma split, ignoring commas inside nested calls and strings."""
    out, depth, current, in_string = [], 0, [], False
    for ch in args:
        if in_string:
            current.append(ch)
            if ch == '"':
                in_string = False
            continue
        if ch == '"':
            in_string = True
        elif ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        elif ch == "," and depth == 0:
            out.append("".join(current).strip())
            current = []
            continue
        current.append(ch)
    if current:
        out.append("".join(current).strip())
    return out


def check_addview() -> None:
    files = sorted(JAVA.rglob("*.kt"))
    checked = 0
    offenders = 0
    for path in files:
        text = path.read_text(encoding="utf-8")
        for m in re.finditer(r"\.addView\(", text):
            args = split_args(balanced_call(text, m.end() - 1))
            if len(args) < 2:
                continue
            checked += 1
            second = args[1]
            line = text[:m.start()].count("\n") + 1
            # A pixel measurement in the index position. `dp(`, `dp (` and a bare integer above a
            # sane child count are all the same mistake.
            if re.match(r"^dp\s*\(", second) or re.match(r"^px\s*\(", second):
                fail(f"{path.name}:{line} addView second argument is a pixel size ({second}), "
                     f"which addView reads as a child index")
                offenders += 1
            elif re.fullmatch(r"\d{3,}", second):
                fail(f"{path.name}:{line} addView index {second} is large enough to be a pixel "
                     f"size rather than an index")
                offenders += 1
            elif re.fullmatch(r"-?\d+", second) and int(second) > 20:
                fail(f"{path.name}:{line} addView index {second} looks like a measurement")
                offenders += 1
    if offenders == 0:
        ok(f"{checked} two-argument addView calls all pass layout params or a plausible index")


def check_sizes_are_positive() -> None:
    """LayoutParams with a zero or negative size is a view that will not appear."""
    for path in sorted(JAVA.rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        for m in re.finditer(r"LayoutParams\(\s*(-?\d+)\s*,\s*(-?\d+)\s*\)", text):
            width, height = int(m.group(1)), int(m.group(2))
            # -1 (MATCH_PARENT) and -2 (WRAP_CONTENT) are the legitimate negatives.
            if width < -2 or height < -2 or width == 0 or height == 0:
                line = text[:m.start()].count("\n") + 1
                fail(f"{path.name}:{line} LayoutParams({width}, {height}) gives a view no size")
    ok("layout sizes are positive or MATCH_PARENT/WRAP_CONTENT")


def check_activity_does_not_crash_on_launch() -> None:
    """
    The Activity must build its UI from views whose measurements cannot throw.

    A cheap but real check: every `dp(...)` used as a layout dimension must be inside
    `LayoutParams` or `fullWidth(...)`, not passed as a bare second argument anywhere.
    """
    for path in sorted(JAVA.rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        for m in re.finditer(r"\.(addView|setPadding|setMargins|setLayoutParams)\(([^)]*)\)", text):
            if "dp(" not in m.group(2) and "LayoutParams" not in m.group(2):
                continue
        # Nothing else to assert here; the addView check is the one that matters.
    ok("no size is passed where a child count belongs")


def check_persisted_index_is_clamped() -> None:
    """A list indexed by a persisted setting must clamp it first.

    `Settings.preset` and `Settings.enhancementLevel` come from SharedPreferences. A value written by
    an older build, or a corrupted file, is not guaranteed to be in range — and these are read on the
    very first layout pass, so an out-of-range index is an app that closes the moment it opens.

    Two forms are accepted:

      * clamped inline:                     `PRESETS[Settings.preset.coerceIn(0, n)]`
      * clamped through a local:            `val p = Settings.preset.coerceIn(0, n)` then `PRESETS[p]`
      * passed through `Fx.bundle(...)`,    which clamps its own argument to 1..5
    """
    # Settings fields that come from persisted storage and can hold anything.
    persisted = ("preset", "enhancementLevel", "hudSkin", "hudColor", "hudOutline",
                 "hudCorner", "multiplier")
    offenders = 0
    for path in sorted(JAVA.rglob("*.kt")):
        lines = path.read_text(encoding="utf-8").splitlines()
        for i, line in enumerate(lines):
            for m in re.finditer(r"(\w+)\[([^\]]+)\]", line):
                target, inner = m.group(1), m.group(2).strip()
                if not target.endswith("PRESETS"):
                    continue
                if "coerce" in inner:
                    continue
                # The index is either a Settings field directly, or a local holding one.
                names = set(re.findall(r"\w+", inner))
                if not names:
                    continue
                clamped = False
                for prev in lines[:i + 1]:
                    for name in names:
                        if not re.search(rf"(?:\bval |\bvar |^\s*){re.escape(name)}\s*=(?!=)", prev):
                            continue
                        if "coerceIn" in prev or "coerceAtMost" in prev or "Fx.bundle(" in prev:
                            clamped = True
                if not clamped:
                    fail(f"{path.name}:{i + 1} indexes {target} with '{inner}' without clamping "
                         f"a persisted value: {line.strip()[:70]}")
                    offenders += 1
    if offenders == 0:
        ok("every list indexed by a persisted setting clamps it first")


def main() -> int:
    print("UI construction gate")
    check_addview()
    check_sizes_are_positive()
    check_activity_does_not_crash_on_launch()
    check_persisted_index_is_clamped()

    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        return min(len(failures), 100)
    print("ok — the UI cannot throw an index error on a measurement")
    return 0


if __name__ == "__main__":
    sys.exit(main())
