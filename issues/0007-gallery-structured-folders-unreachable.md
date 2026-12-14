# 0007 — Structured folders and sidecar writes were unreachable (no SAF picker)

Status: fixed
Area: gallery
Commit: 425a14ec0 (merged 93e5a2ef9)

## Symptom

The gallery only ever showed flat MediaStore photos. Structured families
(`<name>.mp4` + `<name>.json`, `burstpicture<N>/`) were never discovered and every "Set as cover"
fell back to the app database.

## Expected

The user can grant a folder; its structured families appear and sidecars are written next to the
files.

## Actual

`RootsRepository` and `SidecarStore` read `GalleryPrefs.treeUris`, but nothing in the app ever wrote
it — there was no folder picker and no `takePersistablePermission` call.

## Evidence

- `gallery/.../data/GalleryPrefs.kt` (`treeUris` readers only).
- `gallery/.../data/RootsRepository.kt`, `SidecarStore.kt` (both consume the prefs).

## Fix

Added `data/SourceGrants.kt` (single owner of SAF grants: `takePersistablePermission` on grant,
`releasePersistableUriPermission` on removal), a `PersistableOpenDocumentTree` contract (the stock
`OpenDocumentTree` does not set `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`), a "Source folders" section
with add/remove actions on the Folders tab, and a wire-up in `Navigation`. The snapshot flow already
observes `treeUris`, so grants refresh the library.

Verified: `:gallery:compileDevKotlin` exit 0, `:gallery:testDevUnitTest` green, `9-folders`
screenshot shows the section with add/remove affordances.
