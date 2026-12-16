# 0048 — With the NIGHT extension preview bound the shutter does nothing and night never disengages

Status: open
Area: camera
Commit: —

## Symptom

On a lens that advertises the vendor NIGHT extension (extension 4) and is in a dark scene, the
viewfinder switches to the extension preview. In that state a shutter press produces nothing at all
(no capture, no flash feedback, no error), and the scene brightening does not turn night mode back
off.

## Expected

A shutter press in the extension preview captures a still through the extension session (that is
what `routeStillCapture` selects `StillRoute.SINGLE` for, with the comment "a plain single capture
through that ImageCapture lets the vendor pipeline produce the multi-frame night image"), and
brightening the scene disengages night mode.

## Actual

- `capturePhoto()` starts with `val session = activeCamera2Session ?: return`. While the extension
  preview is composed the regular preview has left composition and unregistered its session, and
  the extension session is registered in a DIFFERENT field
  (`registerCamera2ExtensionSession` → `activeCamera2ExtensionSession`), so `activeCamera2Session`
  is null and the press returns before it even claims `isCapturingMutable`. The captured path is
  never reached.
- The night engagement/disengagement hysteresis is fed by the regular session's analysis stream
  (`PhotoAnalyzer` average Y → `onLuminance`). With the regular session unbound there is no luma
  source at all, so a latched `nightModeActive` can only be cleared by the user override.

## Repro

Any device whose lens advertises `CameraCharacteristics.CONTROL_AVAILABLE_EXTENSIONS` containing
4 (the GrapheneOS Pixel line the code comments mention; not reproducible on the OnePlus 5T, whose
lenses reject the extension), dark room, PHOTO mode:

1. Wait for the extension preview to bind (`Camera2NightPreview` composed).
2. Press the shutter: nothing happens.
3. Brighten the scene: night mode stays engaged.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraPhotoCapture.kt` — `capturePhoto()`
  returns on a null `activeCamera2Session`; `routeStillCapture()` returns SINGLE when
  `nightPreviewActiveMutable` is set.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/Camera2NightGlue.kt` —
  `registerCamera2ExtensionSession` writes `activeCamera2ExtensionSession`, a different field.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraNightMode.kt` — engagement is the
  luma hysteresis; nothing feeds it without the regular session's analysis stream.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/Camera2NightPreview.kt` +
  `platform/camera2/Camera2ExtensionSession.kt` — the extension preview never pins its buffer size
  or installs the fill transform either (`Camera2PreviewSession.pinPreviewStream` has no
  counterpart), so its stream is stretched to the box and an unsupported size can be requested.

## Notes

Fix direction: route the shutter (and the zoom/torch/focus controls) to the extension session while
it is bound, feed luma from the extension preview's own frames (or keep a low-rate analysis target
alive beside it), and pin + transform the extension preview surface like every other preview.
