# 0077 — Zoom, torch, exposure and flash rebuilt the repeating request for unchanged values

Status: fixed
Area: camera
Commit: f5bccb323

## Symptom

Pinch-zooming enqueued one full request rebuild per pointer move, including the values the bind
restore had just pushed; the same for torch, flash and (before 0076) exposure.

## Expected

A control push that changes nothing costs nothing.

## Actual

`Camera2Session.setZoomRatio`/`setTorch`/`setExposureCompEv`/`setFlashSetting` each copied the
control state and called `issueRepeatingRequest()` unconditionally, and the executor serialises
those tasks (each rebuild resolves controls, allocates a callback and issues
`setRepeatingRequest`).

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/Camera2Session.kt` — the four
  setters.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/Camera2Driver.kt` —
  `issueRepeatingRequest`'s resolve + issue.

## Fix

Each setter compares against the executor-owned state and returns early when the value is unchanged.
A pinch that emits equal samples and a bind restore that re-pushes the live value now cost no binder
traffic, and Camera2Preview's bind-time pushes stay as the fast restore path.
