# 0050 — The repeating request re-arms AF and AE pre-capture every frame

Status: open
Area: camera
Commit: —

## Symptom

With a tap-to-focus region set (or a metering region carried by the control state), autofocus keeps
hunting for as long as the region stays set, and AE pre-capture keeps restarting: the preview
visibly pumps between focus positions, the lens is never left converged, and captures that wait for
"AE converged" are slower.

## Expected

A trigger is a one-shot: start it once, wait for the result (AF state focused / AE converged), then
clear the trigger on the repeating request.

## Actual

`applyPreviewParams` sets `CONTROL_AF_TRIGGER = START` and `CONTROL_AE_PRECAPTURE_TRIGGER = START`
on the repeating request whenever the corresponding metering regions are non-empty, and the
repeating request is re-issued on every zoom / EV / torch / control change. Every one of those
re-arms the trigger; the trigger value is never reset to IDLE.

## Repro

1. Tap to focus on a low-contrast subject.
2. Watch the preview pump (and repeated AF state transitions in `dumpsys media.camera`).
3. Change zoom or EV: the same re-arm happens on each update.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/Camera2Driver.kt` —
  `set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)` and
  `CONTROL_AE_PRECAPTURE_TRIGGER_START` in the repeating-request builder, gated only on the region
  being non-empty.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/Camera2Session.kt` — the repeating
  request is rebuilt and re-issued on every control change.
