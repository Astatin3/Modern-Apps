# 0047 — The front preview is mirrored exactly when the saved selfie is not

Status: fixed
Area: camera
Commit: 0c8a0ca39

## Symptom

With the front lens selected the viewfinder shows the scene the opposite way round from the file
the shutter saves: with "Selfie mirroring" on (the default) the preview is un-mirrored while the
saved photo/video is mirrored, and with it off the preview is mirrored while the file is not.
Text in the scene reads reversed in whichever surface is mirrored, so the user cannot trust the
viewfinder to match the capture.

## Expected

The front preview mirrors exactly when the saved capture does: the setting is documented as
"Mirror the front camera preview and saved selfies" (`settings_mirror_front_description`).

## Actual

`CameraScreenState.mirrorPreview` was `lensFacing == FRONT && !mirrorFront`, while captures are
mirrored by `CameraViewModel.mirrorCaptures` = `lensFacing == FRONT && mirrorFront`
(`CameraViewModelActions.kt`). The two decisions disagree on every setting value.

## Repro

Front lens, any scene containing text:

1. Settings → Selfie mirroring on (default): the preview is NOT mirrored, the saved file is.
2. Turn it off: the preview IS mirrored, the saved file is not.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraScreenState.kt` — `mirrorPreview`.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraViewModelActions.kt` — `mirrorCaptures`.
- `camera/src/main/java/dev/astatin3/ma/camera/data/CameraSettings.kt` — the setting owns both.
- `camera/src/main/res/values/strings.xml` — "Mirror the front camera preview and saved selfies".

## Fix

`mirrorPreview` is now `lensFacing == FRONT && mirrorFront`, i.e. the same predicate the capture
uses, and `CameraScreenStateTest` asserts the four (lens, setting) combinations instead of pinning
the inverted behaviour.
