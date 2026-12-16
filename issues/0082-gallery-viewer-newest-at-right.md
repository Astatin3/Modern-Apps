# 0082 — Fullscreen viewer put the newest item at the left edge, older items to its right

Status: fixed
Area: gallery
Commit: 6aa6b249ce

## Symptom

Opening the fullscreen image/video viewer showed the newest media at the left edge of the pager;
reaching older items meant swiping to the right.

## Expected

The most recent item sits at the very right edge of the pager, and the older items are reached by
moving left (swiping right), so the viewer's spatial order matches a right-to-left timeline.

## Actual

`items` reaches `ViewerScreen` newest first and was passed straight to `HorizontalPager`, which
lays page 0 at the left.

## Repro

Open the newest photo or video in the viewer on a device, then swipe horizontally; the page to the
right is older than the current item, and the newest item is the leftmost page.

## Evidence

- `Navigation.kt`'s viewer entry passes `nav.snapshot.items`, which `RootsRepository.kt` builds with
  `sortedByDescending { it.dateTakenMs }` (`snapshots`, `userFolderItems`, folder entries).
- `ViewerScreen.kt` previously used `items.indexOfFirst { it.id == startId }` and
  `pageCount = { items.size }`, so page 0 was the newest item at the pager's left edge.
- Compose `HorizontalPager` places page 0 at the left edge in LTR and increments to the right.
- Device run after the fix (OnePlus 5T, Android 15): opening the newest item
  `VID_20261216_101157_633.mp4` (12/16/26 10:11) and swiping right showed the older
  `VID_20261216_092900_831.mp4` (12/16/26 09:29); swiping left from the newest stayed on the
  newest item (no page past the right edge).

## Fix

`ViewerScreen.kt` derives `pages = items.asReversed()` (a view, no copy), resolves `startId` and the
pager's page count/current page against `pages`, and keys pager pages from it. The newest item now
lands on the last page, at the right edge; opening any item still shows that item, and swiping right
walks toward older items. Verified on device (screenshot + uiautomator item bounds), with
`:gallery:compileDevKotlin`, `:gallery:testDevUnitTest`, `:gallery:lint` and
`:gallery:checkDevAarMetadata`.
