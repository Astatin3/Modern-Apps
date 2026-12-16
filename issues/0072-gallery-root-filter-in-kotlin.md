# 0072 — The library query materialised every image and video, then filtered roots in Kotlin

Status: fixed
Area: gallery
Commit: f5bccb323

## Symptom

Library scans read far more MediaStore rows than the library shows, and the provider built an
ordering that the code then discarded.

## Expected

The provider returns only the watched roots, in whatever order is cheapest; the code sorts once.

## Actual

`selection` was `MEDIA_TYPE IN (?, ?)` only, and `rowItem` dropped rows outside the roots in Kotlin
after the cursor had already materialised them. The query also asked for
`DATE_TAKEN DESC`, which `foldBursts` and `RootsRepository` both re-sorted afterwards.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/data/MediaStoreSource.kt` — the old selection and
  the Kotlin `underAnyRoot` filter.
- Measured on the OnePlus 5T: 539 image/video rows in `VOLUME_EXTERNAL` against 208 under `DCIM/`
  (the default root), using the same predicate through `content query`.

## Fix

The selection is now `MEDIA_TYPE IN (?, ?) AND (RELATIVE_PATH = ? OR RELATIVE_PATH LIKE ? ESCAPE
'\')` per root with the root escaped (`escapeLike`), and the provider order is `null`. `underAnyRoot`
still gates every row, so the SQL and Kotlin semantics agree; an empty root set short-circuits to an
empty list.
