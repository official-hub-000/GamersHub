#!/usr/bin/env python3
"""Does the baked shader actually compute the trained network?

Three things can be independently true or false, so they get checked separately.

1. **The literals are the weights.** Every number in the shader is re-read from the source text and
   compared against the float16 blob, in the order the shader indexes it. A bake that rounded
   differently, dropped a value, or emitted the float32 originals fails here.
2. **The shader's arithmetic is the model's.** The emitted gather/accumulate sequence is parsed back
   out of the GLSL and evaluated on a test image, then compared against a numpy forward pass. This is
   what catches a weight laid out in the wrong order — the failure mode that yields a shader which
   runs, produces a plausible-looking picture, and is completely wrong.
3. **The bindings fit the hardware.** ES 3.1 guarantees 16 texture units and 8 image units per stage.
   A pass that asks for more will fail to link on real devices, so the limits are asserted here
   rather than discovered on a phone.

Run: python3 tools/vfi/check_baked.py
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
SHADERS = ROOT / "app/src/main/assets/shaders/vfi"
MODELS = ROOT / "app/src/main/assets/models"

F32 = np.float32
PACK = 4

# ES 3.1 guaranteed per-stage minimums. Not one particular GPU's numbers: the floor every device
# that reports ES 3.1 must meet.
MAX_TEXTURE_UNITS = 16
MAX_IMAGE_UNITS = 8

failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


def parse_literals(text: str) -> np.ndarray:
    m = re.search(r"const highp float W\[(\d+)\] = float\[\d+\]\((.*?)\n\);", text, re.S)
    if not m:
        raise SystemExit("no weight literal in the shader")
    declared = int(m.group(1))
    values = [float(v) for v in re.findall(r"-?\d+\.\d*(?:[eE][-+]?\d+)?", m.group(2))]
    if len(values) != declared:
        raise SystemExit(f"literal declares {declared} values but has {len(values)}")
    return np.array(values, dtype=F32)


def evaluate(text: str, inputs: np.ndarray) -> np.ndarray:
    """Run one shader's arithmetic on CPU by re-reading its emitted statements.

    `inputs` is (packed_textures, 4, H, W) — the RGBA texels the shader would sample. Returns
    (output_channels, H, W) or, for the layer that ends in the pixel shuffle, (2H, 2W).
    """
    size_m = re.search(r"ivec2 size = textureSize\(uIn0, 0\);", text)
    if not size_m:
        raise SystemExit("shader does not declare its input size the expected way")

    # Gathers: which (texture, tap) each s[i][tap] reads.
    gathers: dict[tuple[int, int], tuple[int, int]] = {}
    for m in re.finditer(
        r"s\[(\d+)\]\[(\d+)\] = inside\[\d+\] \? texelFetch\(uIn(\d+), o \+ ivec2\((-?\d+), (-?\d+)\)",
        text,
    ):
        assert int(m.group(1)) == int(m.group(3)), "gather texture index does not match its slot"
        gathers[(int(m.group(1)), int(m.group(2)))] = (int(m.group(4)), int(m.group(5)))

    in_packed, _, h, w = inputs.shape
    if len(gathers) != in_packed * 9:
        fail(f"found {len(gathers)} gathers, expected {in_packed * 9}")

    # Zero outside the frame, matching the zero padding the model was trained with.
    padded = np.zeros((in_packed, 4, h + 2, w + 2), dtype=F32)
    padded[:, :, 1:1 + h, 1:1 + w] = inputs
    s = {key: padded[key[0], :, 1 + dy:1 + dy + h, 1 + dx:1 + dx + w]
         for key, (dx, dy) in gathers.items()}

    weights = parse_literals(text)

    # Accumulators in file order: declared, then initialised, then the multiply-add chain.
    accs: dict[int, np.ndarray] = {}
    for m in re.finditer(r"highp float acc(\d+) = (-?[\d.]+);", text):
        accs[int(m.group(1))] = np.full((h, w), F32(float(m.group(2))), dtype=F32)
    for m in re.finditer(
        r"acc(\d+) \+= W\[(\d+)\] \* s\[(\d+)\]\[(\d+)\]\[(\d+)\];", text
    ):
        a, widx, ti, tap, slot = (int(m.group(k)) for k in range(1, 6))
        accs[a] = weights[widx] * s[(ti, tap)][slot] + accs[a]
    for m in re.finditer(r"acc(\d+) = max\(acc\d+, 0\.0\);", text):
        a = int(m.group(1))
        accs[a] = np.maximum(accs[a], 0.0)

    stores = re.findall(r"imageStore\(uOut(\d+), o, vec4\(([^)]*)\)\);", text)
    # The layer that ends in the pixel shuffle stores at `base + offset`, not at `o`. That pattern,
    # not the number of stores, is what identifies it: a wide hidden layer also has several stores.
    if "imageStore(uOut0, base" in text:
        out = np.zeros((h * 2, w * 2), dtype=F32)
        for m in re.finditer(
            r"imageStore\(uOut0, base(?: \+ ivec2\((\d+), (\d+)\))?, +vec4\(acc(\d+)", text
        ):
            dx = int(m.group(1)) if m.group(1) else 0
            dy = int(m.group(2)) if m.group(2) else 0
            out[dy::2, dx::2] = accs[int(m.group(3))]
        return out
    if not stores:
        raise SystemExit("no imageStore in the shader")
    channels = []
    for m in re.finditer(r"imageStore\(uOut(\d+), o, vec4\(([^)]*)\)\);", text):
        args = [a.strip() for a in m.group(2).split(",")]
        group = int(m.group(1))
        for slot, arg in enumerate(args):
            acc = re.match(r"acc(\d+)$", arg)
            if acc:
                channels.append((group * PACK + slot, accs[int(acc.group(1))]))
    return np.stack([a for _, a in sorted(channels)])


def main() -> int:
    print("baked model gate")
    manifest_path = MODELS / "vfi.json"
    if not manifest_path.exists():
        print("no trained model — run tools/vfi/train.py first")
        return 1
    manifest = json.loads(manifest_path.read_text())
    blob = np.frombuffer((MODELS / "vfi.f16").read_bytes(), dtype="<f2").astype(F32)
    entries = {layer["name"]: layer for layer in manifest["layers"]}

    def tensor(name: str) -> np.ndarray:
        layer = entries[name]
        shape = tuple(layer["shape"])
        start = layer["offset"]
        return blob[start:start + int(np.prod(shape))].reshape(shape)

    channels = manifest["channels"]
    depth = manifest["depth"]
    outline = [("w0", 2, channels, True)]
    outline += [(f"w{i + 1}", channels, channels, True) for i in range(depth)]
    outline += [(f"w{depth + 1}", channels, PACK, False)]

    # ---- 1. the literals are the weights, in the order the shader indexes them --------------
    # conv_weights() lays the tensor out as (out, in_packed, slot, 3, 3); the shader indexes it as
    # W[out * in_packed * 9 + in_packed_idx * 9 + tap].
    def expected_literals(weight: np.ndarray, in_channels: int) -> np.ndarray:
        in_packed = (in_channels + PACK - 1) // PACK
        flat = np.zeros((weight.shape[0], in_packed * PACK, 3, 3), dtype=F32)
        flat[:, :in_channels] = weight
        packed = flat.reshape(weight.shape[0], in_packed, PACK, 3, 3)
        return packed.astype(np.float16).astype(F32).reshape(-1)

    for idx, (name, in_ch, out_ch, _) in enumerate(outline):
        weight = tensor(name)
        want = expected_literals(weight, in_ch)
        text = (SHADERS / f"layer{idx}.comp").read_text()
        got = parse_literals(text)
        if got.size != want.size:
            fail(f"layer{idx}: {got.size} literals, expected {want.size}")
        elif not np.array_equal(got, want):
            worst = float(np.max(np.abs(got - want)))
            fail(f"layer{idx}: literals differ from the blob (max {worst:.3e})")
        else:
            ok(f"layer {idx} ({in_ch}->{out_ch}): {got.size} literals match the float16 blob")

    # ---- 2. the shader's arithmetic reproduces the model ------------------------------------
    def model_layer(weight: np.ndarray, bias: np.ndarray, inputs: np.ndarray,
                    activation: bool) -> np.ndarray:
        """numpy forward for one layer, on packed inputs (in_packed, 4, H, W)."""
        in_packed = inputs.shape[0]
        h, w = inputs.shape[2], inputs.shape[3]
        flat_in = inputs.reshape(in_packed * PACK, h, w)
        padded = np.pad(flat_in, ((0, 0), (1, 1), (1, 1)), mode="constant")
        out = np.zeros((weight.shape[0], h, w), dtype=F32)
        for o in range(weight.shape[0]):
            acc = np.full((h, w), bias[o], dtype=F32)
            for i in range(weight.shape[1]):
                for ky in range(3):
                    for kx in range(3):
                        tile = padded[i, ky:ky + h, kx:kx + w]
                        acc = acc + weight[o, i, ky, kx] * tile
            out[o] = np.maximum(acc, 0.0) if activation else acc
        return out

    rng = np.random.default_rng(11)
    size = 5
    # First layer input: two frames packed as (luma_prev, luma_cur, unused, 1.0), the layout
    # resample.comp writes.
    packed = np.zeros((1, 4, size, size), dtype=F32)
    packed[0, 0] = rng.random((size, size))
    packed[0, 1] = rng.random((size, size))
    packed[0, 3] = 1.0

    current = packed
    for idx, (name, in_ch, out_ch, activation) in enumerate(outline):
        weight = tensor(name).astype(np.float16).astype(F32)
        bias = tensor(f"b{name[1:]}").astype(np.float16).astype(F32)
        expected = model_layer(weight, bias, current, activation)
        text = (SHADERS / f"layer{idx}.comp").read_text()
        got = evaluate(text, current)

        if idx == len(outline) - 1:
            # Expected is four channels of phases; the shader writes them interleaved, so compare
            # against a pixel-shuffled version of the same numbers.
            phase = np.zeros((size * 2, size * 2), dtype=F32)
            for p in range(PACK):
                dy, dx = divmod(p, 2)
                phase[dy::2, dx::2] = expected[p]
            expected = phase
            if got.shape != expected.shape:
                fail(f"layer{idx}: shader produced {got.shape}, model {expected.shape}")
                break
            err = float(np.max(np.abs(got - expected)))
            (ok if err <= 1e-5 else fail)(
                f"layer {idx} (output + pixel shuffle): shader matches the model (max {err:.1e})"
            )
            break

        if got.shape != expected.shape:
            fail(f"layer{idx}: shader produced {got.shape}, model {expected.shape}")
            break
        err = float(np.max(np.abs(got - expected)))
        (ok if err <= 1e-5 else fail)(
            f"layer {idx} ({in_ch}->{out_ch}): shader matches the model (max {err:.1e})"
        )
        # Re-pack the model's channels for the next layer, as the shader's imageStore would.
        nxt = np.zeros(((out_ch + PACK - 1) // PACK, 4, size, size), dtype=F32)
        flat = nxt.reshape(-1, size, size)
        flat[:out_ch] = expected
        current = nxt

    # ---- 3. bindings fit ES 3.1 ------------------------------------------------------------
    worst_samplers = worst_images = 0
    for path in sorted(SHADERS.glob("*.comp")):
        text = path.read_text()
        images = len(re.findall(r"writeonly uniform highp image2D", text))
        samplers = len(re.findall(r"uniform highp sampler2D", text))
        worst_images = max(worst_images, images)
        worst_samplers = max(worst_samplers, samplers)
        if images > MAX_IMAGE_UNITS:
            fail(f"{path.name}: {images} image units, ES 3.1 guarantees {MAX_IMAGE_UNITS}")
        if samplers > MAX_TEXTURE_UNITS:
            fail(f"{path.name}: {samplers} texture units, ES 3.1 guarantees {MAX_TEXTURE_UNITS}")
    ok(f"bindings fit ES 3.1 minimums: worst {worst_samplers} texture units, "
       f"{worst_images} image units")

    # ---- 4. provenance is on the shaders, and honest ---------------------------------------
    first = (SHADERS / "layer0.comp").read_text()
    checks = [
        ("NOT GameSir's" in first, "generated shaders state the weights' origin"),
        (manifest.get("trained_on_gameplay") is False, "manifest records that training was synthetic"),
        (manifest.get("psnr_model", 0) > manifest.get("psnr_average", 0),
         "the reported score beats the naive baselines in the manifest itself"),
    ]
    for passed, msg in checks:
        (ok if passed else fail)(msg)

    # ---- 5. the shaders are not stale --------------------------------------------------------
    # A shader baked from an older blob still compiles and still produces a picture; it is simply
    # not the model the manifest describes. The recorded digest is what makes that detectable.
    import hashlib
    digest = hashlib.sha256(
        "".join(p.read_text() for p in sorted(SHADERS.glob("*.comp"))).encode()
    ).hexdigest()
    recorded = manifest.get("shader_source_sha256")
    if recorded is None:
        fail("the manifest does not record the shader digest, so a stale bake is undetectable")
    elif recorded != digest:
        fail(f"the shaders on disk are not the ones the manifest describes "
             f"(manifest {recorded[:12]}, disk {digest[:12]}) — re-run emit_shaders.py")
    else:
        ok(f"shaders match the digest recorded at bake time ({digest[:12]})")

    # ---- 6. the manifest describes the shaders that exist ----------------------------------
    required = {"resample.comp"} | {f"layer{i}.comp" for i in range(len(outline))}
    present = {p.name for p in SHADERS.glob("*.comp")}
    if present != required:
        fail(f"shader set is {sorted(present)}, expected {sorted(required)}")
    else:
        ok(f"shader set is complete: {len(required)} passes")

    print()
    if failures:
        for f in failures[:20]:
            print(f"FAIL {f}")
        print(f"\n{len(failures)} failure(s)")
        return min(len(failures), 100)
    print("ok — the baked shaders compute the trained model")
    return 0


if __name__ == "__main__":
    sys.exit(main())
