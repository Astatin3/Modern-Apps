# 0041 — Key-frame picking is a row of frame tiles, not a timeline slider

Status: fixed
Area: gallery
Commit: be96d51bf

## Symptom

The editor's key-frame sheet shows ten fixed tiles; the user can only land on one of ten sampled
times, cannot see which part of the clip they are in, and must tap a tile to move a single frame.

## Expected

One slider across the clip's full timeline, with the frame at the slider's position previewed as it
moves, so any millisecond in the clip is reachable and the position is visible as a time.

## Actual

`ui/EditorFrameSheet.kt` decodes `FRAME_COUNT = 10` tiles via `FrameExtract.thumbnails` and selects
one tile; `onSelect` fires only on tap, and `nearestIndex` maps a time back to a tile.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorFrameSheet.kt:52-215` — filmstrip, tiles,
  `nearestIndex`.
- Device (5T): the sheet showed six thumbnails and an "Auto: on" row, no slider.

## Fix

`EditorFrameSheet` is one `Slider` over the clip's duration with a 160 dp preview that re-decodes the
frame 60 ms after the handle settles. The value commits on release and on dismissal, and a saved
edit writes that frame. The sheet and the scrubber share `ClipTimeText.formatClipTime`, which prints
hundredths of a second below ten seconds, so a 290 ms motion clip reads `0.12 s of 0.29 s` instead
of `0:00 of 0:00`. The filmstrip, its tiles and the auto-sharpest switch are deleted, along with
their strings.

Verified: `:gallery:testDevUnitTest` and `:gallery:lint` green; on the test device the sheet opens
at the embedded key frame (`0.12 s of 0.29 s`), a drag to `0.27 s` re-renders the preview, and the
editor's frame follows the released value.
