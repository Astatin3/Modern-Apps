# 0075 — Portrait mode converted every analysis frame before its 66 ms cadence check

Status: fixed
Area: camera
Commit: f5bccb323

## Symptom

Portrait mode allocated ~10 MB of ARGB garbage per analysis frame (30 fps) and put the allocation
pressure on the same single-thread executor that also carries luma, QR and motion analysis.

## Expected

Only frames the segmenter will actually use are converted.

## Actual

The Camera2 sink called `frame.toBitmapFromPlanes()` unconditionally and `BokehAnalyzer.onFrame`
then checked `MIN_SEGMENT_INTERVAL_MS = 66` and recycled two frames in three unread.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraScreenEffects.kt` — the portrait sink.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/BokehAnalyzer.kt` — the throttle and the
  `recycle()` on the throttled path.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/AnalysisImageSource.kt` /
  `domain/Yuv420ToArgb.kt` — the conversion (full-size `IntArray` + bitmap).

## Fix

`BokehAnalyzer.wantsFrame()` reports `!closed && segmenter != null && cadence elapsed`; the sink
returns before converting when it is false. `onFrame` keeps its own check, so the two paths cannot
disagree. Devices without a segmenter now convert nothing at all.
