# FndrCam

A minimal Android camera app with a live LUT filter and a filter-switch button.
The **GR STREET** look (from a `.cube` 3D LUT) is baked into the preview on the GPU,
so what you see is what you capture.

- Live camera preview filtered in real time (OpenGL ES 2.0)
- Shutter button saves the filtered frame to **Pictures/FndrCam**
- Filter button cycles **ORIGINAL → GR STREET**
- VWFNDR-style dark, monospace UI

## Build the APK with GitHub Actions (no PC toolchain needed)

1. Create a new GitHub repository.
2. Upload every file in this folder, keeping the structure (easiest: GitHub web → *Add file → Upload files* → drag the whole contents; or `git push`).
3. Go to the **Actions** tab. The **Build APK** workflow runs automatically on push.
4. When it finishes (green check), open the run and download **FndrCam-debug-apk** from *Artifacts*.
5. Unzip it to get `app-debug.apk`, copy it to your phone, and install it (allow "install from unknown sources" when asked).

This debug APK is signed with Android's debug key, so it installs directly. No license
check, no Play Store requirement — it is your own app.

## Add more filters

1. Make a 512×512 lookup PNG from any `.cube` (same format as `app/src/main/assets/gr_lut.png`).
2. Put it in `app/src/main/assets/`.
3. In `CameraGLView.kt`, add its filename to `lutAssets`.
4. In `MainActivity.kt`, add a matching display name to `filterNames`.

## Notes

- Capture resolution matches the on-screen preview (about 1080p). Full-sensor capture
  can be added later with a separate off-screen render pass.
- Tested target: Android 7.0+ (minSdk 24). Built against SDK 34.

Built by Md Mehedi Hasan Shanto.
