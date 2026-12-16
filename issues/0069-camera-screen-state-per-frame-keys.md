# 0069 — The screen-state holder keys on per-frame values, so a zoom or sweep recomposes everything

Status: open
Area: camera
Commit: —

## Symptom

Pinching, tilting the phone (level/roll), a long-exposure countdown and a panorama sweep all make
the whole camera screen recompose — top bar, preview modifier, RenderEffects, overlays, settings,
shutter row — instead of just the element that shows the value.

## Expected

Per-frame values are read where they are drawn.

## Actual

`RememberCameraScreenState` collects ~58 flows into one `CameraScreenState` value whose `remember`
keys include `zoomRatio`, `roll`, `longExposureProgress`/`Remaining`, `panoDots`,
`currentAngle`/`currentPitch` and the 1 Hz recording timer. Any emission allocates a new state
object and every child of `CameraScreen` re-executes: roll arrives at ~15 Hz, the long-exposure tick
at 20 Hz (`LONG_EXPOSURE_TICK_MS = 50`) and panorama sensor updates at ~50 Hz
(`SENSOR_DELAY_GAME`).

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/RememberCameraScreenState.kt` — the collects and
  the `remember` key list.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraScreen.kt` — the single consumer.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraNightCapture.kt` and
  `platform/PanoramaEngine.kt` — the producers of those values.

## Notes

Fix direction: keep per-frame values out of the holder and collect them inside the overlay that
draws them (`LevelOverlay`, `LongExposureOverlay`, `PanoramaOverlay`, the zoom row); leave the
holder for structural/session state. Evidence is a source read; no recomposition counts were taken.
