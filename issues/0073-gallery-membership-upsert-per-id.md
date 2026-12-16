# 0073 — Adding photos to a folder wrote one Room row per photo, re-emitting the snapshot each time

Status: fixed
Area: gallery
Commit: f5bccb323

## Symptom

Adding a large selection to a user folder queued one database invalidation per photo, and every
emission re-ran discovery (issue 0070).

## Expected

One transaction for the whole selection.

## Actual

`GalleryRepository.addToFolder` looped `ids.distinct()` and awaited `upsertEntry` per id.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/data/GalleryRepository.kt` — the loop.
- `gallery/src/main/java/dev/astatin3/ma/gallery/data/GalleryDao.kt` — the single-row `@Upsert`.

## Fix

`GalleryDao.upsertEntries(List<UserFolderEntryEntity>)` (one Room transaction, one invalidation) is
called once with the deduplicated list. `GalleryRepositoryUserFolderTest` exercises the round trip
against a real in-memory database, including the duplicate id in its input.
