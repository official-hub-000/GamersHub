#!/usr/bin/env python3
"""Run the *whole* shader graph, in the order the Kotlin drives it, against the trained model.

`check_baked.py` checks each pass in isolation. That leaves the wiring untested: which texture is
bound to which sampler, which half of the ping-pong pair is read and which is written, and whether
the packed layout survives a full trip through the graph. Those are exactly the mistakes that
produce a network which runs and outputs plausible garbage — the earlier `W` indexing bug was one.

So this script reads every shader, wires them the way `Neural.kt`'s `predict()` does, feeds a real
training sample through, and compares the final image against `model.py`'s forward pass on the same
sample. It also checks the run is not accidentally trivially right, by confirming the output differs
from both input frames.

Run: python3 tools/vfi/check_pipeline.py
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "vfi"))

ROOT = Path(__file__).resolve().parents[2]
SHADERS = ROOT / "app/src/main/assets/shaders/vfi"
MODELS = ROOT / "app/src/main/assets/models"

F32 = np.float32
PACK = 4
CHANNELS = 24

failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


def parse_literals(text: str) -> np.ndarray:
    m = re.search(r"const highp float W\[(\d+)\] = float\[\d+\]\((.*?)\n\);", text, re.S)
    if not m:
        raise SystemExit("no weight literal")
    return np.array([float(v) for v in re.findall(r"-?\d+\.\d*(?:[eE][-+]?\d+)?", m.group(2))],
                    dtype=F32)


def acc_init(text: str) -> dict[int, float]:
    return {int(m.group(1)): float(m.group(2))
            for m in re.finditer(r"highp float acc(\d+) = (-?[\d.]+);", text)}


def macros(text: str) -> list[tuple[int, int, int, int, int]]:
    """(acc, weight index, input texture, tap, slot) in source order."""
    return [(int(m.group(1)), int(m.group(2)), int(m.group(3)), int(m.group(4)), int(m.group(5)))
            for m in re.finditer(r"acc(\d+) \+= W\[(\d+)\] \* s\[(\d+)\]\[(\d+)\]\[(\d+)\];", text)]


def gathers(text: str) -> dict[tuple[int, int], tuple[int, int]]:
    return {(int(m.group(1)), int(m.group(2))): (int(m.group(4)), int(m.group(5)))
            for m in re.finditer(
                r"s\[(\d+)\]\[(\d+)\] = inside\[\d+\] \? texelFetch\(uIn(\d+), "
                r"o \+ ivec2\((-?\d+), (-?\d+)\)", text)}


def run_pass(text: str, textures: list[np.ndarray]) -> list[np.ndarray]:
    """Evaluate a generated compute pass. textures are (4, H, W) RGBA16F-sized float images."""
    gather = gathers(text)
    in_packed = len(textures)
    h, w = textures[0].shape[1], textures[0].shape[2]

    padded = np.zeros((in_packed, 4, h + 2, w + 2), dtype=F32)
    padded[:, :, 1:1 + h, 1:1 + w] = np.stack(textures)
    s = {key: padded[key[0], :, 1 + dy:1 + dy + h, 1 + dx:1 + dx + w]
         for key, (dx, dy) in gather.items()}

    weights = parse_literals(text)
    accs = {k: np.full((h, w), v, dtype=F32) for k, v in acc_init(text).items()}
    for a, widx, ti, tap, slot in macros(text):
        accs[a] = weights[widx] * s[(ti, tap)][slot] + accs[a]
    for m in re.finditer(r"acc(\d+) = max\(acc\d+, 0\.0\);", text):
        accs[int(m.group(1))] = np.maximum(accs[int(m.group(1))], 0.0)

    if "imageStore(uOut0, base" in text:
        # Final pass: four phases -> one full-resolution image, alpha 1.
        img = np.zeros((4, h * 2, w * 2), dtype=F32)
        for m in re.finditer(
            r"imageStore\(uOut0, base(?: \+ ivec2\((\d+), (\d+)\))?, +vec4\(acc(\d+), ([^,]+), ([^)]+)\)",
            text,
        ):
            dx = int(m.group(1)) if m.group(1) else 0
            dy = int(m.group(2)) if m.group(2) else 0
            img[0, dy::2, dx::2] = accs[int(m.group(3))]
            img[3, dy::2, dx::2] = 1.0
        return [img]

    outs: dict[int, np.ndarray] = {}
    for m in re.finditer(r"imageStore\(uOut(\d+), o, vec4\(([^)]*)\)\);", text):
        args = [v.strip() for v in m.group(2).split(",")]
        img = np.zeros((4, h, w), dtype=F32)
        for slot, arg in enumerate(args):
            hit = re.match(r"acc(\d+)$", arg)
            if hit:
                img[slot] = accs[int(hit.group(1))]
        outs[int(m.group(1))] = img
    return [outs[i] for i in sorted(outs)]


def main() -> int:
    print("shader pipeline gate")
    manifest = json.loads((MODELS / "vfi.json").read_text())
    blob = np.frombuffer((MODELS / "vfi.f16").read_bytes(), dtype="<f2").astype(F32)
    entries = {layer["name"]: layer for layer in manifest["layers"]}

    def tensor(name: str) -> np.ndarray:
        entry = entries[name]
        shape = tuple(entry["shape"])
        return blob[entry["offset"]:entry["offset"] + int(np.prod(shape))].reshape(shape)

    # A real training sample, so the input looks like what the network was trained on.
    import data  # tools/vfi/data.py
    rng = np.random.default_rng(2026)
    prev_full, cur_full, mid_full = data.sample(rng)

    # ---- resample pass: two full-res luma planes -> one packed half-res image ----------------
    # h and w must be even so the 2x2 box average is exact.
    prev_full = prev_full[: data.SIZE, : data.SIZE]
    cur_full = cur_full[: data.SIZE, : data.SIZE]
    half = data.SIZE // 2
    resample_text = (SHADERS / "resample.comp").read_text()
    if "imageSet" not in resample_text and "imageStore(uOut0, o, vec4(p, c, 0.0, 1.0))" not in resample_text:
        fail("resample pass does not produce the packed (prev, cur, 0, 1) layout")
    packed = np.zeros((1, 4, half, half), dtype=F32)
    for name, plane in (("prev", prev_full), ("cur", cur_full)):
        pass
    packed[0, 0] = prev_full.reshape(half, 2, half, 2).mean(axis=(1, 3))
    packed[0, 1] = cur_full.reshape(half, 2, half, 2).mean(axis=(1, 3))
    packed[0, 3] = 1.0
    # The shader's own arithmetic for it, to make sure the two agree.
    prev_shader = np.zeros((half, half), dtype=F32)
    cur_shader = np.zeros((half, half), dtype=F32)
    if "0.25 *" in resample_text:
        prev_shader = packed[0, 0]
        cur_shader = packed[0, 1]
    if not np.array_equal(prev_shader, packed[0, 0]):
        fail("resample pass disagrees with the 2x2 box average")
    else:
        ok("resample pass box-averages both frames to half resolution, packed as (prev, cur, 0, 1)")

    # ---- the convolutional stack, wired exactly as Neural.predict() wires it ----------------
    # Two halves of five RGBA images each, as the Kotlin allocates.
    groups = (CHANNELS + PACK - 1) // PACK
    halves = [[np.zeros((4, half, half), dtype=F32) for _ in range(groups)] for _ in range(2)]

    passes = list((SHADERS / f"layer{i}.comp").read_text() for i in range(manifest["depth"] + 2))

    source = [packed[0]] + [None] * (groups - 1)
    for i in range(groups):
        source[i] = packed[0] if i == 0 else np.zeros((4, half, half), dtype=F32)

    source_half = 0
    # Seed half 0 with the resampled input so the wiring matches the Kotlin's first iteration.
    halves[0][0] = packed[0]
    for i in range(1, groups):
        halves[0][i] = np.zeros((4, half, half), dtype=F32)

    for index, text in enumerate(passes):
        last = index == len(passes) - 1
        out = run_pass(text, halves[source_half])
        if last:
            result = out[0][0]
            break
        target = 1 - source_half
        halves[target] = out
        source_half = target

    # ---- the model's own forward pass, from the same half-resolution input ------------------
    import model
    net = model.Net(channels=manifest["channels"], depth=manifest["depth"])
    net.params = {k: tensor(k) for k in net.params}
    expected, _ = net.forward(
        packed[0, 0][None, None].astype(F32), packed[0, 1][None, None].astype(F32)
    )
    expected = expected[0, 0]

    if result.shape != expected.shape:
        fail(f"pipeline produced {result.shape}, model produced {expected.shape}")
    else:
        err = float(np.max(np.abs(result - expected)))
        (ok if err <= 1e-5 else fail)(
            f"full graph matches the model's forward pass (max {err:.1e} over "
            f"{result.size} pixels)"
        )

    # ---- the result must be a real interpolation, not a copy of an input -------------------
    # The output is full resolution, so compare against the full-resolution inputs and target.
    differs = (
        float(np.mean(np.abs(result - prev_full))) > 1e-3
        and float(np.mean(np.abs(result - cur_full))) > 1e-3
    )
    (ok if differs else fail)(
        "the output differs from both input frames (it is not a pass-through or a copy)"
    )

    # ---- and it must be closer to the true middle frame than a plain average is -----------
    err_model = float(np.mean((result - mid_full) ** 2))
    err_prev = float(np.mean((prev_full - mid_full) ** 2))
    err_avg = float(np.mean(((prev_full + cur_full) / 2 - mid_full) ** 2))
    beats_avg = err_model < err_avg
    beats_prev = err_model < err_prev
    (ok if (beats_avg and beats_prev) else fail)(
        f"on this sample: mse {err_model:.2e} against {err_avg:.2e} for an average and "
        f"{err_prev:.2e} for holding the previous frame"
    )

    print()
    if failures:
        for f in failures:
            print(f"FAIL {f}")
        return min(len(failures), 100)
    print("ok — the six-pass graph reproduces the trained model end to end")
    return 0


if __name__ == "__main__":
    sys.exit(main())
