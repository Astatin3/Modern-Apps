# 0044 — The PHOTO viewfinder drops to 24 fps and stutters in dim light

Status: fixed
Area: camera
Commit: 7837c901b0

## Symptom

The camera pane in PHOTO mode "still drops sometimes" and never feels like a 30 fps viewfinder: it
pans smoothly for a moment, then visibly steps, and gets worse in low light. Two earlier reports
(0021, 0028) covered the stalls that froze the pane outright; this is the steady-state cadence.

## Expected

The viewfinder follows the sensor at 30 fps on this device, in any light, with no periodic dropped
presentations.

## Actual

The preview repeating request never set `CONTROL_AE_TARGET_FPS_RANGE`, so the HAL ran its template
default — this OnePlus 5T reports `[10 30]` — and auto exposure traded frame rate for exposure time.
The pane presented on a strict 2-3-2-3 vsync cadence (33.3 ms / 49.9 ms) at ~24 fps indoors, and
dropped to alternating 66.6 / 83.2 ms intervals, about 13 fps, once the room got darker: the 12-16
fps AE tiers. Still captures were unaffected (they resolve their own request), so the cost was
purely the live pane.

## Repro

OnePlus 5T (`36b33e7b`, Android 15, arm64-v8a), PHOTO mode, camera idle on a wall. Read the layer's
present history with `dumpsys SurfaceFlinger --latency <camera window layer>` in repeated samples,
and the request metadata with `dumpsys media.camera` (`aeTargetFpsRange`).

## Evidence

Before (release build of `ma/main` before this commit):

- `dumpsys media.camera` repeating request: `android.control.aeTargetFpsRange (10005): int32[2]`
  with values `[10 30]`.
- `dumpsys SurfaceFlinger --latency` over ~50 s: 1207 frames, interval histogram 563 intervals at
  ~33 ms, 603 at ~50 ms, 26 at ~66 ms, 13 at ~83 ms — 24.0 fps steady with 15 fps stretches, and
  no gap longer than 83 ms.
- Lens characteristics (`dumpsys media.camera`): the back camera advertises `[10 15]`, `[10 20]`,
  `[10 24]`, `[24 24]`, `[10 30]`, `[30 30]`; the front `[10 15]`, `[10 20]`, `[7 24]`, `[24 24]`,
  `[7 30]`, `[30 30]`, `[10 30]`, so a fixed 30 range is available on both.

After (this commit):

- Repeating request reports `[30 30]`.
- Same latency sampling over ~50 s: 1514 frames, 1416 intervals at ~33 ms, 58 at ~50 ms, worst gap
  50 ms — 29.9 fps, no 66/83 ms stretches.
- Portrait 30.4 fps, Video 30.8 fps, and with Motion Photo off (ZSL ring enabled, reprocessable
  session) 29.9 fps.
- Stills are not darkened: a PHOTO still through the ring and a PORTRAIT capture both measure a
  mean luminance of ~114 over 4608x3456, unchanged from the pre-fix capture.

## Fix

- `domain/PreviewExposurePolicy.targetFpsRange` returns the highest **fixed** range the lens
  advertises at or below `PREVIEW_TARGET_FPS` (30), and null when none exists. A fixed range is the
  point: an open range such as `[10 30]` still permits a 10 fps fallback, and the HAL only honours
  `min == max` as a hard rate.
- `Camera2Controls.resolve` fills `ResolvedRequestParams.aeTargetFpsRange` from it, and
  `applyPreviewParams` writes `CONTROL_AE_TARGET_FPS_RANGE` onto the `TEMPLATE_PREVIEW` request. The
  pin therefore covers PHOTO, PORTRAIT, PANO, SPHERE and the idle Video preview, and the ZSL ring /
  analysis frames that the same repeating request feeds inherit it.
- The NIGHT extension session passes `pinPreviewFrameRate = false`: the extension owns the exposure
  time for its long captures, so its preview keeps the HAL range.
- Still captures are untouched: `StillCapture.resolve` copies only the fields it needs into
  `ResolvedStillParams`, which has no frame-rate key, so a capture still uses its own exposure.
- This matches the floor the manual-exposure path already enforced
  (`PreviewExposurePolicy.PREVIEW_MAX_EXPOSURE_NANOS` = 1/30 s), so auto and manual exposure now
  agree on what the live pane may do; low light costs ISO (grain) rather than frame rate.
- Tests: `PreviewExposurePolicyTest` pins the selection (fixed 30 preferred, highest fixed below 30
  otherwise, open ranges and fixed 60 ignored, null when nothing qualifies).
- Checks: `:camera:compileDevKotlin`, `:camera:testDevUnitTest`, `:camera:lint`,
  `:camera:checkDevAarMetadata`, `:camera:assembleRelease` — all pass.
