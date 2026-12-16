# 0076 — Exposure compensation was pushed twice, once in the wrong unit

Status: fixed
Area: camera
Commit: f5bccb323

## Symptom

Moving the brightness slider gave unpredictable exposure: a full-strength slider could apply 1 EV
instead of the lens's maximum (often ±12 EV), or the effect could flip between the two values as the
executor drained its queue.

## Expected

One writer, in EV.

## Actual

`CameraScreenEffects` called `applyExposureCompensation(state.exposureComp)`, which maps the
normalised -1..1 slider onto the lens's EV range and calls `setExposureCompEv(ev)`.
`Camera2Preview` also had `LaunchedEffect(session, exposureCompEv)` and was passed
`state.exposureComp` — the raw normalised value — into `setExposureCompEv`. Both ran on every
slider change, so the last one to reach the executor won.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/Camera2Preview.kt` — the removed effect.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraPreviewSurface.kt` — the call site that
  passed the normalised value under an `exposureCompEv` name.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraControls.kt` —
  `applyExposureCompensation` (the only correct mapping).
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraCapabilities.kt` —
  `reapplyCaptureControls` already re-applies it on every bind, so the preview's copy was never the
  restore path.

## Fix

The preview no longer takes or pushes exposure; `applyExposureCompensation` is the single writer and
the bind restore stays in `refreshCapabilities`. This also removes one `setRepeatingRequest` per
slider move.
