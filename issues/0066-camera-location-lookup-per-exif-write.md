# 0066 — Every EXIF write re-asks the location providers, twice on the AVIF fallback

Status: open
Area: camera
Commit: —

## Symptom

Saving a geotagged still costs extra binder round trips to the location service, and an AVIF shot
that falls back to JPEG pays them twice.

## Expected

The location is resolved once per save and passed to whichever EXIF writer runs.

## Actual

`updateLocation()` is called from `writeCaptureExif`, `buildAvifExifTiff`, `writeRawCaptureExif`
and `stampStillBytes`; each call runs `getLastKnownLocation(FUSED_PROVIDER)` and, when that misses,
`getLastKnownLocation(GPS_PROVIDER)` — two binder calls per invocation.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraCaptureProcessing.kt` — the four call
  sites.
- `camera/src/main/java/dev/astatin3/ma/camera/data/CameraSettings.kt` — the provider lookups.

## Notes

Fix direction: resolve once in the save entry point and pass `Location?` down.
Evidence is a source read.
