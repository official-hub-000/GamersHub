#!/usr/bin/env python3
"""Bake the trained network's weights into GLSL compute shaders.

The point of this script is that the shaders carry the network itself: the trained numbers are
emitted as literals in the shader source, so the app runs the trained model without a weights file,
without a runtime quantisation step, and without an inference library. `tools/vfi/check_baked.py`
parses the emitted source back and checks it reproduces the numpy model, so this is not "generated
code that we hope is right".

Layout choices, and why:

* **Four channels per texel.** A 24-channel feature map stored one channel per texture needs 24
  texture units, and ES 3.1 only guarantees 16 — the shader would not link on real hardware. Packing
  the activations into the RGBA of a quarter of the textures takes the worst layer down to six
  texture units, which every device meets. The fourth slot of the input textures carries a constant
  `1.0`, which is what a zero-padded convolution needs at the image border.
* **Bias in the unused slot.** A 3x3 conv's bias is an extra input channel whose taps are all 1.0.
  Rather than adding a bias term to every output accumulator (which would need another source of
  `1.0` per layer and break the uniform "accumulate four taps per texel" loop), the packed input
  images put `1.0` in `.a`, and the weight for that slot at tap 4 is the bias. One fewer thing that
  can differ between the trained model and the shader.
* **The output layer ends in the pixel shuffle.** Four channels at half resolution are exactly the
  four sub-pixel phases of one full-resolution luma frame, so the last layer and the upsample are the
  same pass over the same texel — no intermediate image and no second dispatch.
"""

from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
MODELS = ROOT / "app/src/main/assets/models"
OUT = ROOT / "app/src/main/assets/shaders/vfi"

F32 = np.float32
PACK = 4       # channels per RGBA texel
TAP_CENTRE = 4  # index of the (0,0) tap in the 3x3 unroll order


def tensor(manifest: dict, blob: np.ndarray, name: str) -> np.ndarray:
    layer = next(entry for entry in manifest["layers"] if entry["name"] == name)
    shape = tuple(layer["shape"])
    start = layer["offset"]
    count = int(np.prod(shape))
    return blob[start:start + count].reshape(shape).astype(F32)


def glsl_float(value: float) -> str:
    """Shortest exact-enough decimal that GLSL still reads as a float, never as an int."""
    text = f"{value:.9g}"
    if "." not in text and "e" not in text and "E" not in text and "n" not in text:
        text += ".0"
    return text


def f16_literals(values: np.ndarray, per_line: int = 8) -> str:
    quantised = values.astype(np.float16).astype(F32).reshape(-1)
    lines = []
    for i in range(0, len(quantised), per_line):
        chunk = ", ".join(glsl_float(float(v)) for v in quantised[i:i + per_line])
        # No trailing comma on the last line: ES 3.10 rejects it in an array constructor even though
        # GLSL 3.20 allows it.
        lines.append("    " + chunk + ("," if i + per_line < len(quantised) else ""))
    return "\n".join(lines)


def _literals_exact(values: np.ndarray) -> np.ndarray:
    """The float16 values, as the exact float32 numbers the source text will contain."""
    return values.astype(np.float16).astype(F32).reshape(-1)


def header(manifest: dict) -> str:
    sha = manifest["sha256"]
    return f"""#version 310 es
// GENERATED FILE — do not edit. Produced by tools/vfi/emit_shaders.py.
//
// This shader contains trained parameters, quantised to float16 and baked in as literals. They were
// trained inside this repository on synthetic motion. They are NOT GameSir's GSFG weights: those are
// proprietary, were never available here, and nothing in this app is derived from them.
//
// Model: {manifest["channels"]} channels, depth {manifest["depth"]}, pixel-shuffle x2.
// Held-out PSNR {manifest["psnr_model"]:.2f} dB, against {manifest["psnr_previous_frame"]:.2f} dB for
// repeating the previous frame and {manifest["psnr_average"]:.2f} dB for a plain average.
//
// Weights sha256: {sha}
// Trained on gameplay: no ({manifest["training_data"]}).

precision highp float;
precision highp sampler2D;
"""


def conv_weights(weight: np.ndarray, in_packed: int) -> np.ndarray:
    """Pack (out, in, 3, 3) into the shader's (out, in_packed, 4, 3, 3), zero-filling the tail.

    The packing is only a storage change: weights stay in (out, in) index order inside each texel, so
    the shader's loop order and the numpy model's loop order remain the same ordering of the same
    products. A reordering here would still produce a plausible-looking picture, so
    `check_baked.py` compares the shader's arithmetic against the model rather than trusting this.
    """
    out_channels, in_channels = weight.shape[0], weight.shape[1]
    flat = np.zeros((out_channels, in_packed * PACK, 3, 3), dtype=F32)
    flat[:, :in_channels] = weight
    return flat.reshape(out_channels, in_packed, PACK, 3, 3)


def emit_gathers(in_packed: int) -> list[str]:
    """Nine taps per packed input texture, reading zero outside the frame.

    Zero is what the trained model saw: its convolution pads with `mode="constant"`, not with a
    replicated edge. Padding the border by clamping instead would feed the network values it was
    never trained on, at exactly the pixels where temporal interpolation is most visible.
    """
    lines = [
        "    // `size` is the *input* extent. For the last layer the output is twice this, because its",
        "    // four channels are the sub-pixel phases of the full-resolution frame.",
        "    ivec2 size = textureSize(uIn0, 0);",
        f"    vec4 s[{in_packed}][9];",
        "    bool inside[9];",
    ]
    for tap in range(9):
        ky, kx = divmod(tap, 3)
        lines.append(f"    inside[{tap}] = all(greaterThanEqual(o + ivec2({kx - 1}, {ky - 1}), ivec2(0)))"
                     f" && all(lessThan(o + ivec2({kx - 1}, {ky - 1}), size));")
    for i in range(in_packed):
        for tap in range(9):
            ky, kx = divmod(tap, 3)
            lines.append(
                f"    s[{i}][{tap}] = inside[{tap}]"
                f" ? texelFetch(uIn{i}, o + ivec2({kx - 1}, {ky - 1}), 0)"
                f" : vec4(0.0);"
            )
    return lines


def emit_conv(layer_index: int, weight: np.ndarray, bias: np.ndarray, in_channels: int,
              out_channels: int, activation: bool, head: str, tag: str,
              final_shuffle: bool = False) -> str:
    in_packed = (in_channels + PACK - 1) // PACK
    out_packed = (out_channels + PACK - 1) // PACK
    packed = conv_weights(weight, in_packed)
    values = _literals_exact(packed)

    lines: list[str] = [head]
    lines.append(f"// ---- layer {layer_index} ({tag}): {in_channels} -> {out_channels} channels, "
                 f"{'relu' if activation else 'linear'}")
    lines.append("")
    lines.append("layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;")
    lines.append("")
    for i in range(in_packed):
        lines.append(f"uniform highp sampler2D uIn{i};")
    if final_shuffle:
        lines.append("uniform highp sampler2D uPrev;")
        lines.append("uniform highp sampler2D uCur;")
        lines.append("layout(rgba16f, binding = 0) writeonly uniform highp image2D uOut0;")
    else:
        for i in range(out_packed):
            lines.append(f"layout(rgba16f, binding = {i}) writeonly uniform highp image2D uOut{i};")
    lines.append("")
    lines.append(f"// {values.size} trained weights, float16, one row per (output channel, input texture, slot)")
    lines.append(f"const highp float W[{values.size}] = float[{values.size}](")
    lines.append(f16_literals(packed))
    lines.append(");")
    lines.append("")
    if final_shuffle:
        lines.append("const highp vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);")
        lines.append("")
        lines.append("// Cb, Cr of the average of the two real frames, offset to 0..1 so it fits unaided in")
        lines.append("// an unorm or half-float channel.")
        lines.append("vec2 chromaAt(highp sampler2D prev, highp sampler2D cur, ivec2 base, ivec2 offset) {")
        lines.append("    vec3 a = texelFetch(prev, base + offset, 0).rgb;")
        lines.append("    vec3 b = texelFetch(cur, base + offset, 0).rgb;")
        lines.append("    vec3 m = 0.5 * (a + b);")
        lines.append("    highp float y = dot(m, LUMA);")
        lines.append("    return vec2((m.b - y) * 0.5389 + 0.5, (m.r - y) * 0.6350 + 0.5);")
        lines.append("}")
        lines.append("")

    lines.append("void main() {")
    lines.append("    ivec2 o = ivec2(gl_GlobalInvocationID.xy);")

    lines.extend(emit_gathers(in_packed))
    lines.append("    if (o.x >= size.x || o.y >= size.y) return;")
    lines.append("")

    # Flat index into W, whose declared shape is (out, in_packed, PACK, 3, 3) — so the slot stride
    # is 9 taps, the texture stride is PACK * 9, and the channel stride is in_packed * PACK * 9.
    # Dropping the PACK factor here still indexes in range and still produces a picture; it just
    # reads the wrong weights. check_baked.py is what caught that.
    for out in range(out_channels):
        # The bias is the accumulator's initial value, exactly as in the numpy model. A zero start
        # plus a bias term added at the end would be mathematically identical but would leave one
        # more thing that could differ between here and the trained graph.
        lines.append(f"    highp float acc{out} = {glsl_float(float(np.float16(bias[out])))};")
        for i in range(in_packed):
            # Every input slot contributes to every output channel: the four components of an
            # input texel are four *channels*, not four alternatives. The output channel's own slot
            # only decides which component of the output texel it is written to, below.
            for slot in range(PACK):
                for tap in range(9):
                    idx = ((out * in_packed + i) * PACK + slot) * 9 + tap
                    lines.append(f"    acc{out} += W[{idx}] * s[{i}][{tap}][{slot}];")
        if activation:
            lines.append(f"    acc{out} = max(acc{out}, 0.0);")
    lines.append("")

    if final_shuffle:
        # Each thread owns one half-resolution texel and writes the 2x2 full-resolution block whose
        # four pixels are exactly these four channels.
        lines.append("    ivec2 base = o * 2;")
        lines.append("    // Chroma is averaged from the two real frames in YCbCr. It is the one part of the")
        lines.append("    // synthesised frame the network does not predict, and the panel says so.")
        lines.append("    imageStore(uOut0, base,               vec4(acc0, chromaAt(uPrev, uCur, base, ivec2(0, 0)), 1.0));")
        lines.append("    imageStore(uOut0, base + ivec2(1, 0), vec4(acc1, chromaAt(uPrev, uCur, base, ivec2(1, 0)), 1.0));")
        lines.append("    imageStore(uOut0, base + ivec2(0, 1), vec4(acc2, chromaAt(uPrev, uCur, base, ivec2(0, 1)), 1.0));")
        lines.append("    imageStore(uOut0, base + ivec2(1, 1), vec4(acc3, chromaAt(uPrev, uCur, base, ivec2(1, 1)), 1.0));")
    else:
        for group in range(out_packed):
            slots = [f"acc{group * PACK + k}" if group * PACK + k < out_channels else "0.0"
                     for k in range(PACK)]
            lines.append(f"    imageStore(uOut{group}, o, vec4({', '.join(slots)}));")

    lines.append("}")
    return "\n".join(lines) + "\n"


def emit_resample(head: str) -> str:
    """Both real frames -> the packed half-resolution input the first conv reads.

    The source frames are RGBA, so luma is computed here rather than assumed to be in a channel. A
    network trained on luma that is fed the red channel instead produces output that looks
    plausible and is wrong, and it is wrong by exactly the amount the scene is not neutral grey.
    """
    return head + """// ---- input: luma of both frames, box-downsampled to half resolution, packed as (prev, cur, 0, 1)
//
// Luma is Rec. 709 luminance, the same weights the training data's luma used. The 2x2 box average
// matches the reduction in tools/vfi/data.py: averaging the four luma values is identical to
// averaging the RGBA then taking luma, because luminance is linear.

layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;

uniform highp sampler2D uPrev;
uniform highp sampler2D uCur;

// The global shift, in UV units, that moves both frames to the requested time, and that time.
//
// At the midpoint both are zero and this is the plain box average. Away from it, both frames are
// resampled so the *task* is again the midpoint, which is the only time the network was trained on.
// A zero warp is always safe: it degrades to a midpoint prediction rather than a wrong one.
uniform vec2 uWarp;
uniform float uTime;

layout(rgba16f, binding = 0) writeonly uniform highp image2D uOut0;

const highp vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

highp float lumaAt(highp sampler2D tex, ivec2 p) {
    return dot(texelFetch(tex, clamp(p, ivec2(0), textureSize(tex, 0) - 1), 0).rgb, LUMA);
}

// Bilinear fetch, for the warped path only: the unwarped path stays an exact 2x2 box average.
highp float lumaBilinear(highp sampler2D tex, vec2 p) {
    ivec2 size = textureSize(tex, 0);
    vec2 clamped = clamp(p, vec2(0.0), vec2(size - 1));
    ivec2 base = ivec2(floor(clamped));
    vec2 frac = clamped - vec2(base);
    highp float a = lumaAt(tex, base);
    highp float b = lumaAt(tex, base + ivec2(1, 0));
    highp float c = lumaAt(tex, base + ivec2(0, 1));
    highp float d = lumaAt(tex, base + ivec2(1, 1));
    return mix(mix(a, b, frac.x), mix(c, d, frac.x), frac.y);
}

void main() {
    ivec2 o = ivec2(gl_GlobalInvocationID.xy);
    if (o.x >= imageSize(uOut0).x || o.y >= imageSize(uOut0).y) return;

    ivec2 src = o * 2;
    highp float p;
    highp float c;

    if (dot(uWarp, uWarp) < 1e-12) {
        // The midpoint path, unchanged from what the model was trained and scored on.
        p = 0.25 * (
            lumaAt(uPrev, src) + lumaAt(uPrev, src + ivec2(1, 0))
            + lumaAt(uPrev, src + ivec2(0, 1)) + lumaAt(uPrev, src + ivec2(1, 1)));
        c = 0.25 * (
            lumaAt(uCur, src) + lumaAt(uCur, src + ivec2(1, 0))
            + lumaAt(uCur, src + ivec2(0, 1)) + lumaAt(uCur, src + ivec2(1, 1)));
    } else {
        // Warped path: shift each frame toward the requested time, then average. The full-resolution
        // shift is applied after the half-resolution position is chosen, so the two frames meet.
        vec2 base = vec2(src);
        highp float shiftPrev = (0.5 - uTime) * 2.0;
        highp float shiftCur = (uTime - 0.5) * 2.0;
        p = lumaBilinear(uPrev, base + uWarp * shiftPrev * 2.0);
        c = lumaBilinear(uCur, base + uWarp * shiftCur * 2.0);
    }

    imageStore(uOut0, o, vec4(p, c, 0.0, 1.0));
}
"""


def main() -> int:
    manifest = json.loads((MODELS / "vfi.json").read_text())
    blob = np.frombuffer((MODELS / "vfi.f16").read_bytes(), dtype="<f2").astype(F32)
    channels = manifest["channels"]
    depth = manifest["depth"]
    total = manifest["parameters"]

    head = header(manifest)
    written: list[Path] = []
    OUT.mkdir(parents=True, exist_ok=True)
    for stale in OUT.glob("*.comp"):
        stale.unlink()

    def write(name: str, text: str) -> None:
        path = OUT / name
        path.write_text(text)
        written.append(path)

    write("resample.comp", emit_resample(head))

    write("layer0.comp", emit_conv(0, tensor(manifest, blob, "w0"), tensor(manifest, blob, "b0"),
                                   2, channels, True, head, "input"))

    for i in range(depth):
        write(f"layer{i + 1}.comp",
              emit_conv(i + 1, tensor(manifest, blob, f"w{i + 1}"),
                        tensor(manifest, blob, f"b{i + 1}"),
                        channels, channels, True, head, "residual"))

    last = depth + 1
    write(f"layer{last}.comp",
          emit_conv(last, tensor(manifest, blob, f"w{last}"),
                    tensor(manifest, blob, f"b{last}"),
                    channels, 4, False, head, "output + pixel shuffle", final_shuffle=True))

    size = sum(p.stat().st_size for p in written)
    digest = hashlib.sha256("".join(p.read_text() for p in written).encode()).hexdigest()[:16]
    print(f"baked {total} trained weights into {len(written)} shaders "
          f"({size} bytes of GLSL, source sha256 {digest})")
    for path in written:
        print(f"  {path.relative_to(ROOT)}  {path.stat().st_size} bytes")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
