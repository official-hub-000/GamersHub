#!/usr/bin/env python3
"""A CPU reference for FSR 1.0 EASU + RCAS, transcribed from ffx_fsr1.h.

This file exists to be *independent of* the Kotlin shaders so the gate can compare against
something. It follows GPUOpen-Effects/FidelityFX-FSR v1.0 `ffx-fsr/ffx_fsr1.h` function by function:
`FsrEasuCon`, `FsrEasuF`, `FsrEasuSetF`, `FsrEasuTapF`, `FsrRcasCon`, `FsrRcasF`, with the
approximations the reference uses (`APrxLoRcpF1`, `APrxLoRsqF1`, `ARcpF1`, `ASatF1`).

The tap layout is the one drawn in the reference:

      b c
    e f g h
    i j k l
      n o

Offsets are relative to `f`, the texel at `floor(pp)`.

Requires numpy.
"""

from __future__ import annotations

import numpy as np

F32 = np.float32

# ------------------------------------------------------------------ approximations

EPS = F32(1.0 / 32768.0)


def rcp(x):
    """ARcpF1: sign-preserving reciprocal with a floor on the magnitude."""
    x = np.asarray(x, dtype=F32)
    return np.sign(x) / np.maximum(np.abs(x), EPS)


def sat(x):
    return np.clip(x, F32(0.0), F32(1.0))


def luma(rgb):
    """The reference's luma: 0.5*B + 0.5*R + G."""
    return rgb[..., 2] * F32(0.5) + (rgb[..., 0] * F32(0.5) + rgb[..., 1])


# ------------------------------------------------------------------ constants

def easu_con(src_w: int, src_h: int, dst_w: int, dst_h: int):
    """The position of `f` for each output pixel, in source-texel space.

    `FsrEasuCon` sets con0 = (viewport/output, 0.5*viewport/output - 0.5) and `FsrEasuF` computes

        pp = ip * con0.xy + con0.zw

    with *ip* the integer output index. With the viewport equal to the source — the only case this
    app has — that is algebraically

        pp = (ip + 0.5) * src/dst - 0.5 = uv * src - 0.5

    which is the form the shader uses, so the two must agree exactly. Working in the expanded form
    here keeps this transcription independent of the shader's algebra.
    """
    scale = np.array([F32(src_w) / F32(dst_w), F32(src_h) / F32(dst_h)], dtype=F32)
    offset = np.array([
        F32(0.5) * F32(src_w) / F32(dst_w) - F32(0.5),
        F32(0.5) * F32(src_h) / F32(dst_h) - F32(0.5),
    ], dtype=F32)
    return scale, offset


# Offsets of the 12 used taps, relative to f. Taken from the reference's drawing.
TAPS = {
    "b": (0, -1), "c": (1, -1),
    "e": (-1, 0), "f": (0, 0), "g": (1, 0), "h": (2, 0),
    "i": (-1, 1), "j": (0, 1), "k": (1, 1), "l": (2, 1),
    "n": (0, 2), "o": (1, 2),
}


def sample(img, ip, flip_y=False):
    """A point sample of texel `ip` (integer texel coordinates), clamped at the edges."""
    x = np.clip(ip[..., 0].astype(np.int64), 0, img.shape[1] - 1)
    y = np.clip(ip[..., 1].astype(np.int64), 0, img.shape[0] - 1)
    return img[y, x]


# ------------------------------------------------------------------ EASU

def easu_set(pp, dir_acc, len_acc, s, t, u, v, lA, lB, lC, lD, lE):
    """FsrEasuSetF. Returns the contribution rather than mutating, so it can be summed."""
    if s:
        w = (F32(1.0) - pp[..., 0]) * (F32(1.0) - pp[..., 1])
    elif t:
        w = pp[..., 0] * (F32(1.0) - pp[..., 1])
    elif u:
        w = (F32(1.0) - pp[..., 0]) * pp[..., 1]
    else:
        w = pp[..., 0] * pp[..., 1]

    dc = lD - lC
    cb = lC - lB
    len_x = rcp(np.maximum(np.abs(dc), np.abs(cb)))
    dir_x = lD - lB
    dir_acc[..., 0] += dir_x * w
    len_x = sat(np.abs(dir_x) * len_x)
    len_x = len_x * len_x
    len_acc += len_x * w

    ec = lE - lC
    ca = lC - lA
    len_y = rcp(np.maximum(np.abs(ec), np.abs(ca)))
    dir_y = lE - lA
    dir_acc[..., 1] += dir_y * w
    len_y = sat(np.abs(dir_y) * len_y)
    len_y = len_y * len_y
    len_acc += len_y * w
    return dir_acc, len_acc


def easu_tap(off, dir_, len2, lob, clp, c):
    """FsrEasuTapF: rotate, stretch, then the lanczos2-shaped negative lobe."""
    v_x = off[0] * dir_[..., 0] + off[1] * dir_[..., 1]
    v_y = off[0] * (-dir_[..., 1]) + off[1] * dir_[..., 0]
    v_x = v_x * len2[..., 0]
    v_y = v_y * len2[..., 1]
    d2 = v_x * v_x + v_y * v_y
    d2 = np.minimum(d2, clp)

    wB = F32(2.0 / 5.0) * d2 + F32(-1.0)
    wA = lob * d2 + F32(-1.0)
    wB = wB * wB
    wA = wA * wA
    wB = F32(25.0 / 16.0) * wB + F32(-(25.0 / 16.0 - 1.0))
    w = wB * wA
    return c * w[..., None], w


def easu(src: np.ndarray, dst_w: int, dst_h: int) -> np.ndarray:
    """FsrEasuF over an entire (h, w, 3) image."""
    src_h, src_w = src.shape[0], src.shape[1]
    scale, offset = easu_con(src_w, src_h, dst_w, dst_h)

    iy, ix = np.mgrid[0:dst_h, 0:dst_w].astype(F32)
    # pp = ip * con0.xy + con0.zw, with ip the integer output index — no UV in sight.
    pp = np.stack([ix, iy], axis=-1) * scale + offset
    fp = np.floor(pp)
    pp = pp - fp

    taps = {}
    for name, (ox, oy) in TAPS.items():
        ip = np.stack([fp[..., 0] + ox, fp[..., 1] + oy], axis=-1)
        taps[name] = sample(src, ip)

    lums = {k: luma(v) for k, v in taps.items()}
    f_, g_, h_, i_, j_, k_, l_, n_, o_ = (
        lums["f"], lums["g"], lums["h"], lums["i"], lums["j"],
        lums["k"], lums["l"], lums["n"], lums["o"],
    )
    b_, c_, e_ = lums["b"], lums["c"], lums["e"]

    dir_acc = np.zeros(pp.shape, dtype=F32)
    len_acc = np.zeros(pp.shape[:-1], dtype=F32)
    dir_acc, len_acc = easu_set(pp, dir_acc, len_acc, True, False, False, False, b_, e_, f_, g_, j_)
    dir_acc, len_acc = easu_set(pp, dir_acc, len_acc, False, True, False, False, c_, f_, g_, h_, k_)
    dir_acc, len_acc = easu_set(pp, dir_acc, len_acc, False, False, True, False, f_, i_, j_, k_, n_)
    dir_acc, len_acc = easu_set(pp, dir_acc, len_acc, False, False, False, True, g_, j_, k_, l_, o_)

    dir2 = dir_acc * dir_acc
    dir_r = dir2[..., 0] + dir2[..., 1]
    zro = dir_r < EPS
    dir_r = np.where(zro, F32(1.0), rcp(np.sqrt(np.maximum(dir_r, EPS))))
    dir_acc = np.where(zro[..., None], F32(1.0), dir_acc) * dir_r[..., None]

    length = len_acc * F32(0.5)
    length = length * length

    stretch = (dir_acc[..., 0] * dir_acc[..., 0] + dir_acc[..., 1] * dir_acc[..., 1]) * rcp(
        np.maximum(np.abs(dir_acc[..., 0]), np.abs(dir_acc[..., 1]))
    )
    len2 = np.stack([
        F32(1.0) + (stretch - F32(1.0)) * length,
        F32(1.0) + F32(-0.5) * length,
    ], axis=-1)
    lob = F32(0.5) + (F32(1.0 / 4.0 - 0.04) - F32(0.5)) * length
    clp = rcp(lob)

    # Exactly the reference's AMin3F3/AMax3F3 pairing: {f, e, g, k}.
    min4 = np.minimum(np.minimum(taps["f"], taps["e"]), np.minimum(taps["g"], taps["k"]))
    max4 = np.maximum(np.maximum(taps["f"], taps["e"]), np.maximum(taps["g"], taps["k"]))

    aC = np.zeros((dst_h, dst_w, 3), dtype=F32)
    aW = np.zeros((dst_h, dst_w), dtype=F32)
    for name, off in TAPS.items():
        o = (F32(off[0]) - pp[..., 0], F32(off[1]) - pp[..., 1])
        contribution, weight = easu_tap(o, dir_acc, len2, lob, clp, taps[name])
        aC = aC + contribution
        aW = aW + weight

    return np.clip(np.minimum(max4, np.maximum(min4, aC * rcp(aW)[..., None])), F32(0.0), F32(1.0))


# ------------------------------------------------------------------ RCAS

RCAS_LIMIT = F32(0.25 - 1.0 / 16.0)


def rcas(src: np.ndarray, sharpness: float) -> np.ndarray:
    """FsrRcasF with denoise on, which is the reference's default build."""
    h, w = src.shape[0], src.shape[1]

    def load(dx, dy):
        x = np.clip(np.arange(w) + dx, 0, w - 1)
        y = np.clip(np.arange(h) + dy, 0, h - 1)
        return src[np.ix_(y, x)]

    b = load(0, -1)
    d = load(-1, 0)
    e = load(0, 0)
    f = load(1, 0)
    hh = load(0, 1)

    bL, dL, eL, fL, hL = luma(b), luma(d), luma(e), luma(f), luma(hh)

    nz = F32(0.25) * bL + F32(0.25) * dL + F32(0.25) * fL + F32(0.25) * hL - eL
    rng = (np.maximum(np.maximum(np.maximum(bL, dL), np.maximum(eL, fL)), hL)
           - np.minimum(np.minimum(np.minimum(bL, dL), np.minimum(eL, fL)), hL))
    nz = sat(np.abs(nz) * rcp(rng))
    nz = F32(-0.5) * nz + F32(1.0)

    mn4 = np.minimum(np.minimum(b, d), np.minimum(f, hh))
    mx4 = np.maximum(np.maximum(b, d), np.maximum(f, hh))
    # mn4 * rcp(4 * mx4) and (1 - mx4) * rcp(4 * mn4 - 4), exactly as the reference computes them.
    hit_min = mn4 * rcp(F32(4.0) * mx4)
    hit_max = (F32(1.0) - mx4) * rcp(F32(4.0) * mn4 - F32(4.0))
    lobe = np.maximum(-hit_min, hit_max)

    # FsrRcasCon: sharpness in stops to a linear scale.
    con = np.exp2(-np.clip(F32(sharpness), F32(0.0), F32(2.0)))
    # Per channel, as the shader does.
    lobe_max = np.maximum(np.maximum(lobe[..., 0], lobe[..., 1]), lobe[..., 2])
    l = np.maximum(-RCAS_LIMIT, np.minimum(lobe_max, F32(0.0))) * con
    l = l * nz

    out = (l[..., None] * b + l[..., None] * d + l[..., None] * hh + l[..., None] * f + e) * rcp(
        F32(4.0) * l + F32(1.0)
    )[..., None]
    return np.clip(out, F32(0.0), F32(1.0))
