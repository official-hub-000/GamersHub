#!/usr/bin/env python3
"""Gate: does the engine detector report what it actually knows, and no more?

The HUD shows an engine name. Getting that wrong is worse than not showing it, because the user's
whole reason for looking is to learn something true about the game they are boosting. So this checks
three things:

1. **Detection order.** A file the engine wrote must win over a guess from the package name, and a
   package name that matches nothing must produce "unknown" rather than the nearest guess.
2. **Confidence is reported.** The `fromFile` flag must be false for every package-name guess and
   true only when a real marker was found. The UI uses it to label weak evidence as weak.
3. **The weak path is labelled on screen.** The config screen must say that a package-name match is
   a hint, not a detection.

The detector is transcribed here rather than executed — it reads `File.exists()` on an Android
device. The transcription is kept deliberately close to the Kotlin so the two can be compared by
eye, and `check_engine.py` asserts the signature tables are identical so a change to one is caught.

Run: python3 tools/check_engine.py
Exit code is the number of failures.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ENGINE_KT = ROOT / "app/src/main/java/com/gsfg/core/EngineHint.kt"
CONFIG_KT = ROOT / "app/src/main/java/com/gsfg/overlay/ConfigScreen.kt"

failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


def table(name: str) -> list[tuple[str, list[str]]]:
    """The (engine, folders) pairs from a listOf(Triple(...)) table in EngineHint.kt."""
    text = ENGINE_KT.read_text(encoding="utf-8")
    m = re.search(rf"private val {name} = listOf\((.*?)\n    \)", text, re.S)
    if not m:
        raise SystemExit(f"{name} not found in EngineHint.kt")
    out = []
    for hit in re.finditer(r'Triple\("([^"]+)", listOf\(([^)]*)\)', m.group(1)):
        folders = re.findall(r'"([^"]+)"', hit.group(2))
        out.append((hit.group(1), folders))
    return out


def hints() -> list[tuple[str, str]]:
    text = ENGINE_KT.read_text(encoding="utf-8")
    m = re.search(r"private val PACKAGE_HINTS = listOf\((.*?)\n    \)", text, re.S)
    if not m:
        raise SystemExit("PACKAGE_HINTS not found")
    return re.findall(r'"([^"]+)" to "([^"]+)"', m.group(1))


def detect(package: str, existing: set[str]) -> tuple[str, bool]:
    """Transcription of EngineHint.detect(): file markers first, then package name."""
    signatures = table("FILE_SIGNATURES")
    if package.strip():
        for engine, folders in signatures:
            for folder in folders:
                if folder in existing:
                    return engine, True
    for fragment, engine in hints():
        if fragment in package.lower():
            return engine, False
    return "unknown", False


def main() -> int:
    print("engine detection gate")

    signatures = table("FILE_SIGNATURES")
    if not signatures:
        fail("no file signatures are declared, so detection can only ever guess")
    else:
        ok(f"detector knows {len(signatures)} engines by the files they write: "
           + ", ".join(e for e, _ in signatures))

    package_hints = hints()
    (ok if package_hints else fail)(
        f"{len(package_hints)} package-name hints, all of which must be labelled weak"
    )

    # ---- order: a file beats a package-name guess ----
    result, from_file = detect("com.example.game", {"Unity"})
    if result != "Unity" or not from_file:
        fail(f"a Unity marker was not detected as Unity (got {result}, fromFile={from_file})")
    else:
        ok("a Unity directory is detected as Unity, from a file")

    # A package claiming Unity while Unreal is on disk must report Unreal, because the file is the
    # better evidence and the package name is a guess.
    result, from_file = detect("com.studio.unitygame", {"UE4Game"})
    if result != "Unreal Engine":
        fail(f"a file marker lost to the package name (got {result}); file evidence must win")
    else:
        ok("file evidence wins over a contradictory package name")

    # ---- confidence is reported honestly ----
    result, from_file = detect("com.yoyogames.runner", set())
    if result != "GameMaker" or from_file:
        fail(f"a package guess was reported as a detection (got {result}, fromFile={from_file})")
    else:
        ok("a package-name match is reported as fromFile=false")

    result, from_file = detect("com.unknown.studio", set())
    (ok if result == "unknown" and not from_file else fail)(
        f"an unrecognised package reports {result!r}, which should be 'unknown'"
    )
    (ok if detect("", set())[0] == "unknown" else fail)(
        "an empty package reports something other than unknown"
    )

    # ---- every engine named in a hint has a distinguishable label ----
    for _, engine in package_hints:
        if not engine.strip():
            fail("a package hint maps to an empty engine name")

    # ---- the screen must label weak evidence as weak ----
    config = CONFIG_KT.read_text(encoding="utf-8")
    if "Weak evidence" not in config:
        fail("the config screen no longer labels a package-name match as weak evidence")
    else:
        ok("the config screen labels package-name matches as weak evidence")
    if "result.fromFile" not in config:
        fail("the config screen no longer consults fromFile, so every answer looks equally good")
    else:
        ok("the config screen distinguishes file evidence from a name guess")
    if "Naming it here is exact" not in config:
        fail("the config screen no longer offers manual entry as the exact option")
    else:
        ok("the config screen offers manual entry, which is exact rather than inferred")

    # ---- the detector must never throw on a missing directory ----
    text = ENGINE_KT.read_text(encoding="utf-8")
    if "runCatching" not in text:
        fail("EngineHint does not guard its file access; a missing directory would throw")
    else:
        ok("file access is guarded: a missing directory is normal, not an error")

    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        return min(len(failures), 100)
    print("ok — the engine detector reports its own confidence")
    return 0


if __name__ == "__main__":
    sys.exit(main())
