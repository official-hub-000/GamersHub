#!/usr/bin/env python3
"""A small convolutional network for video frame interpolation, in numpy.

This is the thing that replaces "motion interpolation (not neural)" with an actual trained network.
It is trained here, from scratch, on synthetically generated motion — it is **not** GameSir's GSFG,
whose weights are proprietary and unavailable. What it does share with GSFG is the *mechanism*:
a learned model, quantised to half precision, with its weights baked into shader source at build
time.

## Architecture

Two luma inputs at half resolution, a stack of 3x3 convolution + ReLU layers, then a sub-pixel
("pixel shuffle") upsampler that emits 4 phases x 3 channels — the four full-resolution pixels of
each 2x2 output block — in a single pass. That last step is what makes the model cheap enough to run
per frame: no second pass, no deconvolution, and the phase selection is a compile-time shuffle.

    prev,cur (2ch, 1/2 res)
      -> conv3x3 2->C  relu
      -> conv3x3 C->C  relu     (xN)
      -> conv3x3 C->C  relu
      -> conv3x3 C->12          (no relu: this is a regression)
      -> 2x2 pixel shuffle      -> 3ch full res

Everything is float32 during training and quantised to float16 at export, which is the precision the
shaders store the weights in.

Requires numpy.
"""

from __future__ import annotations

from dataclasses import dataclass, field

import numpy as np

F32 = np.float32

# Four full-resolution pixels per 2x2 block, one luma value per pixel. Not three: the target is a
# single-channel frame, so three "colour channels" here were three copies of the same number. The
# network predicts luma and the shader supplies chroma from the two real frames.
PHASES = 4
OUT_CHANNELS = PHASES


# ------------------------------------------------------------------ convolution plumbing

def im2col(x: np.ndarray, pad: int = 1) -> np.ndarray:
    """(N, C, H, W) -> (N, C*9, H*W) for a 3x3 'same' convolution."""
    n, c, h, w = x.shape
    if pad:
        # Zero padding, because col2im must be its exact adjoint. Edge padding is not invertible by
        # the scatter-add below: the replicated border would receive gradient that has nowhere to go
        # back to, and every weight gradient would be wrong in a way forward-only testing misses.
        x = np.pad(x, ((0, 0), (0, 0), (pad, pad), (pad, pad)), mode="constant")
    cols = np.empty((n, c, 3, 3, h, w), dtype=x.dtype)
    for ky in range(3):
        for kx in range(3):
            cols[:, :, ky, kx] = x[:, :, ky:ky + h, kx:kx + w]
    return cols.reshape(n, c * 9, h * w)


def col2im(cols: np.ndarray, shape: tuple[int, int, int, int], pad: int = 1) -> np.ndarray:
    """The adjoint of im2col: scatter-add an (N, C*9, H*W) gradient back to (N, C, H, W)."""
    n, c, h, w = shape
    cols = cols.reshape(n, c, 3, 3, h, w)
    out = np.zeros((n, c, h + 2 * pad, w + 2 * pad), dtype=cols.dtype)
    for ky in range(3):
        for kx in range(3):
            out[:, :, ky:ky + h, kx:kx + w] += cols[:, :, ky, kx]
    if pad:
        out = out[:, :, pad:-pad, pad:-pad]
    return out


def conv_forward(x: np.ndarray, weight: np.ndarray, bias: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """3x3 'same' convolution. weight is (out, in, 3, 3)."""
    cols = im2col(x)
    n, _, h, w = x.shape
    flat = weight.reshape(weight.shape[0], -1)          # (out, in*9)
    # (out, in*9) x (N, in*9, H*W) -> (N, out, H*W). The batch axis is on the right operand, so the
    # result is already (N, out, H*W); reshaping the other way round would fold the *in* channels
    # into the output channels and let every input channel overwrite the last one's contribution.
    out = flat @ cols
    out = out.reshape(n, -1, h, w)
    return out + bias[None, :, None, None], cols


def conv_backward(
    grad_out: np.ndarray, cols: np.ndarray, x_shape: tuple[int, int, int, int],
    weight: np.ndarray,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Returns (grad_x, grad_weight, grad_bias)."""
    n, out_c, h, w = grad_out.shape
    in_c = x_shape[1]
    g = grad_out.reshape(n, out_c, h * w)
    # Per-sample products, summed over the batch: (N, out, H*W) x (N, H*W, in*9) -> (N, out, in*9).
    gw = (g @ cols.transpose(0, 2, 1)).sum(axis=0).reshape(out_c, in_c, 3, 3)
    gb = g.sum(axis=(0, 2))
    flat = weight.reshape(out_c, -1)                       # (out, in*9)
    # Explicit elementwise-then-sum over the output channels. `flat.T @ g` looks right and is right
    # only when in*9 == out: matmul broadcasts the *left* operand, so for a layer where those differ
    # it silently pairs one batch's channels with another's and returns plausible garbage. This form
    # cannot make that mistake.
    # dL/dcols[n, o, k] = sum_over_out( flat[out, k] * g[n, out, o] )
    gcols = np.einsum("ok,noi->nki", flat, g)               # (N, in*9, H*W)
    gx = col2im(gcols, x_shape)
    return gx, gw, gb


# ------------------------------------------------------------------ the model

@dataclass
class Net:
    """Weights plus a forward/backward pair. Small enough to train on a laptop CPU."""

    channels: int = 6
    depth: int = 3
    params: dict[str, np.ndarray] = field(default_factory=dict)

    def __post_init__(self) -> None:
        if not self.params:
            self.params = self.init_params()

    def init_params(self, seed: int = 0) -> dict[str, np.ndarray]:
        rng = np.random.default_rng(seed)
        p: dict[str, np.ndarray] = {}
        c = self.channels
        # He initialisation for the ReLU stack.
        p["w0"] = rng.normal(0, np.sqrt(2.0 / (2 * 9)), (c, 2, 3, 3)).astype(F32)
        p["b0"] = np.zeros(c, dtype=F32)
        for i in range(self.depth):
            p[f"w{i + 1}"] = rng.normal(0, np.sqrt(2.0 / (c * 9)), (c, c, 3, 3)).astype(F32)
            p[f"b{i + 1}"] = np.zeros(c, dtype=F32)
        # Output layer: a regression onto pixel values, so initialise near zero and let it learn the
        # residual: the network predicts an adjustment on top of a plain average of its inputs.
        p[f"w{self.depth + 1}"] = (rng.normal(0, 0.01, (OUT_CHANNELS, c, 3, 3))).astype(F32)
        p[f"b{self.depth + 1}"] = np.zeros(OUT_CHANNELS, dtype=F32)
        return p

    # -- forward
    def forward(self, prev: np.ndarray, cur: np.ndarray):
        """prev, cur: (N, 1, H, W) half-resolution luma. Returns (out, cache).

        out is (N, 3, 2H, 2W).
        """
        x = np.concatenate([prev, cur], axis=1).astype(F32)
        cache: list[tuple] = []
        a = x
        for i in range(self.depth + 1):
            z, cols = conv_forward(a, self.params[f"w{i}"], self.params[f"b{i}"])
            cache.append((a.shape, cols, z))
            a = np.maximum(z, 0).astype(F32)
        z, cols = conv_forward(a, self.params[f"w{self.depth + 1}"], self.params[f"b{self.depth + 1}"])
        cache.append((a.shape, cols, z))

        # Sub-pixel shuffle: (N, 4, H, W) -> (N, 1, 2H, 2W).
        n, _, h, w = z.shape
        out = np.empty((n, 1, h * 2, w * 2), dtype=F32)
        for phase in range(PHASES):
            dy, dx = divmod(phase, 2)
            out[:, 0, dy::2, dx::2] = z[:, phase]
        return out, cache

    # -- backward
    def backward(self, grad_out: np.ndarray, cache) -> dict[str, np.ndarray]:
        n, _, h2, w2 = grad_out.shape
        h, w = h2 // 2, w2 // 2
        gz = np.zeros((n, OUT_CHANNELS, h, w), dtype=F32)
        for phase in range(PHASES):
            dy, dx = divmod(phase, 2)
            gz[:, phase] = grad_out[:, 0, dy::2, dx::2]

        grads: dict[str, np.ndarray] = {}
        last = self.depth + 1
        a_shape, cols, z = cache[last]
        ga, grads[f"w{last}"], grads[f"b{last}"] = conv_backward(
            gz, cols, a_shape, self.params[f"w{last}"]
        )
        # NOTE: no ReLU gate here. The output layer is linear, so its input gradient passes straight
        # through; gating it on `z > 0` of the *output* would be gating on the wrong tensor's sign.
        # The ReLU lives between layers and is applied when stepping into layer `last - 1` below.

        for i in range(last - 1, -1, -1):
            a_shape, cols, z = cache[i]
            # The layer's pre-activation `z` decides which units were active.
            ga = ga * (z > 0)
            ga, grads[f"w{i}"], grads[f"b{i}"] = conv_backward(ga, cols, a_shape, self.params[f"w{i}"])
        return grads

    # -- helpers
    def param_count(self) -> int:
        return int(sum(v.size for v in self.params.values()))


class Adam:
    """Adam, with the state kept alongside the parameters."""

    def __init__(self, params: dict[str, np.ndarray], lr: float = 3e-3,
                 beta1: float = 0.9, beta2: float = 0.999, eps: float = 1e-8):
        self.lr = lr
        self.beta1 = beta1
        self.beta2 = beta2
        self.eps = eps
        self.m = {k: np.zeros_like(v) for k, v in params.items()}
        self.v = {k: np.zeros_like(v) for k, v in params.items()}
        self.t = 0

    def step(self, params: dict[str, np.ndarray], grads: dict[str, np.ndarray]) -> None:
        self.t += 1
        b1, b2 = self.beta1, self.beta2
        for k in params:
            g = grads.get(k)
            if g is None:
                continue
            self.m[k] = b1 * self.m[k] + (1 - b1) * g
            self.v[k] = b2 * self.v[k] + (1 - b2) * (g * g)
            m_hat = self.m[k] / (1 - b1 ** self.t)
            v_hat = self.v[k] / (1 - b2 ** self.t)
            params[k] -= (self.lr * m_hat / (np.sqrt(v_hat) + self.eps)).astype(F32)
