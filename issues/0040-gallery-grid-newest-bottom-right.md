# 0040 — Library grid starts at the newest item in the top-left

Status: fixed
Area: gallery
Commit: 1d88ae3ba

## Symptom

The library grid fills from the top-left with the newest item, so the newest photo is at the top and
the grid opens scrolled to it. The user wants the timeline to read like a conversation: oldest first,
newest at the bottom-right corner.

## Expected

The grid lays items out oldest → newest (left-to-right, top-to-bottom), so the newest item is the
last cell at the bottom-right, and the grid opens scrolled to the bottom so the newest item is the
one on screen.

## Actual

`domain/LibraryGrouping.kt` `sections()` sorts items `sortedByDescending { it.dateTakenMs }` and the
sections `sortedByDescending { it.key }`; `ui/LibraryScreen.kt` renders them as-is with no initial
scroll, so the newest item is the first cell and the grid opens at the top.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/domain/LibraryGrouping.kt:29-32` — descending sort.
- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/LibraryScreen.kt:60-96` — `LazyVerticalGrid` with
  no `rememberLazyGridState` and no initial scroll.
- Device (5T, 2026-12-15): `Today` header at the top, `VID_20261215_174033_412.mp4` in the
  top-left tile.

## Fix

`sections()` sorts the day/month/year sections and the items inside each one ascending, so the last
cell of the grid is the newest item. `LibraryScreen` scrolls to that cell on first layout and
re-anchors there on every growth of the timeline (the scan delivers items in waves) until the user
drags the grid; after a drag the user's position is kept, and changing grouping re-pins to the
newest.

Verified: `:gallery:testDevUnitTest` (`LibraryGroupingTest`) and `:gallery:lint` green; on the test
device the library opens on the `Today` header with the newest clips at the bottom right, including
after the partial snapshot is replaced by the full scan.
