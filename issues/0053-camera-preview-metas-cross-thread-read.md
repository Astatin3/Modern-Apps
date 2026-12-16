# 0053 — `previewMetas` is written on the camera executor and read on `Dispatchers.Default`

Status: open
Area: camera
Commit: —

## Symptom

A rare unsynchronized read of the session's preview capture-result ring: the RAW-night glue reads
`previewMetas` from a `Dispatchers.Default` coroutine while the session's capture callbacks append
to it on the camera executor, so a read can observe a torn/partially updated deque (wrong EXIF
values in a DNG, or a `ConcurrentModificationException`).

## Expected

One owner for the buffer (or a lock / copy-on-write snapshot) so readers never see a half-updated
structure.

## Actual

`Camera2Session.previewMetas` is appended in the capture callback and exposed through a plain
getter; `Camera2RawNightGlue` reads it on `Dispatchers.Default`.

## Repro

Not reproducible on demand (a race): RAW night capture with the merge/save path reading the ring
while preview capture results keep arriving. The read/write split is visible in the source; a
`ConcurrentModificationException` or a wrong EXIF value in a DNG is the observable failure.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/Camera2Session.kt` — the append and
  the getter.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/Camera2RawNightGlue.kt` — the off-executor
  read.
