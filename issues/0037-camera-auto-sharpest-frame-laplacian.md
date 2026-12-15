# 0037 — No automatic key-frame pick: sharpest frame via Laplacian convolution

Status: open
Area: camera
Commit: —

## Symptom

A motion photo's key frame is whatever the still capture produced (or the user's manual pick). There
is no automatic choice of the sharpest frame in the clip.

## Expected

On devices that can spare the compute, scan the motion clip and pick the frame with the highest
sharpness (variance of Laplacian / Tenengrad on a downscaled luma plane), then use that frame as the
still. Off by default; the existing manual key-frame picker (issue 0034) stays.

## Actual

No sharpness scoring exists anywhere: `domain/` has no convolution, `gallery/.../FrameExtract` only
extracts frames for the contact sheet, and the camera's motion capture
(`platform/Camera2MotionPhotoSession.kt`) takes the still from the ordinary still capture request.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/Camera2MotionPhotoSession.kt` — clip and
  still are produced independently; no frame selection.
- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorFrameSheet.kt` — 12-frame contact sheet
  from `FrameExtract`, decode-only, no scoring.

## Notes

- Cost matters: a 250 ms 30 fps clip is ~7 frames — cheap enough to score every frame at preview
  size (e.g. 320 px wide luma). Score on the preview-size decode only; the chosen timestamp is then
  re-decoded/re-captured at full size. Do not decode 4K frames just to score them.
- Where it runs is an open decision: in the camera at capture time (needs the clip already muxed, so
  asynchronously after the still is saved) or in the gallery at editor/viewer open. Measure both;
  prefer the camera's post-save hook so the gallery never pays for it.
- Device-gated: enable only when the device has a spare HEVC decoder instance / enough cores; the
  setting defaults off.
