# CKMRA

CKMRA is a matte, monochromatic Android camera for people who want direct
control without a cluttered interface. Black and charcoal surfaces, white
type, and a single orange/red accent reserved for the active mode and
recording. No glass effects, no decoration for its own sake.

## Action Plates

CKMRA has three switchable control layouts — Action Plates. Switching plates
changes which controls are on screen; it does not change your camera settings.

| Plate | For | On screen |
|---|---|---|
| **Professional** | Everyday shooting with full information | Viewfinder, focal-length strip, SS and EV pill sliders, FVL, WB, SS / EV / ISO readout, white shutter |
| **Minimal** | Viewfinder-first shooting | Large viewfinder, focal-length strip, compact SS / EV / ISO readout, white shutter, FVL |
| **Advanced Manual** | Full manual control | SS, EV, ISO and WB pill sliders, focus control, FVL, histogram, focus peaking and zebra indicators, SS / EV / ISO readout |

Every plate keeps the same essentials in the same place: the mode row
(**NT · NO · FM · MO**, with the active mode in orange), the white shutter,
and the plate switcher (**PRO · MIN · ADV**).

## Modes

- **NT** — stills, natural rendering.
- **NO** — stills, neutral rendering.
- **FM** — stills with a film look applied live in the viewfinder and baked
  into the saved photo.
- **MO** — motion: video recording with waveform, stereo audio meters,
  elapsed time and a red record indicator.

## Profiles

A profile saves a complete setup — plate, mode, look, and SS / EV / ISO / WB —
and recalls it in one tap. Use profiles for recurring situations (street,
portrait, night, film, video) instead of rebuilding settings each time.
Long-press a profile to update it with the current settings.

## Camera controls

- Manual shutter speed (SS), ISO, white balance (Kelvin + tint, plus presets)
  and manual focus, where the device's camera hardware exposes them.
- EV compensation, AE/AF lock, tap-to-focus, flash (auto / on / torch),
  self-timer, grid, and focal-length stops across the phone's lenses.
- **FVL** for quick access to the focal / view controls.
- Focus peaking and zebra, histogram, and a live SS / EV / ISO readout.
- Film looks: built-in LUT recipes (including Bali Sunset, Bali Daylight and
  a set of film simulations) with adjustable intensity, grain, halation,
  bloom, vignette and borders — identical in preview and in the saved photo.
  Custom `.cube` LUTs can be imported.
- A built-in editor and gallery for reviewing and developing shots.

## Formats and video

- **JPEG** stills, with aspect-ratio and resolution choices per lens.
- **RAW (DNG)** where the camera HAL exposes RAW capture, alone or alongside
  JPEG.
- **Ultra HDR (JPEG_R)** on Android 14+ where the selected lens supports it.
- **Video (MO mode)** with waveform, audio meters, elapsed time, and manual
  SS / EV / ISO / WB readout while recording. Available resolutions and frame
  rates depend on the device.

## Honest hardware limitations

CKMRA only shows controls the hardware actually supports, and it does not
simulate features the phone cannot deliver:

- **No ProRAW.** CKMRA captures standard DNG RAW where available; it does not
  label or fake a ProRAW pipeline.
- **No ProRes.** Video uses the codecs the device provides.
- **No fake LOG.** There is no LOG profile pretending to add dynamic range
  the sensor did not capture. Use a flat/natural look and grade from there.
- **No HDMI / clean output.** CKMRA does not offer external-monitor output.
- Manual SS / ISO / WB / focus, RAW, Ultra HDR, lenses, focal lengths, and
  video resolutions all depend on what the individual phone's camera HAL
  exposes. The in-app Settings capability list reports what your device
  supports.

## Install

Download the latest APK from the GitHub releases page:

<https://github.com/mehedieh/proj/releases>

Install the `.apk` on your Android phone (you may need to allow installation
from your browser or file manager). A Play bundle (`.aab`) is also published
with releases for store distribution.

## Build

Requirements: JDK 17 and the Android SDK.

```sh
./gradlew assembleDebug
```

For a release build:

```sh
./gradlew assembleRelease bundleRelease
```

Version name/code can be supplied at build time:

```sh
./gradlew assembleRelease -PversionName=11.0.0 -PversionCode=11
```

## Design

Matte monochromatic identity: near-black background, charcoal panels, thin
neutral borders, white shutter, Inter type. Orange marks only the active
mode/profile; red marks only recording. Controls are circular or pill-shaped
with tonal selected states — no translucency, blur, or glassmorphism.

## UI update — interchangeable Action Plates

The camera screen now renders the selected Action Plate as the actual lower camera control surface:

- **PRO** — matte black professional deck with FVL and white-balance rings, live SS/EV/ISO readouts, gallery/profile controls, exposure-priority selector, shutter, and plate swap.
- **MIN** — bronze physical-camera-inspired deck with central shutter and side readouts.
- **ADV** — compact technical deck with blue/orange accent outlines and live exposure controls.

The plate is selected through the existing plate state and swap controls. Camera actions remain connected to the existing camera control callbacks; this is not a static mockup. The preview frame stays fixed while the lower deck changes.

## v21 merge
Mehedi's flat #171717 / no-grain two-row deck (duplicate FVL keys, both wired)
is the main deck; v19 premium UI (look picker, profiles, utilities, parameter
tabs/strip, tool rail, flat-styled MIN/ADV plates) and v18 spec functions are
merged in. Nothing pushed until approved.
