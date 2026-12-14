# 0004 — Motion Photo "Off" was fabricated and ignored under AVIF

Status: fixed
Area: camera
Commit: 7e535773f

## Symptom

With AVIF as the effective still format, the Motion Photo dropdown rendered disabled, displayed
"Off" regardless of the stored value, ignored taps, and capture kept writing the stored 1/3/5 s
motion clip.

## Expected

The control shows the stored choice; Off is always selectable and actually stops motion capture.

## Actual

`displayed` was forced to `MotionPhotoDuration.OFF` whenever `motionPhotoBlockedByAvif` was true, the
button was `enabled = false`, and the stored duration was still used by the capture path.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraPostProcessingSettings.kt` (pre-fix
  `displayed`/`enabled` logic).

## Fix

The control always renders the stored `motionPhotoDuration`. Only the clip lengths are disabled under
effective AVIF (`enabled = !blocked || duration == OFF`), with a reason line distinguishing "Off
stored, motion needs JPEG" from "stored duration inactive". No format switching, no new setting.

Verified: `:camera:testDevUnitTestNative --tests dev.astatin3.ma.camera.ui.CameraCovC2SettingsTest`
8/8 green (test rewritten red→green), `:camera:compileDevKotlin` exit 0.
