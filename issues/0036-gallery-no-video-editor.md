# 0036 — No video editor: rotation, cropping and cutting are missing

Status: open
Area: gallery
Commit: —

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
