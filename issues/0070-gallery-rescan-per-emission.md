# 0070 — Every snapshot emission re-runs the whole scan

Status: open
Area: gallery
Commit: —

## Symptom

Writing a cover, renaming a folder or adding photos to a user folder makes the library rebuild from
scratch (MediaStore query + SAF tree walk + per-item sidecar reads) instead of updating the piece
that changed.

## Expected

Index-only changes (covers, membership, favourites) re-apply to the cached snapshot without
re-scanning storage.

## Actual

`RootsRepository.snapshots` combines the prefs, Room and grant flows with `discover`, which runs
`mediaStore.list` and the full SAF walk on every emission. A cover write goes through
`itemCovers`, so it pays for a complete rescan. (The batched membership write in f5bccb323 already
cuts the emission count from one per photo to one per selection.)

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/data/RootsRepository.kt` — the combine and
  `discover`.
- `gallery/src/main/java/dev/astatin3/ma/gallery/data/MediaStoreSource.kt` — the scan it re-runs.

## Notes

Fix direction: split the flow — cache the scan result and re-apply covers/membership on index-only
emissions, `conflate` the scan triggers, and keep `itemCovers` out of the combine that re-scans.
Evidence is a source read.
