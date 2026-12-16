# 0051 — The screen flash is computed and offered but never fired

Status: open
Area: camera
Commit: —

## Symptom

With the front lens and flash set to on (or auto in a dark scene), the UI offers the flash the
`FlashModePolicy` says the lens has — the screen flash — but nothing happens at capture time: the
phone does not light the screen as a flash, and the saved selfie is as dark as with flash off.

## Expected

A front-lens still whose flash decision is `SCREEN` lights the screen (a bright overlay at the
power needed for the exposure) for the capture and restores it afterwards.

## Actual

The decision is computed (`StillCapture.kt`) and the top bar advertises the mode
(`FlashModePolicy`/`CameraTopBar`), but nothing consumes the decision to drive a screen flash: no
overlay, no window brightness change.

## Repro

1. Front lens, flash → On, dark room.
2. Press the shutter.
3. No screen flash occurs and the selfie is unlit.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/StillCapture.kt` — the screen-flash decision
  is computed and dropped.
- `camera/src/main/java/dev/astatin3/ma/camera/domain/FlashModePolicy.kt` — `usesScreenFlash` is
  what `CameraScreenState.screenFlashAvailable` reports to the UI.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraTopBar.kt` — the flash row offers the mode.
