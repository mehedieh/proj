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

## Interface

Nothing OS–inspired glass UI: frosted pill and circle controls, dot-matrix readouts, a single red
accent, haptic ticks on every dial step. Icons turn upright when you hold the phone sideways.

- **Top bar**: flash (OFF / AUTO / ON / TORCH), self-timer (3s / 10s), grid, aspect
  (4:3 · 3:2 · 16:9 · 1:1 · XPAN 65:24), resolution, RAW, settings.
- **Viewfinder**: rounded frame, shots-left counter, live dot-matrix histogram, zoom stops
  (e.g. .6 · 1× · 2× · 5×), level, grid, focus ring, AE/AF lock badge.
- **Control deck**: live readout (ISO · shutter · WB · AF) with an exposure scale, then mode tabs
  ZOOM · EV · SHUTTER · ISO · WB · FOCUS · LOOK and a ruler dial (drag, fling or tap a side to step).
  Tap the selected tab again to return that setting to auto. WB opens a temperature / tint pad.
- **Bottom row**: gallery, film-strip of looks, shutter, front / back switch.

## Shooting

- **Zoom across every lens**: pinch, the zoom dial, the zoom stops or the volume keys. The app picks
  the best lens for the zoom factor and uses the camera's own zoom in between, so it's smooth on
  phones with a logical multi-camera (Pixel, Samsung, Nothing...).
- **Adjust while you shoot**: every control applies live, and stills go into a develop queue: the
  next photo can be taken as soon as the sensor is done, while earlier ones are still processing.
- **Exposure**: auto + EV, shutter priority, ISO priority (the app meters the frame itself), or
  full manual with a light meter on the exposure scale.
- **White balance**: auto, or Kelvin 2300–9000 + tint (nearest preset on phones without manual WB).
- **Focus**: continuous AF, tap to focus/meter, long-press for AE/AF lock, manual focus with
  focus peaking.
- **Assist**: zebra stripes, focus peaking, histogram, level, grids (3×3 / 4×4 / golden).
- **Flash**: real flash with pre-flash metering (auto / on) or torch.
- **Looks**: NONE · NATURAL · GR STREET · MONO NOIR · MONO CLASSIC, plus your own LUTs, with a
  strength control (0–100%). The film strip previews the live scene through every look.
- **Import .cube LUTs**: tap IMPORT in the film strip (or Settings > Import .cube LUT). 3D `.cube`
  files from 2³ to 129³ are supported, including DOMAIN_MIN / DOMAIN_MAX. Long-press an imported
  look to remove it. LUTs made for Rec.709 / sRGB input look right; log-input LUTs expect log
  footage and will look too contrasty on a normal photo.
- Settings remember look, strength, aspect, flash, timer, grid and assists between launches.

## Phone compatibility

Built to adapt to what each phone exposes rather than assume one layout:

- **Lens discovery** handles Pixel (one logical back camera, ultra-wide and tele reached through
  its zoom range), Samsung (logical + physical ids), and Xiaomi / Oppo / Realme builds that leave
  lenses out of the camera list (a few ids beyond it are probed). Depth, IR and 2MP macro helper
  sensors are skipped. A lens that refuses to open is dropped and the main lens is used.
- **Stream fallbacks**: if a phone rejects a combination (RAW + full sensor, large previews on
  budget chips), the app steps down automatically, ending in a safe mode every phone supports.
- **Busy camera** (another app, slow release): retried a few times before reporting an error.
- **GPU**: shaders fall back to medium precision on GPUs without high precision (some Mali /
  PowerVR chips in Samsung Exynos, MediaTek-based Oppo / Realme / Xiaomi phones).
- **Optional hardware**: flash, autofocus, manual exposure, manual WB, manual focus, RAW and the
  front camera are each used only when present; their controls show AUTO ONLY / N/A otherwise.
- Requires Android 10 (API 29) or newer.

## Gallery

- Film roll with fast thumbnails (handles 50MP files)
- Viewer with an exposure strip: shape · focal · ISO · shutter · aperture · EV · MP
- Crop (free / 1:1 / 4:5 / 16:9) cut from the original at full resolution, metadata kept
- Share and delete

## Build the APK with GitHub Actions

1. Push this folder to a GitHub repository.
2. The **Build APK** workflow runs on push (Actions tab).
3. Download **CKMRA-debug-apk** from the run's Artifacts and install `app-debug.apk`.

## Release

Releases are built by `.github/workflows/release.yml` when a tag like `v2.0.0` is pushed
(or a release with a new tag is published on GitHub). It builds a signed release APK and
attaches `CKMRA-<version>.apk` and its SHA-256 checksum to the GitHub Release.

It needs four repository secrets (Settings > Secrets and variables > Actions):
`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
The keystore is never committed. Keep a backup of it and its passwords: every future
update must be signed with the same key.

Photos are saved to `Pictures/CKMRA`.

Built by Md Mehedi Hasan Shanto.
