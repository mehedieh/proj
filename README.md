# CKMRA

A minimal, VWFNDR-style Android camera with a real full-resolution photo pipeline,
film-look presets, and a built-in film-roll gallery.

## Image quality

- **NATURAL look by default**: an iPhone-inspired grade (lifted shadow detail, soft highlight
  roll-off, slight warmth, vibrance that leaves skin alone) on top of the phone's own processing.
  It is not Apple's pipeline, which isn't public; it is tuned to the same traits.
- **Real stills, not screenshots**: photos come from the camera's still pipeline at full sensor
  resolution with high-quality noise reduction, sharpening, lens shading, aberration correction,
  and optical stabilisation where the lens has it.
- **Same look in preview and photo**: the GPU preview and the CPU photo pipeline use the same LUT
  maths (verified to within half a level).
- **Resolution per lens**: tap the MP chip, e.g. `12.5MP` (default, binned: cleaner, faster, like
  an iPhone) or `50MP` (full sensor: most detail in good light). Full-sensor modes appear only
  when the phone exposes them to apps.
- **RAW+JPG**: saves an Adobe DNG next to the JPEG on lenses that support RAW.
- **EXIF**: ISO, shutter, aperture, focal length (35mm-equiv), EV, look name, upright orientation.

## Shooting

- Looks: NONE · NATURAL · GR STREET · MONO NOIR · MONO CLASSIC (tap PRESET)
- LENS: every back camera, labelled by 35mm-equivalent focal length
- MODE P (auto + EV) / M (manual ISO + shutter, where supported)
- Tap to focus and meter; long-press to return to auto focus
- Pinch to zoom
- Aspect 4:3 (native) · 3:2 · 16:9 · 1:1
- Grid + horizon level, self-timer (3s / 10s), flash torch
- Shutter sound, haptic, and blink; photos stay upright when you shoot in landscape
- Swipe left (or tap the logo) for About

## Gallery

- Film roll with fast thumbnails (handles 50MP files)
- Viewer with an exposure strip: shape · focal · ISO · shutter · aperture · EV · MP
- Crop (free / 1:1 / 4:5 / 16:9) cut from the original at full resolution, metadata kept
- Share and delete

## Build the APK with GitHub Actions

1. Push this folder to a GitHub repository.
2. The **Build APK** workflow runs on push (Actions tab).
3. Download **FndrCam-debug-apk** from the run's Artifacts and install `app-debug.apk`.

Photos are saved to `Pictures/CKMRA`.

Built by Md Mehedi Hasan Shanto.
