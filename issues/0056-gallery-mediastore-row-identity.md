# 0056 — MediaStore queries ignore pending/trashed rows, and bursts are identified by folder path

Status: open
Area: gallery
Commit: —

## Symptom

Two shape problems with how the library reads MediaStore:

1. Half-written captures (`IS_PENDING`) and items sitting in the trash show up in the library and
   can be opened as broken media.
2. A burst's identity is derived from its folder path only, so two volumes (internal storage and an
   SD card) with the same relative folder (e.g. `DCIM/Camera`) fold into one burst id and one of
   them disappears from the library.

## Expected

Library queries return only visible, completed rows (`IS_PENDING = 0`, `IS_TRASHED = 0`), and a
burst's identity includes the volume so identical relative paths on two volumes stay distinct.

## Actual

- `MediaStoreSource`'s selection is just `MEDIA_TYPE IN (?, ?)`.
- `foldBursts` groups stills by `folderPath` and keys the burst as `BURST_BURST_PREFIX +
  folderPath` (no volume/bucket qualifier).

## Repro

1. Start a capture and open the library while the row is still pending (or trash an item in the
   Files app and open the library): the pending/trashed item is listed.
2. Put a `DCIM/Camera` folder with burst frames on both internal storage and an SD card: the two
   bursts collapse to one entry.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/data/MediaStoreSource.kt` — the selection
  (`media_type IN (?, ?)`) and `foldBursts` (`id = "$MEDIA_BURST_PREFIX$folderPath"`).
