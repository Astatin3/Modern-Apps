# 0052 — A RAW-night capture that throws leaves the shutter claimed, and the ring image may be encoded twice

Status: open
Area: camera
Commit: —

## Symptom

On a RAW-night capture (night route with the RAW ring live) an exception in the merge/save path
leaves the shutter dead for the rest of the session: every later press is ignored because
`isCapturingMutable` was never cleared. Under a related failure the encoder can also be handed the
same image twice (once by the ring's writer, once by the capture path's own `runCatching`).

## Expected

Any failure in the RAW-night merge/save path is caught and reported like the YUV night path's
`catch (Throwable)` (`CameraNightCapture.kt`), and the in-flight capture flag is always cleared.

## Actual

`Camera2RawNightGlue`'s merge/save work runs inside `viewModelScope.launch` without a terminal
catch, so a thrown exception cancels the coroutine after the flag was claimed and nothing resets
`isCapturingMutable`. Separately, `Camera2Driver`'s `queueInputImage` and `capture` share one
`runCatching`, so a throw from either leaves the caller unable to tell whether the encoder owns the
image — and the callers then close it.

## Repro

1. Enable RAW night (Settings), dark scene, RAW-capable lens.
2. Force a save failure (e.g. revoke the save location / fill the volume).
3. The shutter is dead afterwards until the app is restarted.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/Camera2RawNightGlue.kt` — the merge/save
  launch has no `catch`.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraNightCapture.kt` — the YUV path does
  catch `Throwable`, which shows the intended shape.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/Camera2Driver.kt` —
  `queueInputImage` + `capture` inside one `runCatching`;
  `platform/camera2/Camera2SessionRingCapture.kt` encodes/closes afterwards.
