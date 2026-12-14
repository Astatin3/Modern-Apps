# 0027 — The viewer never plays a video: it paints the video URI as a still

Status: fixed
Area: gallery
Commit: 17ecb67ae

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

## Fix

- `ui/ViewerScreen.kt` resolves `videoUri` for every `Kind.VIDEO` page and passes it to `ViewerPage`;
  `ui/ViewerPage.kt` paints the cover through `ImageRequest.videoFrameMillis` (the same request the
  grid tile uses) and overlays `platform/VideoClipPlayer.kt`, so the page is never black.
- `VideoClipPlayer` wraps ExoPlayer with `MediaItem.fromUri`, movie audio attributes and
  `setHandleAudioBecomingNoisy(true)`, a `TextureView` surface, and release in a `DisposableEffect`.
  It pauses off the settled page and on `ON_STOP`; a tap toggles play/pause and restarts a finished
  clip from 0, the seek bar commits on drag release, and the duration pill shows only while playing.
  Video pages give the whole gesture surface to playback, so pinch-zoom stays on stills/motion.
- The surface attaches at page size when playback starts and then shrinks to the reported
  `VideoSize` display aspect ratio. Attaching at page size is required: without a surface the
  decoder never produces a frame and therefore never reports a size, so gating the surface on a
  known size deadlocked both.
- `library/image/.../decoders/VideoFrameDecoder.kt` no longer rotates a frame the retriever already
  returned display-oriented. On the OnePlus 5T, `getScaledFrameAtTime` returned 323x574 for the
  stored 1280x720 rotation-90 clip, then `withRotation(90)` produced 574x323 landscape, so the
  poster painted 1812 px wide behind the player. The new pure `frameNeedsRotation()` compares the
  returned bitmap's aspect with the stored and display aspects; `VideoFrameOrientationTest` covers
  already-oriented, stored-oriented, zero, odd-size and unknown-dimension frames.

Verified on 36b33e7b with the release APK: poster and playing picture both measure 574x1020
(720/1280) centred in the 2160x1020 page, the same item's grid tile is upright, and a tap after the
10 s clip ends restarts it at 0:00. `:gallery:compileDevKotlin`, `:gallery:lint`,
`:gallery:lintVitalRelease`, `:gallery:detekt`, `:gallery:testDevUnitTest`,
`:gallery:updateScreenshotTest`, `:library:image:compileDebugKotlin` and
`:library:image:testDebugUnitTest` all exit 0. Audio output and seeking to a picked position were
not audited.

## Notes

- The grid tile for the same item now paints (see 0023): the tile decodes a frame through
  `ImageRequest.videoFrameMillis`, which is the poster the viewer could reuse.
- `MotionClipPlayer` already wraps ExoPlayer with a `PlayerSurface`; a video page needs the same
  surface plus play/pause and seek affordances, and `canScrub` currently excludes `Kind.VIDEO`.
