# 0015 — Slo-Mo and Cinematic preview fail to initialize with an NPE

Status: open
Area: camera
Commit: —

## Symptom

On a Pixel 8a (Android 17), switching to Slo-Mo or Cinematic never produces a preview: the
viewfinder stays black and the mode is unusable.

## Expected

The Slo-Mo/Cinematic viewfinder streams at the high-speed rate before any recording starts.

## Actual

`Camera2SloMoPreviewSession.build()` throws, and the failure is caught into a retryable init error:

```
I Camera2SloMoPreview: Camera2 slo-mo preview init failed for facing BACK: Attempt to invoke
virtual method 'java.lang.Class java.lang.Object.getClass()' on a null object reference
I SloMo: Camera2 slo-mo failed for 0:CINEMATIC; showing retryable bind error
```

The `Object.getClass()` null dereference happens inside the `build()` call chain (id resolution,
characteristics snapshot, high-speed planning, recording-core construction), and is masked by
`catch (e: RuntimeException)`.

## Evidence

- Release build on Pixel 8a: one line per switch into Slo-Mo/Cinematic, black preview, no frames.
- `Camera2SloMoPreviewSession.kt` catch block only stores `e.message` (the stack was added later).
- The same modes work on a OnePlus 5T (Android 15), so the dereference is device/characteristics
  dependent.
