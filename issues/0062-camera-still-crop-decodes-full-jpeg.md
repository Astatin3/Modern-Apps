# 0062 — A non-default aspect ratio decodes the whole still, crops it, then re-encodes

Status: open
Area: camera
Commit: —

## Symptom

Selecting a 16:9 (or any non-4:3) still aspect makes the shutter noticeably slower and spikes the
heap for a moment.

## Expected

Only the pixels that survive the crop are decoded.

## Actual

`BitmapFactory.decodeByteArray(jpegBytes)` decodes the full sensor frame, `cropBitmapToSelectedAspect`
allocates the crop, and the cropped bitmap is re-encoded. The discarded pixels are ~a third to a
half of a 12 MP frame.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/Camera2StillCapture.kt` — decode, crop,
  save.
- Same shape at `platform/CameraSingleCapture.kt`.

## Notes

Fix direction: `BitmapRegionDecoder.decodeRegion` over the sensor-oriented crop rect.
Evidence is a source read; cost not measured.
