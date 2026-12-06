#!/usr/bin/env python3
"""Gate: is every number the HUD shows actually measured, and is every gap stated?

The reference app's HUD shows GPU usage, ray tracing and per-game memory. None of those are
readable by a capture app without root or a Vulkan layer this app does not have, and this project's
whole position is that a fabricated figure is worse than a missing one. So the rule this gate
enforces is:

  * every metric marked `measurable = true` must have a row in `Metrics.readings()` that produces it
    from a real API — not a constant, not a random number, not a formatted guess;
  * every metric marked `measurable = false` must appear in `Metrics.unavailable()` with a reason;
  * the panel and the config screen must still say *why* the missing ones are missing;
  * no numeric literal may be assigned to a value that the HUD presents as a measurement.

Run: python3 tools/check_hud.py
Exit code is the number of failures.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CORE = ROOT / "app/src/main/java/com/gsfg/core"
JAVA = ROOT / "app/src/main/java/com/gsfg"

failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


def metric_keys() -> list[tuple[str, str, bool]]:
    """(key, label, measurable) from Settings.METRICS."""
    text = (CORE / "Settings.kt").read_text(encoding="utf-8")
    block = re.search(r"val METRICS = listOf\((.*?)\n    \)", text, re.S)
    if not block:
        raise SystemExit("Settings.METRICS not found")
    out = []
    for m in re.finditer(r'Metric\("(\w+)", "([^"]+)", (true|false)\)', block.group(1)):
        out.append((m.group(1), m.group(2), m.group(3) == "true"))
    return out


def readings_block() -> str:
    """`readings()` plus every helper it can reach.

    Several readings are produced by their own function — `batteryReading()`, `memoryReading()` —
    rather than inline, so checking only the `buildList` body would miss the very functions that do
    the measuring. Follow one level of `xxxReading()` calls.
    """
    text = (CORE / "Metrics.kt").read_text(encoding="utf-8")
    m = re.search(r"fun readings\(\): List<Reading> = buildList \{(.*?)\n    \}", text, re.S)
    if not m:
        raise SystemExit("Metrics.readings() not found")
    block = m.group(1)
    for helper in set(re.findall(r"(\w+Reading)\(\)", block)):
        hm = re.search(rf"private fun {helper}\(\): Reading\? \{{(.*?)\n    \}}", text, re.S)
        if hm:
            block += "\n" + hm.group(1)
    return block


def unavailable_block() -> str:
    text = (CORE / "Metrics.kt").read_text(encoding="utf-8")
    m = re.search(r"fun unavailable\(\): List<Pair<String, String>> = listOf\((.*?)\n    \)", text, re.S)
    if not m:
        raise SystemExit("Metrics.unavailable() not found")
    return m.group(1)


def check_controls_are_wired() -> None:
    """A control that persists a value nothing reads is a control that does nothing."""
    config = (JAVA / "overlay/ConfigScreen.kt").read_text(encoding="utf-8")
    consumers = "".join(
        p.read_text(encoding="utf-8")
        for p in [
            CORE / "UpscaleService.kt", CORE / "Fx.kt", CORE / "Neural.kt",
            CORE / "Metrics.kt", JAVA / "overlay/Hud.kt", JAVA / "overlay/PanelService.kt",
            JAVA / "overlay/Panel.kt", JAVA / "overlay/UpscaleStub.kt",
        ]
    )
    written = set(re.findall(r'Settings\.set\("(\w+)"', config))
    # Metric toggles go through setMetric(), not set(), so they are checked by their accessor.
    if "Settings.setMetric" in config:
        if "Settings.metricEnabled" not in consumers:
            fail("the metric toggles are saved but the HUD never filters on them")
        else:
            ok("metric toggles are honoured: the HUD filters rows by them")
    inert = sorted(
        key for key in written
        if not re.search(rf"\bSettings\.{re.escape(key)}\b", consumers)
    )
    if inert:
        fail(f"these controls persist a value nothing reads, so they do nothing: {', '.join(inert)}")
    else:
        ok(f"all {len(written)} controls in the config screen are read by something that renders")

    # The preset must move the settings the renderer reads, not just its own label.
    stub = (JAVA / "overlay/UpscaleStub.kt").read_text(encoding="utf-8")
    for key in ("rcasStops", "enhancementLevel", "hdrToneMap", "crtEffect"):
        if f'Settings.set("{key}"' not in stub:
            fail(f"choosing a preset does not set {key}, so the preset is only a label")
    if all(f'Settings.set("{k}"' in stub for k in ("rcasStops", "enhancementLevel")):
        ok("a preset moves the effect settings the renderer reads")


def main() -> int:
    print("HUD honesty gate")
    metrics = metric_keys()
    if not metrics:
        fail("no metrics are declared, so the HUD has nothing to show")
        return 1
    readings = readings_block()
    unavailable = unavailable_block()

    # ---- every measurable metric is produced from a real source ----
    # Mapping from metric key to the API that must appear in readings() for it to be honest.
    sources = {
        "gpu_model": ["gpuRenderer"],
        "cpu_model": ["/proc/cpuinfo", "Build."],
        "cpu_usage": ["Debug.threadCpuTimeNanos"],
        "power": ["BatteryManager", "powerDrawWatts"],
        "frame_rate": ["capturedFps"],
        "frame_graph": ["loopMs", "frameHistory"],
        "memory": ["Debug.MemoryInfo", "getMemoryInfo"],
        "battery": ["BatteryManager"],
    }
    for key, label, measurable in metrics:
        if not measurable:
            continue
        if key not in readings:
            fail(f"{label} is marked measurable but readings() never emits it")
            continue
        wanted = sources.get(key, [])
        if not wanted:
            fail(f"{label} ({key}) has no declared source, so this gate cannot check it")
            continue
        if not any(token in readings for token in wanted):
            fail(f"{label} is emitted without reading {wanted} — is it a made-up number?")
        else:
            ok(f"{label}: emitted from {wanted[0]}")

    # ---- every unmeasurable metric is stated, with a reason ----
    for key, label, measurable in metrics:
        if measurable:
            continue
        # The unavailable list is keyed by the shown label, so match on the label's words.
        first_word = label.split()[0]
        if first_word not in unavailable:
            fail(f"{label} is marked unmeasurable but unavailable() does not explain why")
        else:
            ok(f"{label}: declared unmeasurable, and the reason is shown")

    # ---- and the screens must still say so ----
    hud = (JAVA / "overlay/Hud.kt").read_text(encoding="utf-8")
    if "unavailable()" not in hud:
        fail("the HUD no longer draws the unavailable rows; the gaps would be invisible")
    else:
        ok("the HUD draws the unavailable rows with their reasons")

    config = (JAVA / "overlay/ConfigScreen.kt").read_text(encoding="utf-8")
    if "disabledToggle" not in config:
        fail("the config screen no longer has a disabled control for an unhonourable setting")
    else:
        ok("the config screen renders unhonourable settings as disabled, not as working")
    if "GPU passthrough is listed but disabled" not in config:
        fail("the config screen no longer explains why GPU passthrough is disabled")
    else:
        ok("the config screen says why GPU passthrough is disabled")

    # ---- no invented values ----
    # A reading whose value is a bare numeric literal is the exact thing this gate exists for.
    for m in re.finditer(r'Reading\("(\w+)", "[^"]+", "(\d+(?:\.\d+)?)"', readings):
        fail(f"reading {m.group(1)} shows the constant {m.group(2)} — that is not a measurement")
    if not any(m for m in re.finditer(r'Reading\("\w+", "[^"]+", "\d', readings)):
        ok("no reading is a bare numeric constant")
    for m in re.finditer(r'Reading\("(\w+)", "[^"]+", "(\d+(?:\.\d+)?)', readings):
        fail(f"reading {m.group(1)} starts with a constant {m.group(2)}, which is not measured")

    # ---- the HUD must not claim the effects are something they are not ----
    fx = (CORE / "Fx.kt").read_text(encoding="utf-8")
    if "no real high-dynamic-range signal" not in fx and "8-bit SDR" not in fx:
        fail("Fx.kt no longer admits that the capture is SDR, so calling the curve HDR misleads")
    else:
        ok("the tone map is documented as a highlight rolloff on an SDR capture")
    if "highlight rolloff" not in config and "HDR highlight rolloff" not in config:
        fail("the config screen now calls the tone curve plain HDR without qualifying it")
    else:
        ok("the config screen calls it a highlight rolloff")

    # ---- no control may be inert ----
    # Every setting the config screen writes must be read somewhere that renders. This is the defect
    # that the HUD and preset work both had: a control that persisted a value nothing consumed, so
    # the switch flipped and the picture did not change.
    check_controls_are_wired()

    # ---- the frame multiplier must describe its real cost ----
    if "very likely to exceed" not in config and "cost scales" not in config.lower():
        fail("the config screen no longer warns that higher multipliers cost more")
    else:
        ok("the config screen states that the multiplier costs more")

    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        return min(len(failures), 100)
    print(f"ok — {len(metrics)} metrics: "
          f"{sum(1 for _, _, m in metrics if m)} measured, "
          f"{sum(1 for _, _, m in metrics if not m)} declared unavailable")
    return 0


if __name__ == "__main__":
    sys.exit(main())
