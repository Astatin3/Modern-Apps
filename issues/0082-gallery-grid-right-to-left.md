# 0082 — Gallery media grids filled left-to-right instead of right-to-left

Status: fixed
Area: gallery
Commit: 46768e6dfc

## Symptom

The Library, folder detail, search results and item-picker grids placed the first item of a row at
the left, so the oldest item sat top-left and the newest item sat bottom-right.

## Expected

Media grids fill right-to-left: the first item of a row sits at the right, the next to its left, so
the oldest-first timeline reads right-to-left and the newest item is bottom-left. Cell content
(duration/LIVE pills, checkboxes, labels, section headers and the grouping control) stays
left-to-right.

## Actual

Every grid used a plain `LazyVerticalGrid`, which placed columns left-to-right.

## Repro

Cold-start Gallery on a device with several items in the newest section and inspect the cell bounds
with `uiautomator dump`; the newest item was at the right edge.

## Evidence

- `LibraryScreen.kt`, `FolderDetailScreen.kt`, `SearchScreen.kt`, `PickItemsScreen.kt` all built a
  `LazyVerticalGrid` without a layout-direction override.
- `LazyGridMeasuredItem.position()` mirrors vertical-grid columns when
  `layoutDirection == LayoutDirection.Rtl` (`x = crossAxisSize - offset - itemWidth`).
- After the change, `uiautomator dump` on device showed the oldest item of the "Today" section at
  `[721,1662][1077,2018]`, the middle item at `[362,1662][718,2018]` and the newest at
  `[3,1662][359,2018]`; section header text still starts at x=12, and tapping the newest cell opened
  its viewer.

## Fix

New `ui/RtlMediaGrid.kt` wraps `LazyVerticalGrid` in
`CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl)` and exposes
`LtrContent` to keep each item's content left-to-right; all four grids use it. `LibraryScreen`'s
open-at-newest scroll is unchanged (last cell is still the newest, now bottom-left).
`gallery/AGENTS.md` updated and `:gallery:metadata` previews regenerated. Verified with
`:gallery:compileDevKotlin`, `:gallery:testDevUnitTest`, `:gallery:lint`,
`:gallery:checkDevAarMetadata` and the device dump above.
