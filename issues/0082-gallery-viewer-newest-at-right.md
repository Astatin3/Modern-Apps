# 0082 — Fullscreen viewer put the newest item at the left edge, older items to its right

Status: fixed
Area: gallery
Commit: TBD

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

## Fix

`ViewerScreen.kt` derives `pages = items.asReversed()` (a view, no copy), resolves `startId` and the
pager's page count/current page against `pages`, and keys pager pages from it. The newest item now
lands on the last page, at the right edge; opening any item still shows that item, and swiping right
walks toward older items. Verified on device (screenshot + uiautomator item bounds), with
`:gallery:compileDevKotlin`, `:gallery:testDevUnitTest`, `:gallery:lint` and
`:gallery:checkDevAarMetadata`.
