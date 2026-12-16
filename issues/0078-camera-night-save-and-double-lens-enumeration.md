# 0078 — The night save ran on the CPU pool, and cold start could enumerate lenses twice

Status: fixed
Area: camera
Commit: f5bccb323

## Symptom

Two unrelated main-cost items from the same pass:

1. Saving a night capture (AVIF/JPEG encode + MediaStore insert) competed with preview and analysis
   for `Dispatchers.Default`.
2. A cold start could run the lens enumeration twice, i.e. two rounds of HAL
   `getCameraCharacteristics` plus stream-configuration enumeration.

## Expected

Blocking save work on IO; one enumeration per process.

## Actual

`onNightBurstDone` wrapped the whole `mergeNightFrames` (merge then `saveProcessedStill`) in
`withContext(Dispatchers.Default)`. `ensureLensesEnumerated` guarded on
`availableLensesMutable.value.isNotEmpty()`, which both startup paths (the enrichment launch and
`probeSloMoSupport`) could pass before either published.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraNightCapture.kt` — the Default
  context around the save.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/LensSelector.kt` — the non-atomic guard.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraViewModelStartup.kt` and
  `CameraStartup.kt` — the two startup callers.

## Fix

`mergeNightFrames` is entered in an IO context (the native merge still switches to Default inside
`NightCaptureEngine`), so the encode and the MediaStore write leave the CPU pool. The enumeration
guard is a file-level `AtomicBoolean` set before the body and cleared in `finally`, so a failed
enumeration still retries while a concurrent second caller returns immediately. The SAF path
sanitiser regex in `CameraSaveLocation` also became a constant instead of compiling per call.
