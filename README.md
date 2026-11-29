# CKMRA

CKMRA — a minimal VWFNDR-style Android camera with a live `.cube` LUT filter, manual controls,
and a built-in gallery. Your **GR STREET** look is baked into the live preview on the GPU,
so what you see is what you capture.

## Features

- **Live filtered preview** (OpenGL ES 2.0) — four looks: NONE, GR STREET, MONO NOIR,
  MONO CLASSIC. Tap the **PRESET** cell to pick from the list.
- **Control cells**: LENS · SPEED · ISO · MODE · PRESET, plus an **EV** slider and an
  **aspect-ratio** badge (3:2 / 16:9 / 1:1)
- **Center crosshair** reticle and a lime **crosshair shutter**
- **MODE P / M**: P = auto with EV compensation; M = manual ISO + shutter
  (on devices whose camera reports manual-sensor support)
- **Built-in gallery** ("FILM ROLL") — grid of your shots, tap to view full screen
- **About** screen (swipe left on the viewfinder, or tap the CKMRA logo) with GitHub + Instagram links
- **Crop**: open a photo in the gallery, tap CROP, drag the box / pick an aspect, SAVE a cropped copy
- Saves to **Pictures/CKMRA**

## Build the APK with GitHub Actions (no PC toolchain needed)

1. Create a new GitHub repository.
2. Upload everything in this folder, keeping the structure.
3. Open the **Actions** tab — the **Build APK** workflow runs on push.
4. When it's green, open the run and download **FndrCam-debug-apk** from *Artifacts*.
5. Unzip, copy `app-debug.apk` to your phone, install it.

Debug build, signed with Android's debug key. No license check — it is your own app.

## What's fully wired vs. device-dependent

- **Filter, EV, aspect crop, shutter, gallery**: fully functional.
- **Manual ISO / SPEED (MODE M)**: works where the camera reports MANUAL_SENSOR.
  If not supported, tapping MODE shows a notice and stays on P.
- **LENS**: label only for now (single logical camera). Multi-lens switching can be added.
- **Orientation**: the preview rotation uses the sensor orientation. If the preview is
  sideways or mirrored on your phone, it's a one-line constant to flip — tell me what you
  see and I'll adjust `rotationDeg` handling in `CameraGLView.kt`.
- Capture is at preview resolution (~1080p); full-sensor capture can be added later.

## Add more filters

1. Make a 512×512 lookup PNG from any `.cube` (same layout as `app/src/main/assets/gr_lut.png`).
2. Put it in `app/src/main/assets/`.
3. Add its filename to `lutAssets` in `CameraGLView.kt` and a name to `filterNames` in `MainActivity.kt`.

Built by Md Mehedi Hasan Shanto.
