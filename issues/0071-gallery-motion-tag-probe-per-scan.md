# 0071 — Every library scan opened a file descriptor per video to read its Motion Photo tag

Status: fixed
Area: gallery
Commit: f5bccb323

## Symptom

Opening the library (or writing a cover, or renaming a folder, all of which re-run discovery) cost
one `open`/`read`/`close` per video in the library, plus a tail buffer allocation each, on the IO
dispatcher.

## Expected

The tag answer is read once per file revision.

## Actual

`MediaStoreSource.rowItem` called `MotionClipTag.poster` for every video row on every scan: a file
descriptor open, a `VideoPosterTag.read` over the clip's tail box, and the parsed `Poster` retained
only long enough to read `motionPhoto` and `keyFrameMs`.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/data/MediaStoreSource.kt` — the per-row probe.
- `gallery/src/main/java/dev/astatin3/ma/gallery/platform/MotionClipTag.kt` — `poster` opens the
  descriptor and reads the tail.

## Fix

The answer — two fields, `motionPhoto` and `keyFrameMs` — is cached in a bounded `LruCache` keyed by
`"$id@$size@$modified"`, so any rewrite of the file (new size or mtime) invalidates it and a rescan
of an unchanged library opens no files. `GalleryItem` is built from the cached record instead of the
live `Poster`.
