# 0037 — No automatic key-frame pick: sharpest frame via Laplacian convolution

Status: fixed
Area: camera
Commit: 2827be969e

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

## Fix

The scoring lives in the gallery, not the camera: the motion tag box has no
field for a chosen timestamp, so the camera would have to grow a format to
store its pick, while the gallery already decodes these frames for the
key-frame sheet. The camera's post-save hook stays an option if the format
ever gains that field.

- `domain/SharpnessScore.kt` computes the variance of the 4-neighbour
  Laplacian over a frame's luma (Rec. 601), skipping the 1-pixel border; a
  flat frame scores 0, a sharp edge scores above the same edge blurred.
- `FrameExtract.sharpestFrameMs` samples 8 evenly spaced times, decoding each
  at 320 px with `getScaledFrameAtTime`, scores them with `SharpnessScore`
  and returns the best time (ties keep the earliest). Scoring never decodes a
  full-size frame; the chosen time is decoded at full size only when the
  editor draws it.
- The key-frame sheet gained "Pick sharpest" (runs the scan on tap, shows
  "Scanning…" while it runs, reports when nothing could be scored) and an
  "Auto: off/on" switch persisted in `GalleryPrefs.autoSharpestKeyFrame`
  (default off). With Auto on, opening the editor on a motion clip with no
  chosen key frame scans once and preselects the sharpest frame; a manual pick
  always wins and the filmstrip picker is unchanged.

Verified on the OnePlus 5T with the tagged motion clip `VID_20261215_155210_593.mp4`:
"Pick sharpest" selected a frame other than the first and the editor repainted
with it; with Auto turned on and the editor reopened, the preview's key frame
differed from the Auto-off entry (mean pixel difference 41.8 on the preview
region), so the scan runs on open only when the switch is on.

Tests: `SharpnessScoreTest` (4 cases: flat frame, sharp vs blurred edge, more
detail outranks one edge, undersized frames); `:gallery:lint`,
`:gallery:lintVitalRelease`, `:gallery:testDevUnitTest`, `:gallery:ktlintCheck`.
