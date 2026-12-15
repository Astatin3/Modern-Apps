# 0036 — No video editor: rotation, cropping and cutting are missing

Status: fixed
Area: gallery
Commit: 4b75dd436f

## Symptom

The gallery editor handles stills only. A video can be viewed and deleted but not rotated, cropped or
trimmed.

## Expected

A basic video editor reachable from the viewer overflow for `Kind.VIDEO` items:

- **Rotate** — 90° steps (or arbitrary, if cheap), applied to the output stream.
- **Crop** — free or fixed-aspect rectangle, applied per frame.
- **Cut** — trim start/end on a frame-accurate timeline.
- Save writes a new file (never in-place), with the same naming/destination conventions the still
  editor uses (`DCIM/Gallery edits/`, see `EditExporter`).

## Actual

`ui/EditorScreen.kt` is still-only: its source is a decoded bitmap, its tools are crop/rotate/adjust,
and Save goes through `EditExporter.save` (JPEG). There is no video pipeline: `library/media` holds
Ogg/Opus audio utilities (`OpusTranscoder`, `OpusRemuxer`) and a `VideoPosterTag`, but no
`MediaExtractor`/`MediaMuxer` video transcode path.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorScreen.kt`, `EditorControls.kt`,
  `EditorCropOverlay.kt` — bitmap-only editor.
- `library/media/src/main/java/com/vayunmathur/library/media/` — no video muxer/transcoder.
- The camera's own encoder (`camera/.../platform/CameraVideoRecording.kt`) shows the
  `MediaCodec` + `MediaMuxer` pattern the editor can reuse.

## Notes

- Rotation and cut can be done without re-encoding for many clips (rotate metadata, sample-level
  trim on keyframes); crop always needs a decode/encode pass. Prefer the cheap paths where the
  container allows, and say so in the UI (a re-encode badge).
- Needs a decision on whether the editor writes H.264 (compatibility) or keeps the source codec
  (HEVC/AV1) when re-encoding.

## Fix

Videos get a lossless rotate/trim editor, per the scope decision on this issue: rotate and trim only
(no crop), and a re-encode would keep the source codec.

- `platform/VideoRemuxer.kt` remuxes with `MediaExtractor` + `MediaMuxer`: rotation is written as the
  muxer's orientation hint on top of the source's own rotation, so no frame is re-encoded; a trim
  copies the samples between the cut points, starting at the first sync frame at or after the
  requested start (a stream cannot start mid-GOP) and shifting every sample's presentation time so
  the output starts at zero. All tracks share one origin — the video's first kept sample — so audio
  stays in sync. Any failure leaves no file.
- `data/VideoEditExporter.kt` publishes the remux to `DCIM/Gallery edits/<base>_edit.mp4` through a
  pending MediaStore video row, the same `IS_PENDING` dance the still exporter uses; the source is
  never modified.
- `ui/VideoEditorScreen.kt` (`Route.VideoEditor`) is the editor: the clip plays in place with its own
  frame underneath until playback starts, rotate-left/right turn the preview so it matches what Save
  writes (the picture is scaled so a quarter turn still fits the page), and a `RangeSlider` picks the
  kept range in tenths of a second. Save is disabled until something actually changes.
- `ViewerScreen` now offers Edit for every kind; `Navigation` routes a video to the video editor and
  a photo to the still editor.

Verified on the OnePlus 5T against a 20.59 s H.264/AAC clip (copied into `DCIM/Camera` for the test):
rotate + trim produced a 10.59 s file with a 90° display matrix; trim alone kept the source's own
rotation and cut the tail to 9.13 s; rotate alone kept the full 20.59 s and only added the matrix.
Every output keeps h264/aac at the source resolution, and `ffmpeg -f null` decodes each without
errors — no re-encode happened. The editor's trim row and the enabled Save were also checked on a
300 ms camera motion clip.

Tests: `:gallery:lint`, `:gallery:lintVitalRelease`, `:gallery:testDevUnitTest`,
`:gallery:ktlintCheck`.
