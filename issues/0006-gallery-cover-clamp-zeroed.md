# 0006 — Cover choice zeroed for items with unknown duration

Status: fixed
Area: gallery
Commit: 53fa47e09

## Symptom

"Set as cover" on a motion photo whose duration was not yet known stored 0 ms; after a restart the
chosen cover was gone even though the app said it saved it.

## Expected

The chosen position survives a restart (Room) or a rescan (sidecar).

## Actual

`coverMs(item, sidecar, db)` clamped into `0..(item.durationMs ?: 0)`, so an unknown duration
clamped every choice to 0. The DB fallback therefore never held a non-zero cover.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/domain/CoverPolicy.kt` (pre-fix clamp).
- `gallery/src/test/java/dev/astatin3/ma/gallery/CoverPolicyTest.kt` case
  "unknown duration keeps the choice".

## Fix

The clamp only applies when the duration is known; bursts keep using `clampCover` with the frame
count (their cover is an index, never a time). `SidecarStore.writeCover(item, cover)` now picks the
right sidecar name (`<base>.json` for structured motion, `meta.json` for SAF bursts) instead of
naming it after the clip.

Verified: `:gallery:testDevUnitTest` 28/28 including the new CoverPolicy cases.
