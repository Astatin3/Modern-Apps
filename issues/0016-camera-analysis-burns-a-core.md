# 0016 — PHOTO viewfinder keeps a CPU core busy and frame times grow over time

Status: fixed
Area: camera
Commit: 91f1c055c

## Symptom

The user reports the camera "looks like an FPS issue but gets worse over time". After a couple of
minutes in the viewfinder (no recording), taps feel slower and the frame rate degrades.

## Expected

A live viewfinder should leave the SoC headroom: analysis work is throttled and does not grow with
time.

## Actual

In PHOTO mode the Camera2 analysis stream runs continuously and is dominated by the always-on
QR/barcode scanner:

- `QrBarcodeScanner` decodes every 250 ms with `TRY_HARDER`, `ALSO_INVERTED` and 13 formats over a
  ~1.2 MP luma frame.
- `PhotoAnalyzer` also copies a Motion-Photo bitmap every 125 ms when motion frames are enabled.
- Measured on a Pixel 8a (release): `top -H` shows the `Camera2Analysis` thread at 92.5 % CPU and
  `HeapTaskDaemon` at 37 % (allocation churn); the app burns 120–165 % CPU at idle.
- `dumpsys gfxinfo` sampled every ~20 s while tapping controls: janky frames 0.50 % → 4.59 %,
  p90 7 ms → 15 ms, p99 25 ms → 73 ms; the device heats (battery 37 °C, thermal status 1), which
  matches a thermal-throttling feedback loop.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/QrBarcodeScanner.kt` (`QR_SCAN_INTERVAL_MS`,
  `QR_BARCODE_FORMATS`, `TRY_HARDER`, `ALSO_INVERTED`).
- `camera/src/main/java/dev/astatin3/ma/camera/platform/PhotoAnalyzer.kt`
  (`MOTION_FRAME_INTERVAL_MS`, per-frame luma, ZXing decode).
- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraScreenEffects.kt` installs both the
  `PhotoAnalyzer` and the `QrBarcodeScanner` sink in PHOTO mode.

## Fix

`QrBarcodeScanner` now decodes a 2x2-subsampled luma image (`subsampleYPlaneTight`, honouring row and
pixel strides) instead of copying and binarizing the full 1280x960 frame, cutting the copy and the
binarized pixel count 4x while keeping the 250 ms cadence, format list, `TRY_HARDER`/`ALSO_INVERTED`
and callback contract unchanged. The crop rect is mapped onto the sampled grid and quarter-turned
frames are still retried transposed. Subsampling stays inside the scanner: panorama, bokeh and
Motion-Photo consume the same analysis stream at full size, so the stream resolution is not capped.
`SubsampleYPlaneTest` covers strides, odd sizes, tiny frames and invalid planes; the Robolectric
QR tests still pass against the half-resolution decode. The Pixel 8a Camera2 analysis path could not
be re-measured here (the attached OnePlus 5T runs CameraX for PHOTO).
