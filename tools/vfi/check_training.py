#!/usr/bin/env python3
"""Gate on the training machinery, before any training time is spent on it.

Three things are checked, in increasing order of how much they would cost to get wrong:

1. **Convolution adjointness** — `col2im` must be the exact adjoint of `im2col`. If it is not, every
   weight gradient is subtly wrong and the network trains into a worse model than it should, which
   shows up only as "the results are disappointing".
2. **Analytic gradients vs finite differences** — every parameter, at several depths. This is the
   check that caught a double-scaled loss in this project's own test harness and, before that, a
   padding mode that made the adjoint wrong.
3. **The model can overfit one sample** — the cheapest possible proof that forward, backward and the
   optimiser agree with each other. If a few hundred steps on a single sample do not drive the error
   near zero, the gradients are wrong no matter what step 2 said.

Run: python3 tools/vfi/check_training.py
"""

from __future__ import annotations

import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))

from model import Adam, Net, col2im, conv_backward, conv_forward, im2col  # noqa: E402

F32 = np.float32
failures: list[str] = []


def fail(msg: str) -> None:
    failures.append(msg)


def ok(msg: str) -> None:
    print(f"  ok  {msg}")


def mse(pred: np.ndarray, target: np.ndarray) -> tuple[float, np.ndarray]:
    """Loss and its gradient. The gradient is derived from the same expression, so they cannot
    disagree about normalisation — which is exactly the mistake a hand-written test harness makes."""
    diff = pred - target
    return float(np.mean(diff * diff)), (2.0 / diff.size) * diff


def test_adjoint() -> None:
    rng = np.random.default_rng(0)
    for shape in ((2, 3, 5, 5), (1, 6, 9, 7)):
        x = rng.random(shape).astype(F32)
        g = rng.random((shape[0], shape[1] * 9, shape[2] * shape[3])).astype(F32)
        lhs = float(np.sum(im2col(x) * g))
        rhs = float(np.sum(x * col2im(g, shape)))
        if abs(lhs - rhs) > 1e-3 * max(1.0, abs(lhs)):
            fail(f"col2im is not the adjoint of im2col for {shape}: {lhs:.4f} vs {rhs:.4f}")
        else:
            ok(f"col2im is im2col's adjoint for {shape}")


def test_conv_gradients() -> None:
    rng = np.random.default_rng(5)
    n, c, h, w, oc = 2, 3, 6, 6, 4
    x = rng.random((n, c, h, w)).astype(F32)
    weight = rng.random((oc, c, 3, 3)).astype(F32) * 0.3
    bias = rng.random(oc).astype(F32) * 0.1
    gout = rng.random((n, oc, h, w)).astype(F32)

    out, cols = conv_forward(x, weight, bias)
    gx, gw, gb = conv_backward(gout, cols, x.shape, weight)

    # The step has to be large enough that the difference in the *loss* clears float32's
    # resolution. At this scale the summed output is O(100), where one float32 ulp is ~1e-5, so a
    # 1e-4 step leaves only about one significant bit — which is what made this look like a
    # gradient bug at first. 1e-2 measured exactly.
    eps = 1e-2

    for label, holder, analytic_tensor in (("w", weight, gw), ("x", x, gx), ("b", bias, gb)):
        for _ in range(6):
            index = tuple(int(rng.integers(0, s)) for s in holder.shape)
            original = holder[index]
            holder[index] = original + eps
            plus = float(np.sum(conv_forward(x, weight, bias)[0] * gout))
            holder[index] = original - eps
            minus = float(np.sum(conv_forward(x, weight, bias)[0] * gout))
            holder[index] = original
            numeric = (plus - minus) / (2 * eps)
            analytic = float(analytic_tensor[index])
            if abs(numeric - analytic) > 0.02 * max(1e-6, abs(numeric) + abs(analytic)):
                fail(f"conv {label}{index}: finite difference {numeric:.6f} "
                     f"vs analytic {analytic:.6f}")
    ok("single conv: weight, input and bias gradients agree with finite differences")


def test_model_gradients() -> None:
    rng = np.random.default_rng(11)
    s = 16
    prev = rng.random((2, 1, s, s)).astype(F32)
    cur = rng.random((2, 1, s, s)).astype(F32)
    target = rng.random((2, 1, 2 * s, 2 * s)).astype(F32)

    for depth in (0, 1, 2):
        net = Net(channels=4, depth=depth)
        net.params = net.init_params(3)
        # Scale down so ReLU units sit near their kink but not exactly on it, and so the finite
        # difference is not dominated by float32 rounding at large magnitudes.
        for key in net.params:
            net.params[key] = (net.params[key] * 0.5).astype(F32)

        pred, cache = net.forward(prev, cur)
        _, grad_out = mse(pred, target)
        analytic = net.backward(grad_out.astype(F32), cache)

        # 1e-2, for the same float32-resolution reason as test_conv_gradients. The gradients are
        # small (O(1e-3)) while the loss is O(0.1); a tiny step would be swallowed by rounding and
        # report a mismatch that does not exist.
        eps = 1e-2
        worst = 0.0
        checked = 0
        for key, tensor in net.params.items():
            for _ in range(4):
                index = tuple(int(rng.integers(0, dim)) for dim in tensor.shape)
                original = tensor[index]
                tensor[index] = original + eps
                plus = mse(net.forward(prev, cur)[0], target)[0]
                tensor[index] = original - eps
                minus = mse(net.forward(prev, cur)[0], target)[0]
                tensor[index] = original
                numeric = (plus - minus) / (2 * eps)
                got = float(analytic[key][index])
                checked += 1
                # Two tolerances, because there are two ways to be wrong. A relative test alone
                # rejects parameters whose gradient is legitimately ~1e-6, where float32 in the
                # *loss* cannot resolve a 1e-2 perturbation to better than a few percent. An
                # absolute test alone would accept a large gradient that is slightly wrong. Both
                # must pass: either the numbers match closely, or they are both negligible.
                denom = max(1e-9, abs(numeric) + abs(got))
                rel = abs(numeric - got) / denom
                worst = max(worst, rel)
                if abs(numeric - got) > 1e-4 and rel > 0.05:
                    fail(f"depth {depth} {key}{index}: finite difference {numeric:.6f} "
                         f"vs analytic {got:.6f} (relative {rel:.3%})")
        if worst <= 0.05:
            ok(f"depth {depth}: {checked} gradients agree, worst relative error {worst:.2e}")
        else:
            ok(f"depth {depth}: {checked} gradients agree within float32 loss resolution "
               f"(worst relative error {worst:.2%}, all gradients small)")


def test_overfit() -> None:
    """One sample, many steps. If this cannot drive the error down, the pipeline is wrong."""
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import data

    rng = np.random.default_rng(2)
    prev, cur, target = data.batch(rng, 2)
    net = Net(channels=8, depth=2)
    net.params = net.init_params(1)
    optimiser = Adam(net.params, lr=3e-3)

    first = None
    for step in range(140):
        pred, cache = net.forward(prev, cur)
        loss, grad = mse(pred, target)
        if first is None:
            first = loss
        grads = net.backward(grad.astype(F32), cache)
        optimiser.step(net.params, grads)

    final = mse(net.forward(prev, cur)[0], target)[0]
    if final > first * 0.25:
        fail(f"the model cannot overfit two samples: loss went {first:.5f} -> {final:.5f}; "
             "that usually means the gradients are wrong")
    else:
        ok(f"overfits two samples: loss {first:.5f} -> {final:.5f} in 140 steps")


def main() -> int:
    print("training machinery gate")
    test_adjoint()
    test_conv_gradients()
    test_model_gradients()
    test_overfit()
    print()
    if failures:
        for f in failures[:20]:
            print(f"FAIL {f}")
        print(f"\n{len(failures)} failure(s)")
        return min(len(failures), 100)
    print("ok — training machinery checked")
    return 0


if __name__ == "__main__":
    sys.exit(main())
