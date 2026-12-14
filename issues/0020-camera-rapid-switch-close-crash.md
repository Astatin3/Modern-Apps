# 0020 — Rapid mode switching crashes the camera with RejectedExecutionException

Status: fixed
Area: camera
Commit: de2b9d1a1

## Symptom

Repeatedly switching between Photo and video modes (the user's "switching camera modes quickly"
repro) kills the app:

```
FATAL EXCEPTION: main
Process: dev.astatin3.ma.camera
java.util.concurrent.RejectedExecutionException: Camera2Executor is shut down
  at Camera2Executor.execute(Camera2Executor.kt:)
  at Camera2Session.close(Camera2Session.kt:)
  at Camera2PreviewSession.build(Camera2PreviewSession.kt:)
```

The same crash also fires through `Camera2HighSpeedSession.close` from
`Camera2SloMoPreviewSession.build`, and through `Camera2ExtensionSession.close` from the night
holder.

## Expected

Switching modes quickly never crashes; a session built while its holder is being released is closed
cleanly.

## Actual

`Camera2PreviewSession.build()` creates a `Camera2Session` on `Dispatchers.Default` and, if the
holder was closed in the meantime, calls `built?.close()`. The holder's close has already called
`executor.shutdown()`, so `Camera2Session.close()`'s `executor.execute { ... }` throws
`RejectedExecutionException` on the main thread and terminates the process.

## Repro

1. Open the camera on a release build.
2. Toggle video on/off and tap a video mode repeatedly (e.g. Slo-Mo ↔ Video ↔ Photo).
3. Within a few cycles the app exits with the exception above.

## Evidence

- `adb logcat -b crash` on the OnePlus 5T release build: the fatal stack above (12-14 12:32:56),
  and a second variant via `Camera2HighSpeedSession.close` in round 2 of a 24-tap switching loop.
- `Camera2PreviewSession.close()` calls `session?.close()` then `executor.shutdown()`;
  `Camera2Session.close()` unconditionally submitted teardown to the executor.

## Fix

`Camera2Executor.tryExecute()` posts without throwing. `Camera2Session`, `Camera2HighSpeedSession`
and `Camera2ExtensionSession` share one extracted teardown body; `close()` submits it via
`tryExecute` and runs the identical body inline when the executor is already shut down, so outputs,
ring buffers and the HAL device are still released. The preview and slo-mo holders re-check `closed`
after installing a built session and release the late session instead of leaking it;
`rebuildNext()` never opens on a shut-down executor.

Verified: unit tests fail red without the fix (`closeAfterExecutorShutdownTearsDownWithoutThrowing`
in all three session test classes) and pass with it; on the OnePlus 5T release build a 3 × 8-tap
switching loop kept the same PID, frames advanced 353 → 393 over 3 s, the crash buffer stayed empty,
and no camera client remained open after leaving.
