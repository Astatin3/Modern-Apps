# 0013 — Viewer crashed on a cold ACTION_VIEW and passed bare ids to the image loader

Status: fixed
Area: gallery
Commit: 62e089ef8

## Symptom

Opening the gallery through `ACTION_VIEW` (camera preview, file manager) crashed immediately with the
share sheet never appearing; any viewer page also rendered no image.

## Expected

The tapped photo opens full screen.

## Actual

1. `java.lang.IndexOutOfBoundsException: Empty list doesn't contain element at index 0` at
   `ui/ViewerScreen.kt:122`, thrown while the first snapshot was still loading: `HorizontalPager`'s
   `NearestRangeKeyIndexMap` evaluated `key = { page -> items[page].id }` against an empty list.
2. `ViewerPage.stillModel` received `pageItem.id` (a bare MediaStore row id) for every non-burst page,
   which `library:image` cannot resolve — the same defect fixed for grid tiles in 0001.

## Evidence

- Device logcat (`FATAL EXCEPTION: main`, PID of `dev.astatin3.ma.gallery`) with the stack through
  `LazyLayoutKeyIndexMap`.
- `ui/ViewerScreen.kt` pager setup and `ViewerPage(stillModel = pageItem.id)`.

## Fix

- `ViewerScreen` returns an opaque black `Box` while `items` is empty, so the pager is never composed
  against an empty list (the auto-back effect for a ready-but-empty list stays above it).
- Pager key is `items.getOrNull(page)?.id ?: page`.
- Still model resolves through `ItemUris.contentUri(pageItem)` (bursts: current frame from
  `BurstFrames`) instead of the bare id.

Verified on the Pixel 8a: `ACTION_VIEW` for a DCIM photo opens the photo full screen, no crash
(user-confirmed); `./gradlew :gallery:compileDevKotlin :gallery:testDevUnitTest` exit 0.
