#!/usr/bin/env python3
"""
Build-time converter: .cube (any 3D size, incl. 144) -> the app's 512x512 LUT PNG
(64^3 grid, 8x8 tiles of 64x64; tile = blue, column = red, row = green).

The same PNG drives the GPU preview shader and the CPU still pipeline (LutTable), so preview and
capture use one transform. This script also measures how far the 64^3 / 8-bit table is from the
original cube, using the exact fixed-point trilinear maths of LutTable.kt, and fails if the error
is too large.

usage: cube2png.py <in.cube> <out.png> [--check] [--point]
"""
import sys
import numpy as np
from PIL import Image

N = 64


def parse_cube(path):
    size = 0
    dmin = np.zeros(3)
    dmax = np.ones(3)
    vals = []
    with open(path, 'r', encoding='utf-8', errors='replace') as f:
        for raw in f:
            line = raw.strip()
            if not line or line.startswith('#'):
                continue
            head = line.split()[0].upper()
            if head == 'LUT_3D_SIZE':
                size = int(line.split()[1])
            elif head == 'LUT_1D_SIZE':
                raise SystemExit('1D LUTs are not bundled by this tool')
            elif head == 'DOMAIN_MIN':
                dmin = np.array([float(x) for x in line.split()[1:4]])
            elif head == 'DOMAIN_MAX':
                dmax = np.array([float(x) for x in line.split()[1:4]])
            elif head in ('TITLE', 'LUT_3D_INPUT_RANGE', 'LUT_1D_INPUT_RANGE'):
                continue
            else:
                p = line.split()
                if len(p) >= 3:
                    try:
                        vals.append((float(p[0]), float(p[1]), float(p[2])))
                    except ValueError:
                        pass
    if size < 2:
        raise SystemExit('No LUT_3D_SIZE in ' + path)
    data = np.array(vals, dtype=np.float64)
    if len(data) != size ** 3:
        raise SystemExit('%s: expected %d entries, got %d' % (path, size ** 3, len(data)))
    # .cube order: red fastest, then green, then blue -> index [b, g, r]
    return size, data.reshape(size, size, size, 3), dmin, dmax


def sample(cube, dmin, dmax, rgb):
    """Float trilinear lookup of rgb (..., 3) in [0, 1] -> (..., 3)."""
    s = cube.shape[0]
    t = np.clip((rgb - dmin) / (dmax - dmin), 0, 1) * (s - 1)
    i = np.minimum(np.floor(t).astype(np.int64), s - 2)
    f = t - i
    r0, g0, b0 = i[..., 0], i[..., 1], i[..., 2]
    fr, fg, fb = f[..., 0:1], f[..., 1:2], f[..., 2:3]

    def c(db, dg, dr):
        return cube[b0 + db, g0 + dg, r0 + dr]

    x00 = c(0, 0, 0) * (1 - fr) + c(0, 0, 1) * fr
    x10 = c(0, 1, 0) * (1 - fr) + c(0, 1, 1) * fr
    x01 = c(1, 0, 0) * (1 - fr) + c(1, 0, 1) * fr
    x11 = c(1, 1, 0) * (1 - fr) + c(1, 1, 1) * fr
    y0 = x00 * (1 - fg) + x10 * fg
    y1 = x01 * (1 - fg) + x11 * fg
    return y0 * (1 - fb) + y1 * fb


def to_table(cube, dmin, dmax):
    """64^3 x 3 uint8 table, index [b, g, r]."""
    v = np.arange(N) / (N - 1.0)
    b, g, r = np.meshgrid(v, v, v, indexing='ij')
    out = sample(cube, dmin, dmax, np.stack([r, g, b], axis=-1))
    return np.clip(np.floor(np.clip(out, 0, 1) * 255 + 0.5), 0, 255).astype(np.uint8)


def _weights(x):
    t = np.clip(x, 0, 1) * (N - 1)
    i = np.minimum(np.floor(t).astype(np.int64), N - 2)
    f = t - i
    idx, w = [], []
    for db in (0, 1):
        for dg in (0, 1):
            for dr in (0, 1):
                idx.append(((i[:, 2] + db) * N + (i[:, 1] + dg)) * N + (i[:, 0] + dr))
                w.append((f[:, 0] if dr else 1 - f[:, 0]) * (f[:, 1] if dg else 1 - f[:, 1]) *
                         (f[:, 2] if db else 1 - f[:, 2]))
    return np.stack(idx, 1), np.stack(w, 1)


def fit_table(cube, dmin, dmax, iters=60, n=1500000, seed=3):
    """
    64^3 table that best reproduces the original cube *under trilinear interpolation* (least
    squares, SIRT iterations), instead of only matching it at the 64 grid nodes. Matters for
    cubes whose grid doesn't line up with 64 (17, 25, 65, 144...): fewer kinks and less error
    between the nodes. Starts from point sampling, so it is never a worse fit on average.
    """
    rng = np.random.default_rng(seed)
    x = rng.random((n, 3))
    ref = sample(cube, dmin, dmax, x)
    v = np.arange(N) / (N - 1.0)
    b, g, r = np.meshgrid(v, v, v, indexing='ij')
    t = sample(cube, dmin, dmax, np.stack([r, g, b], axis=-1)).reshape(-1, 3)
    idx, w = _weights(x)
    flat = idx.ravel()
    norm = np.maximum(np.bincount(flat, weights=w.ravel(), minlength=N ** 3), 1e-6)
    for _ in range(iters):
        res = ref - np.einsum('nk,nkc->nc', w, t[idx])
        for ch in range(3):
            t[:, ch] += np.bincount(flat, weights=(w * res[:, ch:ch + 1]).ravel(), minlength=N ** 3) / norm
    t = np.clip(t, 0, 1).reshape(N, N, N, 3)
    return np.clip(np.floor(t * 255 + 0.5), 0, 255).astype(np.uint8)


def table_to_png(t, path):
    img = np.zeros((512, 512, 3), dtype=np.uint8)
    for b in range(N):
        tx, ty = (b % 8) * N, (b // 8) * N
        img[ty:ty + N, tx:tx + N] = t[b]          # rows = green, columns = red
    Image.fromarray(img, 'RGB').save(path, optimize=True)


def png_to_table(path):
    img = np.asarray(Image.open(path).convert('RGB'))
    t = np.zeros((N, N, N, 3), dtype=np.uint8)
    for b in range(N):
        tx, ty = (b % 8) * N, (b // 8) * N
        t[b] = img[ty:ty + N, tx:tx + N]
    return t


# --- exact port of LutTable.kt fixed-point lookup ---
LO = np.zeros(256, dtype=np.int64)
FR = np.zeros(256, dtype=np.int64)
for _v in range(256):
    _f = np.float32(_v * (N - 1) / np.float32(255.0))
    _i = min(int(_f), N - 2)
    LO[_v] = _i
    FR[_v] = min(max(int((_f - _i) * 256.0 + 0.5), 0), 256)


def app_lookup(t, rgb8):
    t = t.astype(np.int64)
    r, g, b = rgb8[:, 0], rgb8[:, 1], rgb8[:, 2]
    lr, lg, lb = LO[r], LO[g], LO[b]
    fr, fg, fb = FR[r][:, None], FR[g][:, None], FR[b][:, None]

    def c(db, dg, dr):
        return t[lb + db, lg + dg, lr + dr]

    x00 = (c(0, 0, 0) << 8) + (c(0, 0, 1) - c(0, 0, 0)) * fr
    x10 = (c(0, 1, 0) << 8) + (c(0, 1, 1) - c(0, 1, 0)) * fr
    x01 = (c(1, 0, 0) << 8) + (c(1, 0, 1) - c(1, 0, 0)) * fr
    x11 = (c(1, 1, 0) << 8) + (c(1, 1, 1) - c(1, 1, 0)) * fr
    y0 = x00 + (((x10 - x00) * fg) >> 8)
    y1 = x01 + (((x11 - x01) * fg) >> 8)
    z = y0 + (((y1 - y0) * fb) >> 8)
    return np.clip((z + 128) >> 8, 0, 255)


def check(cube, dmin, dmax, t, n=400000, seed=7):
    """Error of the app's lookup vs the original cube, in 8-bit code values."""
    rng = np.random.default_rng(seed)
    rgb8 = rng.integers(0, 256, size=(n, 3))
    # include the 33-level grey ramp and primaries
    ramp = np.repeat(np.arange(0, 256, 8)[:, None], 3, axis=1)
    rgb8 = np.concatenate([rgb8, ramp, [[255, 0, 0], [0, 255, 0], [0, 0, 255], [255, 255, 255]]])
    ref = np.clip(sample(cube, dmin, dmax, rgb8 / 255.0), 0, 1) * 255
    got = app_lookup(t, rgb8)
    err = np.abs(got - ref)
    return float(err.mean()), float(np.percentile(err, 99.9)), float(err.max())


def main():
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    src, dst = args[0], args[1]
    size, cube, dmin, dmax = parse_cube(src)
    point = to_table(cube, dmin, dmax)
    t = point if '--point' in sys.argv else fit_table(cube, dmin, dmax)
    # keep whichever is closer to the original (fit wins in practice)
    if t is not point and check(cube, dmin, dmax, point, n=100000)[0] < check(cube, dmin, dmax, t, n=100000)[0]:
        t = point
    table_to_png(t, dst)
    t2 = png_to_table(dst)
    assert np.array_equal(t, t2), 'PNG round trip changed the table'
    mean, p999, mx = check(cube, dmin, dmax, t2)
    print('%-48s size %3d  mean %.3f  p99.9 %.2f  max %.2f (8-bit codes)' % (dst.split('/')[-1], size, mean, p999, mx))
    if '--check' in sys.argv and (mean > 1.0 or p999 > 12.0):
        raise SystemExit('LUT error too large for ' + src)


if __name__ == '__main__':
    main()
