"""
Train the frame interpolator. Every number printed here is measured, nothing is asserted.

Run:  /home/user/venv/bin/python train/train.py

Design notes that matter:
  * The target is the correction on top of the blend, so the baseline the network has to beat is
    built into its own output: it can never be worse than 0.5*(a+b) unless it predicts a wrong sign.
  * Loss is Charbonnier (smooth L1), not L2: L2 on a motion boundary chases the outlier at the
    disocclusion, where the midframe contains content from neither input.
  * Held-out scenes come from seeds the training loop never sees, and the split is by *scene*, not
    by frame — otherwise adjacent frames leak and the held-out number is a lie.
"""

from __future__ import annotations

import sys
import time

import numpy as np

import model as M
import synth


def to_input(a, b):
    """(H,W,3) pair -> (6,H,W) float32, channels first."""
    return np.concatenate([a.transpose(2, 0, 1), b.transpose(2, 0, 1)], axis=0).astype(np.float32)


def batch(seed_from, n, rng):
    xs, ys = [], []
    for _ in range(n):
        s = synth.Scene(int(rng.integers(0, 2 ** 31)))
        a, b = s.pair()
        g = s.truth()
        x = to_input(a, b)
        xs.append(x)
        ys.append((g - 0.5 * (a + b)).transpose(2, 0, 1).astype(np.float32))
    return np.stack(xs), np.stack(ys)


def charbonnier(pred, target, eps=1e-3):
    d = pred - target
    return np.sqrt(d * d + eps * eps) - eps


def loss_and_grad(pred, target):
    """Edge-weighted Charbonnier.

    Plain L1 over a frame whose true correction is 3% of the range has a gradient so small that the
    network's cheapest move is to predict zero and keep the blend. Two changes make the correction
    worth predicting:

      * weight each pixel by how much correction it needs, so the motion boundaries -- where the
        whole point of the model is -- dominate the gradient;
      * normalise by the mean absolute correction, so the loss is in units of "how much of the
        error did you fix", not "how many pixels were almost right".
    """
    d = pred - target
    w = 1.0 + 8.0 * np.minimum(np.abs(target) / 0.05, 1.0)
    scale = 1.0 / max(float(np.abs(target).mean()), 1e-4)
    g = (d / np.sqrt(d * d + 1e-6)) * w * scale
    return g.astype(np.float32)


def evaluate(net, seeds):
    """PSNR of the network against the plain blend, on scenes the trainer never saw."""
    net_out, blend_out, hold_out = [], [], []
    for sd in seeds:
        s = synth.Scene(sd)
        a, b = s.pair()
        g = s.truth()
        x = to_input(a, b)[None]
        corr = net.forward(x)[0].transpose(1, 2, 0)
        pred = np.clip(0.5 * (a + b) + corr, 0, 1)
        net_out.append(M.psnr(pred, g))
        blend_out.append(M.psnr(0.5 * (a + b), g))
        hold_out.append(M.psnr(a, g))
    return float(np.mean(net_out)), float(np.mean(blend_out)), float(np.mean(hold_out))


def main():
    rng = np.random.default_rng(1234)
    net = M.Net(seed=0)
    print(f"parameters: {net.n_params():,}")
    print(f"synthetic scenes: {synth.W}x{synth.H}, two layers, constant velocity")
    print()

    # Adam
    lr = 2e-3
    mw = [np.zeros_like(w) for w in net.w]
    vw = [np.zeros_like(w) for w in net.w]
    mb = [np.zeros_like(b) for b in net.b]
    vb = [np.zeros_like(b) for b in net.b]
    b1, b2, eps = 0.9, 0.999, 1e-8
    step = 0

    heldout = list(range(900_000, 900_040))
    batch_n = 4
    steps = int(sys.argv[1]) if len(sys.argv) > 1 else 300
    t0 = time.time()
    best = -1e9
    for it in range(steps):
        x, target = batch(it, batch_n, rng)
        y, cache = net.forward(x, keep=True)
        dout = loss_and_grad(y, target) / y.size
        gw, gb = net.backward(cache, dout)

        step += 1
        for i in range(len(net.w)):
            mw[i] = b1 * mw[i] + (1 - b1) * gw[i]
            vw[i] = b2 * vw[i] + (1 - b2) * gw[i] ** 2
            mhat = mw[i] / (1 - b1 ** step)
            vhat = vw[i] / (1 - b2 ** step)
            net.w[i] -= (lr * mhat / (np.sqrt(vhat) + eps)).astype(np.float32)

            mb[i] = b1 * mb[i] + (1 - b1) * gb[i]
            vb[i] = b2 * vb[i] + (1 - b2) * gb[i] ** 2
            mhat = mb[i] / (1 - b1 ** step)
            vhat = vb[i] / (1 - b2 ** step)
            net.b[i] -= (lr * mhat / (np.sqrt(vhat) + eps)).astype(np.float32)

        if (it + 1) % 10 == 0 or it == 0:
            n, bl, ho = evaluate(net, heldout[:12])
            el = time.time() - t0
            print(f"step {it+1:4d}  held-out net {n:6.2f} dB  blend {bl:6.2f}  "
                  f"gain {n-bl:+.2f}  ({el:.0f}s)")
            best = max(best, n - bl)

    print()
    n, bl, ho = evaluate(net, heldout)
    print(f"FINAL held-out ({len(heldout)} unseen scenes)")
    print(f"  trained net : {n:.2f} dB")
    print(f"  blend 0.5   : {bl:.2f} dB")
    print(f"  hold prev   : {ho:.2f} dB")
    print(f"  gain over blend: {n-bl:+.2f} dB")

    np.savez("train/weights.npz", **{f"w{i}": w for i, w in enumerate(net.w)},
             **{f"b{i}": b for i, b in enumerate(net.b)})
    print("\nsaved train/weights.npz")


if __name__ == "__main__":
    main()
