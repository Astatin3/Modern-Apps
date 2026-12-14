# 0002 — Camera freezes on device

Status: open
Area: camera
Commit: —

## Symptom

User report after installing `dev.astatin3.ma.camera` on a Pixel 8a: "the camera has some freezing
problems".

## Expected

Viewfinder and controls stay responsive; the shutter cue fires immediately and capture completes
without the UI stalling.

## Actual

Freezes observed by the user. Root cause not yet established. Note the installed build is the `dev`
variant (`dumpsys package dev.astatin3.ma.camera` → `flags=[DEBUGGABLE ...]`), not a release build:
no `RELEASE_STORE_*` signing properties exist on the build machine, so `assembleRelease` fails at
`:camera:verifyReleaseSigning`. A debuggable build is not R8-optimized and is expected to be slower
in the preview pipeline; that is a candidate, not a proven cause.

## Repro

1. Install `./install dev --device=<serial> camera`.
2. Open the camera, use the viewfinder and take photos until the freeze occurs.

## Evidence

- Installed package flags: `DEBUGGABLE HAS_CODE ...` (`dumpsys package dev.astatin3.ma.camera`).
- Recent capture-timing change (`80e80d933`) moved `shutterFeedback` emission onto Camera2's
  `onCaptureStarted` callback, i.e. onto the capture executor thread; it emits into a
  `MutableSharedFlow(extraBufferCapacity = 1)` consumed by Compose. Not yet shown to be involved.
- No `FATAL EXCEPTION` in logcat around the install-time smoke test.

## Next steps

1. Reproduce on a release build first (create a local keystore and set the four `RELEASE_*` gradle
   properties in the user-level `~/.gradle/gradle.properties`, then `./install release`).
2. Capture `adb logcat` plus `adb shell dumpsys gfxinfo dev.astatin3.ma.camera` and an ANR trace
   (`adb bugreport` / `adb shell dumpsys activity lastanr`) during a freeze.
3. If it reproduces on release, bisect against the pre-cue commit (`9c023e552`) to separate the cue
   change from pre-existing camera issues.
