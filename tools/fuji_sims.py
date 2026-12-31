#!/usr/bin/env python3
"""
Fuji film-simulation pack for CKMRA: parametric 25-point .cube generation.
(25^3 is a standard professional LUT size; the app resamples to its 64^3
grid with trilinear interpolation and these grades are smooth, so 25^3
keeps the APK/payload lean with no visible banding.)

Each simulation is an explicit, reproducible grade in sRGB display space (the
app's LUT input), built from the same building blocks as tools/lutgen.py:

  exposure -> per-channel cast -> hue-selective saturation/shifts (skin hues
  protected) -> global saturation/vibrance -> luma S-curve contrast ->
  split tone -> highlight shoulder -> black/white points

Character follows Fujifilm's published simulation descriptions (PROVIA
standard, VELVIA vivid, ASTIA soft, CLASSIC CHROME muted documentary,
CLASSIC NEG hard nostalgic negative, NOSTALGIC NEG warm 1970s amber,
PRO NEG HI/STD portrait, ETERNA cinema, ACROS monochrome), tuned for phone
JPEG input rather than copied from any proprietary LUT.

usage:
  fuji_sims.py [out_dir] [--check] [--samples img ...]
  default out_dir: app/src/main/assets/luts (relative to repo root)
  --check    validate only, write nothing
  --samples  also report clipping / neutral-cast stats on sample photos
"""
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lutgen import (HUE, channel_curves, contrast, exposure, hue_shift, luma,
                    mono, saturation, shoulder, split_tone, tone, vibrance)

SIZE = 25


# --------------------------------------------------------------------------
# Simulation definitions. hue ops: (hue, width, shift, sat, val)
# --------------------------------------------------------------------------
def sim(ev=0.0, cast=(1.0, 1.0, 1.0), hues=(), sat=1.0, vib=0.0,
        con=1.0, pivot=0.45, split=None, shoulder_at=0.78,
        black=0.0, white=1.0, mono_mix=None):
    def fn(c):
        c = np.clip(c, 0, 1)
        if mono_mix is not None:
            c = mono(c, mono_mix)
        if ev:
            c = exposure(c, ev)
        if cast != (1.0, 1.0, 1.0):
            c = channel_curves(c, *cast)
        for hue, width, shift, hsat, val in hues:
            c = hue_shift(c, HUE[hue], width, shift=shift, sat=hsat, val=val)
        if sat != 1.0:
            c = saturation(c, sat)
        if vib:
            c = vibrance(c, vib)
        if con != 1.0:
            c = contrast(c, con, pivot)
        if split is not None:
            c = split_tone(c, *split)
        c = shoulder(c, shoulder_at)
        return tone(c, black, white)
    return fn


# Skin hues live around orange; every colour sim keeps orange saturation
# near 1.0 (or below) so faces do not go sunburnt when greens/blues push.
# Tuned 2026-12-31 against Mehedi's sample set: warm highlights/wood/orange,
# teal-green shadows, muted overall saturation with denim/blue/teal holding,
# creamy warm whites, soft highlight roll-off, deep-but-detailed colour
# blacks (every sim lifts black >= 0.005 and caps white <= 0.995, so no
# channel hard-clips), natural-warm skin, truly deep mono blacks.
SIMS = {
    # Standard (alpine samples): fresh yellow-greens, pastel cyan-blue sky,
    # gentle contrast, clean warm whites.
    "fuji_provia": ("Fuji Provia - standard, faithful colour", sim(
        ev=0.02, cast=(0.99, 1.0, 1.02),
        hues=[("green", 0.13, -0.010, 1.06, 0.99),
              ("blue", 0.12, -0.010, 1.02, 1.01),
              ("cyan", 0.10, -0.004, 1.02, 1.0),
              ("red", 0.08, 0.0, 1.02, 1.0),
              ("orange", 0.08, 0.0, 0.98, 1.0)],
        sat=1.00, vib=0.05, con=1.06, shoulder_at=0.74,
        split=((0.48, 0.50, 0.52), (0.55, 0.52, 0.46), 0.04, 0.05),
        black=0.012, white=0.990)),
    # Vivid landscape: deep skies/greens/reds, but channel-safe (no crush).
    "fuji_velvia": ("Fuji Velvia - vivid landscape saturation", sim(
        ev=-0.03, cast=(0.99, 1.0, 1.03),
        hues=[("green", 0.14, -0.012, 1.22, 0.97),
              ("blue", 0.13, 0.004, 1.20, 0.95),
              ("cyan", 0.10, 0.006, 1.10, 0.98),
              ("red", 0.08, 0.0, 1.08, 0.98),
              ("yellow", 0.10, -0.006, 1.10, 1.0),
              ("orange", 0.08, 0.0, 1.0, 1.0)],
        sat=1.02, vib=0.10, con=1.16, pivot=0.43, shoulder_at=0.80,
        black=0.008, white=0.995)),
    # Soft portrait (indoor samples): creamy warm whites, denim blue kept,
    # olive greens, pastel surroundings, protected skin.
    "fuji_astia": ("Fuji Astia - soft, pastel portrait", sim(
        ev=0.07, cast=(0.975, 1.0, 1.045),
        hues=[("green", 0.13, 0.010, 0.78, 1.01),
              ("blue", 0.12, -0.006, 0.95, 0.99),
              ("red", 0.08, 0.004, 0.92, 1.0),
              ("orange", 0.08, 0.0, 0.97, 1.01)],
        sat=0.94, con=0.94, pivot=0.47, shoulder_at=0.70,
        split=((0.48, 0.50, 0.53), (0.57, 0.52, 0.44), 0.04, 0.07),
        black=0.028, white=0.975)),
    # Muted documentary (park/city/Amalfi): desaturated, teal-olive greens,
    # sea/sky blue retained toward cyan, warm stone highlights.
    "fuji_classic_chrome": ("Fuji Classic Chrome - muted documentary", sim(
        ev=-0.02, cast=(1.0, 1.0, 1.01),
        hues=[("green", 0.14, 0.020, 0.68, 0.96),
              ("blue", 0.12, -0.015, 0.82, 0.97),
              ("cyan", 0.10, -0.006, 0.85, 0.98),
              ("red", 0.08, 0.0, 0.78, 0.98),
              ("orange", 0.08, 0.0, 0.88, 1.0),
              ("yellow", 0.10, 0.015, 0.72, 0.98)],
        sat=0.86, con=1.14, pivot=0.42, shoulder_at=0.74,
        split=((0.44, 0.51, 0.53), (0.55, 0.52, 0.46), 0.08, 0.05),
        black=0.014, white=0.970)),
    # Hard nostalgic negative (fence/alley/ferry): teal shadows and greens,
    # warm sunlit orange, deep detailed blacks, strong midtone contrast.
    "fuji_classic_neg": ("Fuji Classic Neg - hard nostalgic negative", sim(
        ev=-0.01, cast=(0.99, 1.0, 1.015),
        hues=[("green", 0.14, 0.035, 0.98, 0.92),
              ("blue", 0.12, -0.020, 1.02, 0.95),
              ("cyan", 0.10, -0.005, 1.05, 0.96),
              ("red", 0.08, 0.0, 1.06, 0.97),
              ("orange", 0.08, 0.0, 1.04, 1.0),
              ("yellow", 0.10, 0.010, 0.90, 0.98)],
        sat=0.98, vib=0.06, con=1.24, pivot=0.43, shoulder_at=0.82,
        split=((0.42, 0.52, 0.54), (0.57, 0.52, 0.44), 0.09, 0.06),
        black=0.010, white=0.990)),
    # 1970s amber (Vespa/IKEA): warm sepia-leaning whites, muted primaries
    # with blue/yellow still holding, soft contrast, amber highlights.
    "fuji_nostalgic_neg": ("Fuji Nostalgic Neg - warm 1970s amber", sim(
        ev=0.03, cast=(0.955, 1.0, 1.075),
        hues=[("orange", 0.09, -0.004, 1.08, 1.01),
              ("yellow", 0.10, -0.008, 1.02, 1.0),
              ("red", 0.08, 0.0, 1.0, 1.0),
              ("green", 0.13, -0.010, 0.82, 0.98),
              ("blue", 0.12, -0.010, 0.88, 0.98)],
        sat=0.96, vib=0.08, con=1.06, pivot=0.46, shoulder_at=0.70,
        split=((0.53, 0.49, 0.44), (0.61, 0.52, 0.39), 0.05, 0.12),
        black=0.022, white=0.975)),
    # Portrait, firmer (indoor samples): skin priority, denim blue and
    # warm wood retained, creamy whites, real contrast.
    "fuji_pro_neg_hi": ("Fuji Pro Neg Hi - portrait, firmer contrast", sim(
        ev=0.03, cast=(0.98, 1.0, 1.035),
        hues=[("orange", 0.08, 0.0, 0.97, 1.0),
              ("red", 0.08, 0.0, 0.99, 1.0),
              ("green", 0.13, 0.005, 0.84, 0.99),
              ("blue", 0.12, -0.008, 1.00, 0.98)],
        sat=0.96, con=1.10, pivot=0.45, shoulder_at=0.72,
        split=((0.48, 0.50, 0.52), (0.56, 0.52, 0.45), 0.04, 0.06),
        black=0.016, white=0.982)),
    # Portrait, softest: low contrast, delicate skin, pastel surroundings.
    "fuji_pro_neg_std": ("Fuji Pro Neg Std - portrait, softest gradation", sim(
        ev=0.07, cast=(0.985, 1.0, 1.03),
        hues=[("orange", 0.08, 0.0, 0.94, 1.01),
              ("red", 0.08, 0.0, 0.94, 1.0),
              ("green", 0.13, 0.005, 0.78, 1.01),
              ("blue", 0.12, -0.006, 0.94, 1.0)],
        sat=0.92, con=0.94, pivot=0.47, shoulder_at=0.66,
        split=((0.48, 0.50, 0.52), (0.55, 0.52, 0.46), 0.04, 0.05),
        black=0.032, white=0.972)),
    # Cinema (Bali cliff/ferry): muted, deep teal sea/shadows, warm seats
    # and skin, lifted-but-deep blacks, soft highlight roll-off.
    "fuji_eterna": ("Fuji Eterna - low-saturation cinema", sim(
        ev=0.0, cast=(0.995, 1.0, 1.02),
        hues=[("green", 0.13, 0.025, 0.76, 0.96),
              ("blue", 0.12, -0.020, 0.92, 0.94),
              ("cyan", 0.10, -0.006, 0.95, 0.96),
              ("orange", 0.08, 0.0, 0.92, 1.0),
              ("red", 0.08, 0.0, 0.88, 0.99)],
        sat=0.86, con=1.00, pivot=0.45, shoulder_at=0.68,
        split=((0.43, 0.51, 0.54), (0.56, 0.52, 0.45), 0.09, 0.06),
        black=0.040, white=0.960)),
    # Monochrome (instant + Sony street): truly deep blacks, bright skin
    # highlights, red-leaning mix (skies darken, skin lifts), cool shadows
    # warming into the highlights like the samples.
    "fuji_acros": ("Fuji Acros - rich monochrome gradation", sim(
        ev=0.02, mono_mix=(0.40, 0.50, 0.10),
        con=1.26, pivot=0.43, shoulder_at=0.80,
        split=((0.46, 0.50, 0.55), (0.55, 0.51, 0.46), 0.05, 0.05),
        black=0.005, white=0.995)),
}


def grid(size=SIZE):
    v = np.linspace(0, 1, size)
    b, g, r = np.meshgrid(v, v, v, indexing="ij")  # [b][g][r]
    return np.stack([r, g, b], axis=-1)


def write_cube(path, title, fn):
    g = grid()
    out = np.clip(fn(g.reshape(-1, 3)), 0, 1).reshape(g.shape)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write('TITLE "%s"\n' % title)
        f.write("# CKMRA Fuji film simulation, generated by tools/fuji_sims.py\n")
        f.write("# Input: Rec.709 sRGB stills. LUT is pure colour; any default grain\n")
        f.write("# is a recipe FxParams choice in LutLibrary.kt, removable in the editor.\n")
        f.write("LUT_3D_SIZE %d\nDOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1.0 1.0 1.0\n" % SIZE)
        # .cube order: red fastest, then green, then blue
        for b in range(SIZE):
            for gg in range(SIZE):
                for r in range(SIZE):
                    o = out[b, gg, r]
                    f.write("%.6f %.6f %.6f\n" % (o[0], o[1], o[2]))


# --------------------------------------------------------------------------
# Validation
# --------------------------------------------------------------------------
PATCHES = {
    "skin_light": (0.85, 0.65, 0.52), "skin_mid": (0.65, 0.45, 0.33),
    "skin_deep": (0.42, 0.28, 0.19), "sky": (0.35, 0.55, 0.85),
    "foliage": (0.25, 0.50, 0.22), "red": (0.78, 0.16, 0.13),
    "yellow": (0.90, 0.75, 0.20), "grey": (0.5, 0.5, 0.5),
    "white": (0.95, 0.95, 0.95), "black": (0.04, 0.04, 0.04),
}


def hue_deg(rgb):
    import colorsys
    return colorsys.rgb_to_hsv(*rgb)[0] * 360.0


def check(name, fn):
    problems = []
    g = grid()
    out = fn(g.reshape(-1, 3))
    if not np.all(np.isfinite(out)):
        problems.append("non-finite output")
    if out.min() < -1e-6 or out.max() > 1 + 1e-6:
        problems.append("output outside 0..1 (%.4f..%.4f)" % (out.min(), out.max()))
    # neutral ramp: monotonic, and cast measured (intended casts are small)
    ramp = np.linspace(0, 1, 33)
    grey = fn(np.stack([ramp] * 3, -1))
    if np.any(np.diff(luma(grey)) < -1e-6):
        problems.append("neutral luma not monotonic")
    spread = (grey.max(-1) - grey.min(-1))[3:-3].max()  # ignore near black/white
    # patches: no hard clipping on mid patches, skin hue stays put
    patch_out = {}
    for pname, rgb in PATCHES.items():
        o = fn(np.array([rgb], float))[0]
        patch_out[pname] = o
        if pname not in ("white", "black") and (o.min() <= 0.001 or o.max() >= 0.999):
            problems.append("%s clips to %s" % (pname, np.round(o, 3)))
    skin_shift = max(
        abs((hue_deg(patch_out[p]) - hue_deg(PATCHES[p]) + 180) % 360 - 180)
        for p in ("skin_light", "skin_mid", "skin_deep"))
    if "acros" not in name and skin_shift > 12:
        problems.append("skin hue shifts %.1f deg" % skin_shift)
    cube = out.reshape(SIZE, SIZE, SIZE, 3)
    max_step = max(np.abs(np.diff(cube, axis=a)).max() for a in range(3))
    if max_step > 0.22:
        problems.append("LUT step %.3f too steep (kink/banding risk)" % max_step)
    print("%-24s neutral_spread=%.3f skin_hue_shift=%5.1fdeg max_step=%.3f  %s" % (
        name, spread, skin_shift, max_step,
        "OK" if not problems else "FAIL: " + "; ".join(problems)))
    return problems


def check_samples(paths):
    from PIL import Image
    for path in paths:
        img = Image.open(path).convert("RGB")
        img.thumbnail((512, 512))
        px = np.asarray(img, float).reshape(-1, 3) / 255.0
        print("sample %s (%d px)" % (path, len(px)))
        for name, (_, fn) in SIMS.items():
            out = np.clip(fn(px), 0, 1)
            clip_lo = (out <= 0.004).any(-1).mean() * 100
            clip_hi = (out >= 0.996).any(-1).mean() * 100
            print("  %-24s clip_black=%5.2f%% clip_white=%5.2f%% mean_luma=%.3f"
                  % (name, clip_lo, clip_hi, luma(out).mean()))


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    samples = []
    if "--samples" in argv:
        i = argv.index("--samples")
        samples = argv[i + 1:]
        args = [a for a in argv[:i] if not a.startswith("--")]
    repo = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out_dir = args[0] if args else os.path.join(repo, "app/src/main/assets/luts")

    failed = []
    for name, (_, fn) in SIMS.items():
        failed += ["%s: %s" % (name, p) for p in check(name, fn)]
    if samples:
        check_samples(samples)
    if failed:
        print("VALIDATION FAILED:\n  " + "\n  ".join(failed))
        return 1
    if "--check" in argv:
        print("check only, nothing written")
        return 0
    os.makedirs(out_dir, exist_ok=True)
    for name, (title, fn) in SIMS.items():
        path = os.path.join(out_dir, name + ".cube")
        write_cube(path, title, fn)
        print("wrote", path)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
