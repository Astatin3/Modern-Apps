# 0063 — Every in-memory JPEG still is written to the cache, EXIF-edited and read back

Status: open
Area: camera
Commit: —

## Symptom

A plain JPEG still (and an Ultra-HDR JPEG, and a capture-for-result still) round-trips through the
cache directory even though the bytes are already in memory.

## Expected

The bytes are written once to their destination and the EXIF is stamped in place through the
destination's file descriptor — which `writeExifAttributes` already does.

## Actual

`CameraCaptureProcessing` writes `tmp/cacheDir/stamp_*.jpg`, calls `stampTempFile(tmp, ...)` and
returns `tmp.readBytes()`. The `EXTRA_OUTPUT` capture path additionally stamps the destination
again afterwards (`writeCaptureExif(outputUri, ...)`), so it pays the round trip for nothing.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraCaptureProcessing.kt` — the temp file
  path.
- Callers: `platform/Camera2StillCapture.kt`, `platform/CameraSingleCapture.kt`.

## Notes

Fix direction: save the bytes, then `writeRawCaptureExif(uri, ...)` through the descriptor; delete
`stampStillBytes`. Evidence is a source read.
