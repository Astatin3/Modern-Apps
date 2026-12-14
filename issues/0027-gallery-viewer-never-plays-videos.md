# 0027 — The viewer never plays a video: it paints the video URI as a still

Status: open
Area: gallery
Commit: —

## Symptom

Tapping a video in the grid opens the viewer on a black page with only the duration pill and the
chrome; the video never plays and no frame is shown.

## Expected

A `Kind.VIDEO` page plays the video (with the item's cover frame as the poster until the first frame
arrives), like a motion clip does.

## Actual

`ViewerScreen` only builds a player for motion: `isMotion` is `current.kind == Kind.MOTION || clip != null`
and `motionUri` is set only for those, so a `Kind.VIDEO` page passes its content URI to `ViewerPage`
as `stillModel`. `ViewerPage` hands that to `AsyncImage`, and a video is not an image, so the decode
fails and the page stays black. Nothing in the viewer ever constructs a player for `Kind.VIDEO`.

## Repro

```
adb shell am start -n dev.astatin3.ma.gallery/.MainActivity -a android.intent.action.VIEW \
  -d content://media/external/video/media/1000002606 -t video/mp4
```
(slo-mo clip `SLOMO_20261214_132948_077.mp4`, 10 s). After 4 s the screen is black; tapping the
centre does not start playback; the duration pill reads `0:10`.

## Evidence

- `ui/ViewerScreen.kt`: `val isMotion = current?.kind == Kind.MOTION || clip != null` and `motionUri`
  covers only `Kind.MOTION` / a probed classic clip; `Kind.VIDEO` is not handled.
- `ui/ViewerPage.kt`: the only player is `MotionClipPlayer`, gated on `isMotion && motionUri != null`.
- Screenshots of the open viewer (two attempts, one after a centre tap) show a fully black content
  area with the chrome and the `0:10` pill.

## Notes

- The grid tile for the same item now paints (see 0023): the tile decodes a frame through
  `ImageRequest.videoFrameMillis`, which is the poster the viewer could reuse.
- `MotionClipPlayer` already wraps ExoPlayer with a `PlayerSurface`; a video page needs the same
  surface plus play/pause and seek affordances, and `canScrub` currently excludes `Kind.VIDEO`.
