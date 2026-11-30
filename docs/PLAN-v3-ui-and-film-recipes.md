# v3: matte UI, film recipes and effects — plan and design notes

## Goals
1. Replace the glass UI with a solid matte dark UI modelled on the reference screens.
2. Add film recipes that reproduce the looks of the reference photos.
3. Add adjustable grain (amount, size, blur), blur/diffusion, halation, bloom, vignette and borders,
   live in the viewfinder and identical in the saved photo.

## UI structure (portrait)
- Top bar: settings · `RECIPE — MP | JPG/RAW` · grid.
- Viewfinder: rounded corners; zoom stops; status, readout, histogram, badges kept inside the frame.
- FILM | PRO segmented switch over one slot: recipe strip or PRO ruler (zoom / shutter / ISO / focus).
- Card row: WB card (pad + AUTO) · shutter · EV card (ruler + RESET, light meter in full manual).
- Icon row: aspect · timer · gallery · flash · flip.
- Recipe editor replaces the deck while open so the live viewfinder stays visible.

## Effects pipeline
| Effect | Preview (GPU) | Photo (CPU) |
|---|---|---|
| Look (LUT + intensity) | fragment shader | `LutTable` per strip |
| Blur / bloom / halation | graded frame → ¼-size FBO → 2-pass 9-tap gaussian → composite | ≤600px-short-side decode → LUT → 3× box blur → bilinear sample per pixel |
| Grain | 256² noise texture (nearest + linear), cell = (1+3·size)·short/1000 px | same noise table, same cell size, nearest/bilinear mix by GRAIN BLUR |
| Vignette | uv-based smoothstep | same formula |
| Border | `Borders.draw` on the overlay | `Borders.draw` on the output bitmap |

Blur sigma is 1.2% of the frame's short side in both paths; formulas and constants live in
`Fx.kt` and are mirrored in the shader in `CameraGLView`.

## Robustness
- Samplers pinned to separate texture units (strict drivers).
- FBO completeness checked; if blur targets can't be created the preview skips those effects.
- Per-recipe effect values stored in SharedPreferences (`fx_<id>`), defaults in `LutLibrary`.

## Verification done
- Kotlin type-check against Android API stubs in Kotlin 1.9 mode (matches the project's compiler).
- XML parse + resource reference check.
- LUTs and effect formulas rendered on sample photos (Python port of the same maths).
- Not run on a device: build with the GitHub Actions workflow and test on real phones.
