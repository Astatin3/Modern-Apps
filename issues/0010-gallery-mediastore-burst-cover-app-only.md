# 0010 — Covers for MediaStore-folded bursts can only live in the app database

Status: open
Area: gallery
Commit: —

## Symptom

Choosing a cover frame for a burst that was discovered through MediaStore (frames in
`DCIM/.../` with no granted SAF tree) shows the app-only message and never writes `meta.json` next
to the frames, so the choice is invisible to anything else and lost if app data is cleared.

## Expected

The cover is written into the burst folder's `meta.json`, like a SAF-discovered burst.

## Actual

`coverSidecarName(item)` returns null for `Kind.BURST` items whose id starts with the
MediaStore-burst prefix, and `SidecarStore.writeCover` then returns false; the UI falls back to Room
with `cover_local_only_burst`.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/domain/CoverPolicy.kt:30-38`.
- `gallery/src/main/java/dev/astatin3/ma/gallery/data/SidecarStore.kt:59-61`.
- Documented as a limitation in `gallery/AGENTS.md`.

## Fix

Needs a write path for MediaStore-discovered burst folders: resolve the folder's primary-storage
path to a `DocumentsContract` document (or fall back to direct file access when the app owns the
media), then write `meta.json` through the same `SidecarStore` path as SAF bursts.
