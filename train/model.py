"""
A small frame-interpolation network, trained in pure numpy.

## What it is

Five layers, 3x3 kernels, 24 channels, residual on top of the plain 0.5 blend of the two inputs:

    out = 0.5*(a + b) + net(a, b)

Predicting a *correction* rather than the image is the reason a 15k-parameter model can beat the
blend at all: the blend is already close, and the network only has to explain the difference —
which is concentrated at motion boundaries.

## Why numpy and not torch

This machine has 2 cores, 3 GB of RAM and no GPU, and torch is not installable here. A float32
implementation with im2col convolution and manual backprop is slow but runs, and every number it
produces is the real result of the loop below — nothing is estimated or copied.

## Honest scope

Trained on `synth.py` only: two layers, constant velocity, no lighting change, no motion blur, no
compression. It is not trained on gameplay. On real footage it will be worse than these numbers,
and the README says so.
"""

from __future__ import annotations

import numpy as np

CH = 24          # channels per hidden layer
K = 3            # kernel size
LAYERS = 5       # hidden conv layers (4 feature + 1 output)


def _he(rng, fan_in, fan_out, k=K):
    std = np.sqrt(2.0 / (fan_in * k * k))
    return rng.normal(0, std, (fan_out, fan_in, k, k)).astype(np.float32)


class Net:
    def __init__(self, seed=0):
        rng = np.random.default_rng(seed)
        # Input is a (6ch) -> hidden (CH) -> ... -> output (3ch)
        self.w = []
        self.b = []
        cin = 6
        for i in range(LAYERS):
            cout = 3 if i == LAYERS - 1 else CH
            self.w.append(_he(rng, cin, cout))
            self.b.append(np.zeros(cout, dtype=np.float32))
            cin = cout

    def n_params(self) -> int:
        return sum(w.size for w in self.w) + sum(b.size for b in self.b)

    # ---------------------------------------------------------------- forward
    def forward(self, x, keep=False):
        """x: (N, 6, H, W) -> (N, 3, H, W). Returns cache for backward when keep."""
        acts = [x]
        pre = []
        h = x
        for i, (w, b) in enumerate(zip(self.w, self.b)):
            z = conv3x3(h, w) + b[None, :, None, None]
            pre.append(z)
            h = relu(z) if i < LAYERS - 1 else z
            acts.append(h)
        if keep:
            return h, (acts, pre)
        return h

    # --------------------------------------------------------------- backward
    def backward(self, cache, dout):
        acts, pre = cache
        gw = [None] * LAYERS
        gb = [None] * LAYERS
        g = dout
        for i in range(LAYERS - 1, -1, -1):
            if i < LAYERS - 1:
                g = g * (pre[i] > 0)
            gw[i], gb[i], g = conv3x3_backward(acts[i], self.w[i], g)
        return gw, gb


# ------------------------------------------------------------------ kernels
def _pad(x, p=1):
    return np.pad(x, ((0, 0), (0, 0), (p, p), (p, p)))


def conv3x3(x, w):
    """Valid 3x3 conv. x (N,Cin,H,W), w (Cout,Cin,3,3) -> (N,Cout,H,W)."""
    n, cin, h, wd = x.shape
    cout = w.shape[0]
    xp = _pad(x)
    # im2col: (N, cin*9, H*W)
    cols = np.empty((n, cin, K, K, h, wd), dtype=np.float32)
    for ky in range(K):
        for kx in range(K):
            cols[:, :, ky, kx] = xp[:, :, ky:ky + h, kx:kx + wd]
    cols = cols.reshape(n, cin * K * K, h * wd)
    wm = w.reshape(cout, cin * K * K)
    out = np.einsum("ok,nkp->nop", wm, cols, optimize=True)
    return out.reshape(n, cout, h, wd)


def conv3x3_backward(x, w, dout):
    """Returns (gw, gb, dx)."""
    n, cin, h, wd = x.shape
    cout = w.shape[0]
    xp = _pad(x)
    cols = np.empty((n, cin, K, K, h, wd), dtype=np.float32)
    for ky in range(K):
        for kx in range(K):
            cols[:, :, ky, kx] = xp[:, :, ky:ky + h, kx:kx + wd]
    cols = cols.reshape(n, cin * K * K, h * wd)
    do = dout.reshape(n, cout, h * wd)
    wm = w.reshape(cout, cin * K * K)
    gw = np.einsum("nop,nkp->ok", do, cols, optimize=True).reshape(w.shape)
    gb = do.sum(axis=(0, 2))
    dcols = np.einsum("ok,nop->nkp", wm, do, optimize=True)
    dcols = dcols.reshape(n, cin, K, K, h, wd)
    dxp = np.zeros_like(xp)
    for ky in range(K):
        for kx in range(K):
            dxp[:, :, ky:ky + h, kx:kx + wd] += dcols[:, :, ky, kx]
    dx = dxp[:, :, 1:-1, 1:-1]
    return gw.astype(np.float32), gb.astype(np.float32), dx


def relu(x):
    return np.maximum(x, 0, out=x)


def psnr(pred, truth):
    mse = float(((pred - truth) ** 2).mean())
    return 10.0 * np.log10(1.0 / max(mse, 1e-12))
