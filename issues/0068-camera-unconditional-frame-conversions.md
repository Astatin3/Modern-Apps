# 0068 — Panorama and the Wear preview still convert every analysis frame to full-resolution ARGB

Status: open
Area: camera
Commit: —

## Symptom

A panorama sweep and a connected watch preview both make the phone hot and can stutter the
viewfinder, although most of the converted frames are never read.

## Expected

A frame is converted only when its consumer will use it: panorama needs a frame when a guide dot is
in its alignment window (`PanoramaEngine.captureFrame` latches the newest), and the watch preview
needs one at its negotiated frame rate and at the watch's size.

## Actual

The panorama sink calls `frame.toBitmapFromPlanes()` for every analysis frame (30 fps) and
`PanoramaEngine.offerFrame` recycles the previous bitmap, so a full 1280x960 ARGB conversion +
bitmap (~10 MB per frame) is allocated and discarded; only ~12 frames per sweep are ever stitched.
The Wear preview tap converts the full frame and `BitmapPreviewEncoder.encode` then scales it to
`PREVIEW_MAX_WIDTH`. (The bokeh sink got the inverse fix in f5bccb323: `BokehAnalyzer.wantsFrame()`
runs before the conversion.)

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraScreenEffects.kt` — the panorama sink.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/PanoramaEngine.kt` — `offerFrame` recycling
  the previous bitmap, `captureFrame` latching it.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/WearCameraSync.kt` — the preview tap and
  the encoder's downscale.

## Notes

Fix direction: `PanoramaEngine.wantsFrame(nowMs)` (a dot in `ALIGNING`/`CAPTURING`, or the slot is
stale) checked in the sink, and a subsampled conversion (`Yuv420ToArgb` step) targeting the watch's
width plus a rate gate. Panorama stitching quality depends on the frame the sweep latches, so the
gate must keep frames flowing while a dot is aligning. Evidence is a source read.
