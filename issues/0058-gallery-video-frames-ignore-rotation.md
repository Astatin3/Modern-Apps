# 0058 — Video frame extraction never reads the clip's rotation

Status: open
Area: gallery
Commit: —

## Symptom

A clip recorded in portrait can show its extracted frame (motion cover, editor frame, poster)
rotated 90 degrees, because the frame is decoded in the encoder's orientation and nothing in the
extraction applies the container's rotation.

## Expected

An extracted frame is oriented like the clip (apply the video track's rotation metadata, or rotate
by the value the extractor reports).

## Actual

`FrameExtract` decodes frames straight from the decoder output and never reads the track's rotation
(no `MediaFormat.KEY_ROTATION`/`METADATA_KEY_VIDEO_ROTATION` anywhere in the file). Whether every
caller compensates is NOT established — the motion-cover, scrubber and editor paths call it
directly, so this needs a per-caller check before changing the extractor.

## Repro

Not yet run on a device. Plan: record a portrait clip, open it in the motion scrubber/editor, and
compare the extracted frame's orientation with the clip's playback orientation.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/platform/FrameExtract.kt` — no rotation handling in
  any extraction path.
- Callers: `ui/EditorFrameSheet.kt`, `ui/MotionScrubberSheet.kt`, `ui/VideoEditorScreen.kt`,
  `data/MediaStoreSource.kt`.
