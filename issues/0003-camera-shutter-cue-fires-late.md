# 0003 — Camera shutter feedback fires only after the JPEG is delivered

Status: fixed
Area: camera
Commit: 80e80d933 (merged dff225fff)

## Symptom

Pressing the shutter on the default still route left the viewfinder unchanged for the whole capture
(~0.5 s on a Pixel 8a) before the dim cue appeared, which reads as a slow shutter next to AOSP.

## Expected

The capture cue fires when the sensor starts exposing, as on stock camera apps.

## Actual

`CaptureFlashOverlay` was driven by `shutterFeedback`, emitted from `onStillCaptured` — after the
HAL returned the reprocessed JPEG.

## Evidence

- `camera/.../platform/CameraPhotoCapture.kt` emitted `emitShutterFeedback()` inside
  `onStillCaptured`.
- Default still route is a ZSL reprocess with `NOISE_REDUCTION_MODE_HIGH_QUALITY`,
  `EDGE_MODE_HIGH_QUALITY`, `TONEMAP_MODE_HIGH_QUALITY` (`platform/camera2/Camera2Controls.kt`,
  `StillCapture.kt`), so completion is hundreds of ms after the press.

## Fix

Both `StillCallback`s gained `onCaptureStarted()`, forwarded from the real Camera2
`CaptureCallback.onCaptureStarted` in `Camera2Driver`/`Camera2Session`/`Camera2ExtensionSession`
(regular, reprocess ring, extension/night, RAW). The cue is emitted there exactly once per shot and
removed from the completion path; stale "CameraX onCaptureStarted" docs corrected. Capture
templates, reprocess modes and the Motion save pipeline are unchanged.

Verified: `:camera:compileDevKotlin` exit 0; targeted tests `CameraShutterCueTest` (2),
`StillCaptureTest` (16), `Camera2ExtensionSessionTest` (6), `ReprocessRingSessionTest` (8), all 0
failures; `:camera:lint` exit 0; detekt issues 236 → 234 versus the parent commit.
