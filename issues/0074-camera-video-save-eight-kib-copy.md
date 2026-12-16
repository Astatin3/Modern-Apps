# 0074 — Video saves copied the recording through an 8 KiB user-space loop

Status: fixed
Area: camera
Commit: f5bccb323

## Symptom

Saving a long recording stayed on the IO thread for a long time after the muxer finished, and the
phone warmed up during it.

## Expected

The kernel moves the bytes; the app makes one or two calls.

## Actual

Both save paths did `file.inputStream().use { input -> input.copyTo(os) }`, and Kotlin's `copyTo`
defaults to an 8192-byte buffer: a 300 MB clip is ~38k read+write pairs, each a JNI crossing.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/data/MediaStoreSaver.kt` — `saveVideoFileToUri` and
  `saveVideoFile`.
- Callers: `platform/CameraVideoRecording.kt`, `platform/Camera2SloMoGlue.kt`, both on
  `Dispatchers.IO`.

## Fix

`MediaStoreSaver.copyFileInto` opens the destination document's file descriptor and runs
`FileChannel.transferTo` in a loop (a kernel-side copy for a file→file transfer), falling back to
`copyTo(out, 1 MiB)` for providers that refuse a writable descriptor. A partial channel copy reopens
and rewrites the document, so the result is the same file either way.
