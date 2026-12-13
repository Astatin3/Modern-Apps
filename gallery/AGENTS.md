# AGENTS.md — gallery/ (':gallery')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `gallery/` + allowed shared modules. Do not root-scan.

_Install: ./install gallery (dev by default)._
- Gradle: :gallery / dir: gallery/
- Package roots present: ui, data, domain
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:image, :library:log, media3 exoplayer + ui-compose-material3
- Metadata: metadata_data/gallery.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** An offline gallery for the user's own photos and videos, with motion photos and bursts kept as single items and optional sidecar metadata written next to the files.
**Key features:**
- Library, folder and search tabs over local media, with All/Months/Years grouping
- Filesystem folders plus manual user folders (create, rename, delete, add/remove items)
- Structured motion photos (`.mp4` + `.json`) and burst folders read as one item, with classic XMP motion photos still supported
- Sidecar metadata follows the `mgal` v1 layout in [FORMAT.md](FORMAT.md); writes happen only where the app has write access to the folder
- No network permission at all
**Architecture / data-flow:** `MainActivity` → `Navigation` (`Route.Gallery` plus detail/dialog leaves) → `ui/GalleryTabsScreen` (tab state + `AppScaffold`) → `ui/LibraryScreen` / `ui/FoldersScreen` / `ui/SearchScreen`. `Navigation` owns `RootsRepository.snapshots`, `GalleryPrefs.grouping` and the user-folder repository calls; the tab screens are stateless and take snapshot data plus callbacks. Folder detail screens own their `AppScaffold`; dialogs are `DialogPage` routes with composables under `ui/dialogs/`.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/GalleryTabsScreen.kt` → `ui/LibraryScreen.kt`.
**Gotchas:**
- Tabs are internal `GalleryTab` state, not nav routes. `Route` leaves are `FolderDetail`, `UserFolderDetail`, `PickItems`, `CreateFolder`, `RenameFolder`, `DeleteFolder`, `RemoveItem`; each needs a matching `@Preview` capture (`RouteScreenshotCoverage`)
- Previews cannot decode MediaStore ids, so every screen takes a `thumbnail` slot; the previews pass a deterministic gradient instead of `MediaThumbnail`
- `FORMAT.md` is the authoritative on-disk format spec (`mgal` v1); check it before adding media parsing
- The manifest removes `INTERNET` / `ACCESS_NETWORK_STATE` that `:library:image` / `:library:network` merge in — do not re-add them
- Search goes through the scaffold's `search = ScaffoldSearch(...)` on the Search tab; never a standalone search field
- User-folder membership lives in `UserFolderEntryEntity`; `RootsRepository` joins it with the discovered snapshot (`userFolders` on `GallerySnapshot`, `userFolderItems(id)`)

## Key files
### Root — entry + navigation
- dev/astatin3/ma/gallery/MainActivity.kt
- dev/astatin3/ma/gallery/Route.kt
- dev/astatin3/ma/gallery/Navigation.kt
### data/ — discovery, sidecars, Room index
- dev/astatin3/ma/gallery/data/GalleryPrefs.kt — single preferences owner (SAF trees, grid density, grouping)
- dev/astatin3/ma/gallery/data/GalleryDatabase.kt — Room v1 entities + migrations companion
- dev/astatin3/ma/gallery/data/GalleryDao.kt — user folders, entries, item covers
- dev/astatin3/ma/gallery/data/GalleryRepository.kt — the one `RoomRepository` owner
- dev/astatin3/ma/gallery/data/MediaStoreSource.kt — flat stills/videos + burst folders
- dev/astatin3/ma/gallery/data/SidecarStore.kt — SAF sidecar reads and patched cover writes
- dev/astatin3/ma/gallery/data/RootsRepository.kt — snapshot flow (MediaStore + metadata-only SAF walk) plus user-folder summaries and membership items
### domain/ — pure Kotlin
- dev/astatin3/ma/gallery/domain/GalleryItem.kt — item model + `Kind`
- dev/astatin3/ma/gallery/domain/ClipOffset.kt — trailer-length clip start
- dev/astatin3/ma/gallery/domain/BurstNaming.kt — frame names, contiguity, clamp
- dev/astatin3/ma/gallery/domain/MotionSidecar.kt — `mgal.motion` parse/patch
- dev/astatin3/ma/gallery/domain/BurstSidecar.kt — `mgal.burst` parse/patch
- dev/astatin3/ma/gallery/domain/LibraryGrouping.kt — day/month/year sections
- dev/astatin3/ma/gallery/domain/CoverPolicy.kt — cover priority + clamp
### ui/ — tab shell, grids, folders and dialogs
- dev/astatin3/ma/gallery/ui/GalleryTabsScreen.kt — tab state, title/search/FAB/bottom bar, content switch
- dev/astatin3/ma/gallery/ui/LibraryScreen.kt — grouped three-column grid + All/Months/Years control
- dev/astatin3/ma/gallery/ui/LibrarySectionHeader.kt — day/month/year headings (Today/Yesterday)
- dev/astatin3/ma/gallery/ui/MediaGridCell.kt — square cell, duration/LIVE pills, picker checkbox
- dev/astatin3/ma/gallery/ui/MediaThumbnail.kt — default `AsyncImage` cover
- dev/astatin3/ma/gallery/ui/FoldersScreen.kt — filesystem rows + My folders section
- dev/astatin3/ma/gallery/ui/FolderRow.kt — cover mosaic, count, long-press menu
- dev/astatin3/ma/gallery/ui/FolderDetailScreen.kt — day-grouped folder items, optional add/remove
- dev/astatin3/ma/gallery/ui/PickItemsScreen.kt — checkbox picker over the library
- dev/astatin3/ma/gallery/ui/SearchScreen.kt — name/folder/date search results
- dev/astatin3/ma/gallery/ui/dialogs/ — create/rename/delete folder and remove-item dialogs
### Screenshot previews
- gallery/src/screenshotTest/kotlin/dev/astatin3/ma/gallery/ui/GalleryMetadataPreviews.kt — `1-gallery` … `10-search` captures

## Verify (this module only)
```
./gradlew :gallery:compileDevKotlin
./gradlew :gallery:lint
./gradlew :gallery:testDevUnitTest
./gradlew checkMetadata
```
`checkMetadata` is a root task (there is no module-scoped one); it validates every app's
store listing and also reports the pre-existing `news.md` / `watch.md` problems.
