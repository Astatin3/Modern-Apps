# 0049 — A manual long shutter is silently saved as a fast frame at boosted ISO

Status: open
Area: camera
Commit: —

## Symptom

With the manual exposure control set to a long shutter (e.g. 1 s), a photo does not take a second:
there is no countdown and no full-exposure still. The saved image is the same ~1/30 s frame the
viewfinder shows, with the ISO raised to compensate, so the whole point of the manual shutter is
lost without any error.

## Expected

A still taken with a manual long shutter locks the full exposure on the session for that capture
(what `captureSinglePhoto` already does for `SingleCapturePlan.nightExposure`), so the file really
is a 1 s exposure.

## Actual

`capturePhoto()` runs `tryCaptureCamera2Still()` before it consults `routeStillCapture()`.
`routeStillCapture()` deliberately answers `StillRoute.SINGLE` for
`stillExposureOverrideRequired()` precisely so the full exposure gets locked, but
`tryCaptureCamera2Still()` (`Camera2StillCapture.kt`) takes the ring/direct still for the plain
case and returns true first, so the SINGLE route — and its `setManualExposure(plan.nightExposure)`
lock — never runs. The still is captured with the preview's capped split.

## Repro

1. Manual exposure controls: shutter 1 s, ISO low.
2. Press the shutter.
3. The saved JPEG/DNG reports a ~1/30 s exposure (and a boosted ISO) instead of 1 s.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraPhotoCapture.kt` — `if
  (tryCaptureCamera2Still()) return` sits above `captureStillRoute(route)`; `routeStillCapture()`
  maps `stillExposureOverrideRequired()` to `StillRoute.SINGLE` with the comment "a still with a
  long manual shutter must lock the full exposure".
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraSingleCapture.kt` —
  `captureSinglePhoto()` is the only path that applies `plan.nightExposure` (the still override)
  through `session.setManualExposure`.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraManualControls.kt` — the live request
  is capped at 1/30 s (`PreviewExposurePolicy.PREVIEW_MAX_EXPOSURE_NANOS`) with a compensating ISO.

## Notes

Fix direction: consult the route before `tryCaptureCamera2Still()` (or pass the still-exposure
requirement into it so the ring path can apply the lock), and keep the night/processed routes where
they are.
