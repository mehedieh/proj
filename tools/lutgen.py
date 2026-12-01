"""
Builds the film-recipe LUTs shipped in app/src/main/assets as 512x512 PNGs
(8x8 tiles of 64x64; tile = blue, column = red, row = green), the same layout as the
existing looks. Every look is a pure function of an sRGB colour so preview and photo match.
"""
import sys, os
import numpy as np
from PIL import Image

N = 64

def grid():
    v = np.linspace(0, 1, N)
    b, g, r = np.meshgrid(v, v, v, indexing="ij")  # [b][g][r]
    return np.stack([r, g, b], axis=-1)            # (N,N,N,3)

def save(rgb, path):
    rgb = np.clip(rgb, 0, 1)
    img = np.zeros((512, 512, 3), np.uint8)
    for b in range(N):
        tx, ty = (b % 8) * N, (b // 8) * N
        img[ty:ty + N, tx:tx + N] = np.round(rgb[b] * 255).astype(np.uint8)  # rows=g, cols=r
    Image.fromarray(img).save(path)

# ---------- building blocks ----------
def luma(c): return c[..., 0] * 0.2126 + c[..., 1] * 0.7152 + c[..., 2] * 0.0722

def lin(c): return np.power(np.clip(c, 0, 1), 2.2)
def gam(c): return np.power(np.clip(c, 0, 1), 1 / 2.2)

def exposure(c, ev): return gam(lin(c) * (2.0 ** ev))

def s_curve(x, contrast, pivot=0.45):
    """Filmic S-curve; contrast 1 = identity."""
    x = np.clip(x, 0, 1)
    lo = pivot * np.power(x / pivot, contrast)
    hi = 1 - (1 - pivot) * np.power((1 - x) / (1 - pivot), contrast)
    return np.where(x < pivot, lo, hi)

def contrast(c, k, pivot=0.45):
    y = luma(c)[..., None]
    y2 = s_curve(y, k, pivot)
    return np.clip(c + (y2 - y), 0, 1)

def tone(c, black=0.0, white=1.0):
    """Matte blacks / soft whites (output levels)."""
    return black + c * (white - black)

def shoulder(c, start=0.75):
    """Roll highlights off softly instead of clipping."""
    over = np.clip(c - start, 0, None)
    return np.where(c > start, start + (1 - start) * (1 - np.exp(-over / (1 - start) * 1.6)) / (1 - np.exp(-1.6)), c)

def saturation(c, s):
    y = luma(c)[..., None]
    return np.clip(y + (c - y) * s, 0, 1)

def vibrance(c, v):
    mx = c.max(-1, keepdims=True); mn = c.min(-1, keepdims=True)
    sat = mx - mn
    y = luma(c)[..., None]
    return np.clip(y + (c - y) * (1 + v * (1 - sat)), 0, 1)

def split_tone(c, shadow, highlight, amount_s, amount_h, balance=0.0):
    y = luma(c)[..., None]
    ws = np.clip(1 - y * 2 + balance, 0, 1) ** 1.5
    wh = np.clip(y * 2 - 1 + balance, 0, 1) ** 1.5
    c = c + (np.array(shadow) - 0.5) * ws * amount_s * 2
    c = c + (np.array(highlight) - 0.5) * wh * amount_h * 2
    return np.clip(c, 0, 1)

def channel_curves(c, r=1.0, g=1.0, b=1.0):
    """Per-channel gamma (>1 darkens that channel's mids)."""
    return np.clip(np.stack([c[..., 0] ** r, c[..., 1] ** g, c[..., 2] ** b], -1), 0, 1)

def rgb2hsv(c):
    r, g, b = c[..., 0], c[..., 1], c[..., 2]
    mx = c.max(-1); mn = c.min(-1); d = mx - mn
    h = np.zeros_like(mx)
    m = d > 1e-6
    rr = (mx == r) & m; gg = (mx == g) & m & ~rr; bb = m & ~rr & ~gg
    h[rr] = ((g - b)[rr] / d[rr]) % 6
    h[gg] = (b - r)[gg] / d[gg] + 2
    h[bb] = (r - g)[bb] / d[bb] + 4
    h = h / 6.0
    s = np.where(mx > 1e-6, d / np.maximum(mx, 1e-6), 0)
    return np.stack([h, s, mx], -1)

def hsv2rgb(hsv):
    h, s, v = hsv[..., 0] * 6, hsv[..., 1], hsv[..., 2]
    i = np.floor(h).astype(int) % 6
    f = h - np.floor(h)
    p = v * (1 - s); q = v * (1 - s * f); t = v * (1 - s * (1 - f))
    out = np.zeros(hsv.shape)
    for k, (a, b_, c_) in enumerate([(v, t, p), (q, v, p), (p, v, t), (p, q, v), (t, p, v), (v, p, q)]):
        m = i == k
        out[..., 0][m] = a[m]; out[..., 1][m] = b_[m]; out[..., 2][m] = c_[m]
    return out

def hue_shift(c, center, width, shift=0.0, sat=1.0, val=1.0):
    """Selective colour: hues near `center` (0..1) move by `shift`, saturation/value scaled."""
    hsv = rgb2hsv(c)
    d = np.abs(((hsv[..., 0] - center + 0.5) % 1.0) - 0.5)
    w = np.clip(1 - d / width, 0, 1) ** 2 * np.clip(hsv[..., 1] * 3, 0, 1)
    hsv[..., 0] = (hsv[..., 0] + shift * w) % 1.0
    hsv[..., 1] = np.clip(hsv[..., 1] * (1 + (sat - 1) * w), 0, 1)
    hsv[..., 2] = np.clip(hsv[..., 2] * (1 + (val - 1) * w), 0, 1)
    return hsv2rgb(hsv)

def mono(c, mix=(0.30, 0.59, 0.11)):
    y = c[..., 0] * mix[0] + c[..., 1] * mix[1] + c[..., 2] * mix[2]
    return np.stack([y, y, y], -1)

HUE = dict(red=0.0, orange=0.07, yellow=0.15, green=0.30, cyan=0.5, blue=0.62, magenta=0.85)

# ---------- recipes ----------
def portrait160(c):
    # soft contrast, warm creamy skin, olive greens, gentle highlight roll-off
    c = exposure(c, 0.1)
    c = channel_curves(c, 0.97, 0.99, 1.04)
    c = hue_shift(c, HUE["green"], 0.12, shift=-0.025, sat=0.78)
    c = hue_shift(c, HUE["orange"], 0.08, sat=1.05)
    c = contrast(c, 0.92)
    c = split_tone(c, (0.48, 0.5, 0.53), (0.56, 0.52, 0.45), 0.05, 0.06)
    c = saturation(c, 0.9)
    c = shoulder(c, 0.72)
    return tone(c, 0.035, 0.97)

def golden200(c):
    # warm, punchy yellows and reds, crunchy mids (sunlit street look)
    c = channel_curves(c, 0.93, 0.98, 1.10)
    c = hue_shift(c, HUE["yellow"], 0.10, shift=-0.012, sat=1.25)
    c = hue_shift(c, HUE["red"], 0.08, sat=1.15)
    c = hue_shift(c, HUE["blue"], 0.10, shift=-0.02, sat=0.9)
    c = contrast(c, 1.18)
    c = split_tone(c, (0.47, 0.48, 0.55), (0.58, 0.53, 0.42), 0.05, 0.08)
    c = vibrance(c, 0.25)
    c = shoulder(c, 0.8)
    return tone(c, 0.025, 0.985)

def cine800t(c):
    # tungsten stock: cool overall, teal shadows, warm highlights, lifted blacks
    c = channel_curves(c, 1.04, 1.0, 0.94)
    c = split_tone(c, (0.40, 0.52, 0.56), (0.58, 0.51, 0.44), 0.12, 0.10)
    c = hue_shift(c, HUE["orange"], 0.09, sat=1.1)
    c = hue_shift(c, HUE["green"], 0.12, shift=0.04, sat=0.8)
    c = contrast(c, 1.08)
    c = saturation(c, 0.92)
    c = shoulder(c, 0.7)
    return tone(c, 0.06, 0.96)

def teal_amber(c):
    # blockbuster grade: amber skin & light, teal sky & shade
    hsv = rgb2hsv(c)
    c = hue_shift(c, HUE["blue"], 0.16, shift=-0.07, sat=1.1)
    c = hue_shift(c, HUE["green"], 0.12, shift=0.12, sat=0.75)
    c = hue_shift(c, HUE["orange"], 0.10, shift=0.005, sat=1.15)
    c = split_tone(c, (0.40, 0.53, 0.56), (0.58, 0.52, 0.42), 0.10, 0.08)
    c = contrast(c, 1.15)
    c = shoulder(c, 0.78)
    return tone(c, 0.02, 0.98)

def muted(c):
    # quiet, desaturated, matte, cool greens with warm light
    c = saturation(c, 0.72)
    c = hue_shift(c, HUE["green"], 0.14, shift=0.03, sat=0.8)
    c = hue_shift(c, HUE["blue"], 0.12, shift=-0.03, sat=0.85)
    c = split_tone(c, (0.48, 0.51, 0.52), (0.54, 0.52, 0.47), 0.05, 0.05)
    c = contrast(c, 0.95)
    c = shoulder(c, 0.7)
    return tone(c, 0.07, 0.94)

def alpine(c):
    # dense, rich greens and warm whites, deep blacks (printed film)
    c = exposure(c, -0.15)
    c = hue_shift(c, HUE["green"], 0.12, shift=-0.02, sat=1.08, val=0.92)
    c = hue_shift(c, HUE["yellow"], 0.10, shift=-0.01, sat=1.05)
    c = hue_shift(c, HUE["blue"], 0.12, sat=0.85)
    c = channel_curves(c, 0.98, 1.0, 1.06)
    c = contrast(c, 1.22, 0.42)
    c = split_tone(c, (0.48, 0.5, 0.52), (0.56, 0.53, 0.46), 0.04, 0.06)
    c = shoulder(c, 0.76)
    return tone(c, 0.03, 0.97)

def bright400(c):
    # high-key consumer film: airy, slightly cyan shadows, pastel colours
    c = exposure(c, 0.35)
    c = split_tone(c, (0.44, 0.52, 0.55), (0.53, 0.52, 0.47), 0.08, 0.05)
    c = hue_shift(c, HUE["red"], 0.08, sat=1.1)
    c = saturation(c, 0.95)
    c = contrast(c, 0.9, 0.5)
    c = shoulder(c, 0.68)
    return tone(c, 0.05, 0.985)

def digiccd(c):
    # early-2000s CCD compact: cool, punchy blues, hard contrast, clipped whites
    c = channel_curves(c, 1.03, 0.99, 0.94)
    c = hue_shift(c, HUE["blue"], 0.14, shift=0.01, sat=1.25)
    c = hue_shift(c, HUE["cyan"], 0.12, sat=1.2)
    c = hue_shift(c, HUE["green"], 0.12, shift=0.03, sat=1.1)
    c = contrast(c, 1.25, 0.5)
    c = vibrance(c, 0.2)
    return tone(c, 0.0, 1.0)

def mono400(c):
    # classic B&W 400: red-ish filter mix, strong but open contrast
    m = mono(c, (0.42, 0.48, 0.10))
    m = contrast(m, 1.25)
    m = shoulder(m, 0.8)
    return tone(m, 0.03, 0.98)

RECIPES = dict(
    portrait160=portrait160, golden200=golden200, cine800t=cine800t, teal_amber=teal_amber,
    muted=muted, alpine=alpine, bright400=bright400, digiccd=digiccd, mono400=mono400,
)


def sage100(c):
    # cool, quiet greens and soft skin: overcast landscapes
    c = hue_shift(c, HUE["green"], 0.14, shift=0.02, sat=0.75)
    c = hue_shift(c, HUE["yellow"], 0.1, shift=0.02, sat=0.8)
    c = split_tone(c, (0.47, 0.51, 0.51), (0.52, 0.52, 0.48), 0.06, 0.04)
    c = contrast(c, 0.97)
    c = saturation(c, 0.82)
    return tone(shoulder(c, 0.74), 0.04, 0.96)

def rose250(c):
    # warm pink highlights, creamy reds, soft contrast
    c = split_tone(c, (0.5, 0.48, 0.52), (0.58, 0.5, 0.5), 0.05, 0.08)
    c = hue_shift(c, HUE["red"], 0.08, shift=0.01, sat=1.08)
    c = hue_shift(c, HUE["green"], 0.12, shift=-0.02, sat=0.8)
    c = contrast(c, 0.95)
    return tone(shoulder(c, 0.72), 0.03, 0.97)

def night_tungsten(c):
    # cool night stock: blue shadows, amber practicals
    c = channel_curves(c, 1.08, 1.02, 0.9)
    c = split_tone(c, (0.38, 0.5, 0.62), (0.6, 0.52, 0.42), 0.14, 0.12)
    c = hue_shift(c, HUE["orange"], 0.1, sat=1.2)
    c = contrast(c, 1.12)
    return tone(shoulder(c, 0.7), 0.04, 0.97)

def faded_print(c):
    # low contrast, lifted blacks, warm paper whites
    c = saturation(c, 0.85)
    c = contrast(c, 0.82)
    c = split_tone(c, (0.5, 0.5, 0.5), (0.55, 0.53, 0.47), 0.0, 0.07)
    return tone(c, 0.11, 0.93)

def high_noon(c):
    # bright, punchy, deep blue skies
    c = hue_shift(c, HUE["blue"], 0.14, shift=0.01, sat=1.3, val=0.92)
    c = hue_shift(c, HUE["cyan"], 0.1, shift=0.03, sat=1.15)
    c = contrast(c, 1.2)
    c = vibrance(c, 0.3)
    return tone(shoulder(c, 0.82), 0.0, 1.0)

def copper(c):
    # duotone: shadows deep teal, highlights copper, low saturation
    y = luma(c)[..., None]
    c = saturation(c, 0.35)
    c = split_tone(c, (0.38, 0.5, 0.55), (0.64, 0.5, 0.38), 0.14, 0.16)
    c = contrast(c, 1.1)
    return tone(shoulder(c, 0.76), 0.03, 0.97)

def bleach(c):
    # bleach bypass: silver retained, desaturated and harsh
    m = mono(c)
    c = c * 0.55 + m * 0.45
    c = contrast(c, 1.35)
    return tone(shoulder(c, 0.85), 0.02, 0.98)

def silver1600(c):
    # pushed B&W: deep blacks, hard midtones
    m = mono(c, (0.35, 0.55, 0.10))
    m = contrast(m, 1.5, 0.5)
    return tone(m, 0.0, 1.0)

def sepia(c):
    # warm-toned mono print
    m = mono(c)
    m = contrast(m, 1.1)
    out = np.stack([m[..., 0] * 1.07 + 0.03, m[..., 1] * 0.98 + 0.01, m[..., 2] * 0.84], -1)
    return tone(shoulder(np.clip(out, 0, 1), 0.8), 0.03, 0.96)

RECIPES.update(sage100=sage100, rose250=rose250, night_tungsten=night_tungsten, faded_print=faded_print,
               high_noon=high_noon, copper=copper, bleach=bleach, silver1600=silver1600, sepia=sepia)

if __name__ == "__main__":
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    g = grid()
    for name, fn in RECIPES.items():
        res = fn(g.reshape(-1, 3)).reshape(g.shape)
        save(res, os.path.join(out, f"{name}_lut.png"))
        print("wrote", name)
