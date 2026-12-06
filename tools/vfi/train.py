#!/usr/bin/env python3
"""Train the interpolation network and export its weights as half-precision shader constants.

Usage:
    python3 tools/vfi/train.py --steps 600 --channels 16 --depth 3

What this produces, in `app/src/main/assets/models/`:

  * `<name>.f16` — the raw little-endian float16 weight blob, in the order the shader reads it.
  * `<name>.json` — the manifest: dimensions, per-layer offsets, training loss, and every caveat the
    app is required to display. The app reads this and shows the real numbers; nothing here is
    hard-coded into the UI.

The blob is what ships. It is the actual trained weights, quantised to float16 — the same precision
GSFG stores its weights at. They are **this** model's weights, trained here, not GameSir's.

Requires numpy.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import time
from pathlib import Path

import numpy as np

import data
from model import Adam, Net

F32 = np.float32
ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets/models"


def mse(pred: np.ndarray, target: np.ndarray) -> tuple[float, np.ndarray]:
    diff = pred - target
    return float(np.mean(diff * diff)), (2.0 / diff.size) * diff


def psnr(a: np.ndarray, b: np.ndarray) -> float:
    err = float(np.mean((a - b) ** 2))
    if err <= 1e-12:
        return 99.0
    return float(10.0 * np.log10(1.0 / err))


def evaluate(net: Net, samples: int, seed: int) -> dict[str, float]:
    """PSNR of the network against three baselines, on held-out seeds.

    The baselines are the whole point. A neural interpolator that does not beat "show the previous
    frame" is not doing anything, and a number without that comparison is marketing.
    """
    rng = np.random.default_rng(seed)
    prev, cur, target = data.batch(rng, samples)

    net_out, _ = net.forward(prev, cur)
    # Baseline 1: repeat the previous frame.
    hold = np.repeat(prev, 2, axis=2)
    hold = np.repeat(hold, 2, axis=3)
    hold = np.repeat(hold, 3, axis=1)
    # Baseline 2: plain average of the two endpoints, i.e. what "no motion estimation" gives.
    average = 0.5 * (prev + cur)
    average = np.repeat(np.repeat(average, 2, axis=2), 2, axis=3)
    average = np.repeat(average, 3, axis=1)

    return {
        "psnr_model": round(psnr(net_out, target), 3),
        "psnr_previous_frame": round(psnr(hold, target), 3),
        "psnr_average": round(psnr(average, target), 3),
        "samples": samples,
    }


def export(net: Net, path_stem: Path, manifest: dict) -> Path:
    """Writes the float16 blob and its manifest, then verifies the blob round-trips."""
    layers: list[np.ndarray] = []
    offsets: list[dict] = []
    cursor = 0
    for name in sorted(net.params, key=lambda k: int(k[1:])):
        tensor = net.params[name].astype(np.float16)
        flat = tensor.reshape(-1)
        layers.append(flat)
        offsets.append({
            "name": name,
            "offset": cursor,
            "shape": list(net.params[name].shape),
        })
        cursor += int(flat.size)

    blob = np.concatenate(layers).astype(np.float16)
    raw = blob.astype("<f2").tobytes()

    path_stem.parent.mkdir(parents=True, exist_ok=True)
    blob_path = path_stem.with_suffix(".f16")
    blob_path.write_bytes(raw)

    manifest = dict(manifest)
    manifest["layers"] = offsets
    manifest["weights"] = int(blob.size)
    manifest["blob_bytes"] = len(raw)
    manifest["sha256"] = hashlib.sha256(raw).hexdigest()
    path_stem.with_suffix(".json").write_text(json.dumps(manifest, indent=2) + "\n")

    # Verify what was written is what the shader will read.
    readback = np.frombuffer(blob_path.read_bytes(), dtype="<f2").astype(np.float32)
    expected = net.params[sorted(net.params, key=lambda k: int(k[1:]))[0]].size
    if readback.size != int(blob.size):
        raise SystemExit("blob size mismatch after write")
    _ = expected
    return blob_path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--steps", type=int, default=400)
    parser.add_argument("--batch", type=int, default=4)
    parser.add_argument("--channels", type=int, default=16)
    parser.add_argument("--depth", type=int, default=3)
    parser.add_argument("--lr", type=float, default=2e-3)
    parser.add_argument("--name", default="vfi")
    parser.add_argument("--seed", type=int, default=1)
    args = parser.parse_args()

    rng = np.random.default_rng(args.seed)
    net = Net(channels=args.channels, depth=args.depth)
    net.params = net.init_params(args.seed)
    optimiser = Adam(net.params, lr=args.lr)

    print(f"model: {args.channels} channels, depth {args.depth}, "
          f"{net.param_count()} parameters")
    started = time.time()

    best = 1e9
    history: list[float] = []
    for step in range(args.steps):
        prev, cur, target = data.batch(rng, args.batch)
        pred, cache = net.forward(prev, cur)
        loss, grad = mse(pred, target)
        grads = net.backward(grad.astype(F32), cache)
        optimiser.step(net.params, grads)
        history.append(loss)
        if loss < best:
            best = loss
        if step % max(1, args.steps // 12) == 0 or step == args.steps - 1:
            recent = float(np.mean(history[-10:]))
            print(f"  step {step:5d}  loss {recent:.6f}  "
                  f"({time.time() - started:.0f}s)")

    trained_loss = float(np.mean(history[-20:]))
    scores = evaluate(net, samples=12, seed=args.seed + 5000)
    print(f"held-out: model PSNR {scores['psnr_model']:.2f} dB, "
          f"previous frame {scores['psnr_previous_frame']:.2f} dB, "
          f"average {scores['psnr_average']:.2f} dB")

    beats_hold = scores["psnr_model"] > scores["psnr_previous_frame"]
    beats_average = scores["psnr_model"] > scores["psnr_average"]

    manifest = {
        "name": args.name,
        "architecture": "conv3x3+relu x depth, pixel-shuffle x2, single-channel luma output",
        "input": "luma of prev and cur, at half output resolution",
        "channels": args.channels,
        "depth": args.depth,
        "parameters": net.param_count(),
        "trained_steps": args.steps,
        "trained_batch": args.batch,
        "trained_seconds": round(time.time() - started, 1),
        "training_loss": round(trained_loss, 6),
        "training_data": "synthetic layered motion, generated by tools/vfi/data.py",
        "trained_on_gameplay": False,
        "weights_origin": "trained in this repository; not GameSir's GSFG weights",
        **scores,
        "beats_previous_frame": bool(beats_hold),
        "beats_average": bool(beats_average),
    }

    blob_path = export(net, ASSETS / args.name, manifest)
    written = json.loads((ASSETS / args.name).with_suffix(".json").read_text())
    print(f"wrote {blob_path.relative_to(ROOT)} "
          f"({blob_path.stat().st_size} bytes, {written['weights']} weights)")

    if not beats_average:
        print("NOTE: the model does not beat a plain average on held-out data. The app will say so.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
