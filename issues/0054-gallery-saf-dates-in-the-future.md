# 0054 — SAF motion clips and bursts are dated ~1000x in the future

Status: open
Area: gallery
Commit: —

## Symptom

Motion clips and bursts found through a SAF tree (a folder added as a library source) sort to the
top of the timeline as if taken in the year ~58000, above every real photo, with a bogus year shown
in the viewer.

## Expected

Their `dateTakenMs` is the document's last-modified time in milliseconds, like every other item.

## Actual

`DocumentsContract.Document.COLUMN_LAST_MODIFIED` is already milliseconds since the epoch, but the
SAF row is built as `cursor.getLong(modifiedColumn) * MILLIS_PER_SECOND`, so every SAF item's
timestamp is 1000x too large; the motion/burst grouping then takes `maxOf { lastModifiedMs }` and
the timeline sorts by it.

## Repro

1. Add a folder containing a motion clip (or burst) as a library source via SAF.
2. Open the Library: the clip/burst sits above everything, with an impossible date.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/data/RootsRepository.kt` —
  `lastModifiedMs = cursor.getLong(modifiedColumn) * MILLIS_PER_SECOND` for
  `COLUMN_LAST_MODIFIED`, consumed as `dateTakenMs` for `Kind.MOTION` and `Kind.BURST`.
- `MILLIS_PER_SECOND` is `1000L` in the same file.
