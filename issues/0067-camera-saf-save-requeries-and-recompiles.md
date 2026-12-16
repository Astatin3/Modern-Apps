# 0067 — A SAF save re-queries the provider for a name the caller already has

Status: open
Area: camera
Commit: —

## Symptom

Saving into a SAF folder issues an extra provider query and a media-scan IPC per file, after the
bytes are already written.

## Expected

`scanSafDoc` uses the display name the save path built, and no per-call regex compilation.

## Actual

`scanSafDoc` opens a cursor on the document to read `OpenableColumns.DISPLAY_NAME` (the caller
passed that name in), then runs `MediaScannerConnection.scanFile`. (The regex compile per call was
fixed in f5bccb323.)

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/data/CameraSaveRouting.kt` — `scanSafDoc`.
- `camera/src/main/java/dev/astatin3/ma/camera/data/CameraSaveLocation.kt` — the scan call.

## Notes

Fix direction: take `displayName` as a parameter. Evidence is a source read.
