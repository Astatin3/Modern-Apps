# AGENTS.md — gallery/ (':gallery')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `gallery/` + allowed shared modules. Do not root-scan.

_Install: ./install gallery (dev by default)._
- Gradle: :gallery / dir: gallery/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:image, :library:log, media3 exoplayer + ui-compose-material3, exifinterface
- Metadata: metadata_data/gallery.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** An offline gallery for the user's own photos and videos, with motion photos and bursts kept as single items and optional sidecar metadata written next to the files.
**Key features:**
- Library, folder and search tabs over local media, with All/Months/Years grouping
- Filesystem folders plus manual user folders (create, rename, delete, add/remove items)
- Structured motion photos (`.mp4` + `.json`) and burst folders read as one item, with classic XMP motion photos still supported
- Full-screen pager viewer with muted motion-photo autoplay, long-press replay with audio, zoom, and iOS-style chrome (info, share, favorite, delete)
- Key-frame scrubber bottom sheet for motion clips and bursts: pick a cover frame or save one to `DCIM/Gallery frames/`
- Sidecar metadata follows the `mgal` v1 layout in [FORMAT.md](FORMAT.md); writes happen only where the app has write access to the folder
- No network permission at all
**Architecture / data-flow:** `MainActivity` → `Navigation` (`Route.Gallery` plus detail/dialog leaves) → `ui/GalleryTabsScreen` (tab state + `AppScaffold`) → `ui/LibraryScreen` / `ui/FoldersScreen` / `ui/SearchScreen`. `Navigation` owns `RootsRepository.snapshots`, `GalleryPrefs.grouping`/`favorites` and the user-folder repository calls; the tab screens are stateless and take snapshot data plus callbacks. Folder detail screens own their `AppScaffold`; dialogs are `DialogPage` routes with composables under `ui/dialogs/`. Item taps open `Route.Viewer(scope, startId)`, which resolves its item list from the snapshot (or `userFolderItems` for user-folder scopes) and runs the pager under `FullscreenPage()`. Viewer-local actions live in `ViewerActions`; the motion scrubber is page-local sub-state, not a route.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/GalleryTabsScreen.kt` → `ui/LibraryScreen.kt`.
**Gotchas:**
- Tabs are internal `GalleryTab` state, not nav routes. `Route` leaves are `FolderDetail`, `UserFolderDetail`, `PickItems`, `CreateFolder`, `RenameFolder`, `DeleteFolder`, `RemoveItem`, `Viewer`, `ItemInfo`, `DeleteItem`; each needs a matching `@Preview` capture (`RouteScreenshotCoverage`)
- Previews cannot decode MediaStore ids, so every screen takes a `thumbnail` slot, and `ViewerScreen`/`ViewerPage` take a preview-only `painterOverride: Painter?`; production passes null. The previews use deterministic painters instead of real media
- The motion scrubber sheet is gated by viewer-local state, so `MotionScrubberSheet` carries the `// DIALOG LOCAL EXCEPTION` marker and `docs/structure/exceptions.tsv` stays in sync
- Classic XMP motion probing reads `ExifInterface.TAG_XMP` and slices the trailer on `Dispatchers.IO`; any probe failure silently leaves the still. Structured motion plays its existing `.mp4`
- Cover writes go sidecar-first via `SidecarStore.writeCover`; only when no writable tree exists does `ViewerActions` fall back to `ItemCoverEntity` and say the choice is app-only. Burst covers are frame indices (`clampCover`), never `domain.coverMs`
- Previews are numbered with two digits (`Preview01Gallery` … `Preview14MotionScrubber`) because the metadata collector sorts rendered file names, so unpadded `Preview10…` would sort before `Preview1…`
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
- dev/astatin3/ma/gallery/data/GalleryPrefs.kt — single preferences owner (SAF trees, grid density, grouping, favorites)
- dev/astatin3/ma/gallery/data/GalleryDatabase.kt — Room v1 entities + migrations companion
- dev/astatin3/ma/gallery/data/GalleryDao.kt — user folders, entries, item covers
- dev/astatin3/ma/gallery/data/GalleryRepository.kt — the one `RoomRepository` owner
- dev/astatin3/ma/gallery/data/MediaStoreSource.kt — flat stills/videos + burst folders
- dev/astatin3/ma/gallery/data/SidecarStore.kt — SAF sidecar reads and patched cover writes
- dev/astatin3/ma/gallery/data/RootsRepository.kt — snapshot flow (MediaStore + metadata-only SAF walk) plus user-folder summaries and membership items
- dev/astatin3/ma/gallery/data/FrameExporter.kt — publishes a scrubbed frame to `DCIM/Gallery frames/` via `MediaStore` `IS_PENDING`
### platform/ — Android-backed media plumbing
- dev/astatin3/ma/gallery/platform/MotionPhotoProbe.kt — classic XMP clip probe + trailer extraction into `cacheDir/motion/`
- dev/astatin3/ma/gallery/platform/MotionClipPlayer.kt — media3 player surface, muted autoplay and long-press audio replay
- dev/astatin3/ma/gallery/platform/BurstFrames.kt — ordered frame URIs for MediaStore and SAF bursts
- dev/astatin3/ma/gallery/platform/FrameExtract.kt — off-main duration/frame/thumbnail reads
- dev/astatin3/ma/gallery/platform/ItemUris.kt — item id → content URI + MIME type
- dev/astatin3/ma/gallery/platform/ItemDeleter.kt — MediaStore delete-request URIs vs direct SAF document deletion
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
- dev/astatin3/ma/gallery/ui/ViewerScreen.kt — pager host, settled-page motion/burst resolution, chrome and scrubber state
- dev/astatin3/ma/gallery/ui/ViewerPage.kt — one page: still/model painter seam, zoom, LIVE/duration pills, clip playback
- dev/astatin3/ma/gallery/ui/ViewerChrome.kt — overlay back/date/overflow and share/favorite/info/delete bars
- dev/astatin3/ma/gallery/ui/MotionScrubberSheet.kt — filmstrip, slider, set-cover/save-frame actions
- dev/astatin3/ma/gallery/ui/dialogs/ — create/rename/delete folder, remove-item, item-info and delete-item dialogs
### Screenshot previews
- gallery/src/screenshotTest/kotlin/dev/astatin3/ma/gallery/ui/GalleryMetadataPreviews.kt — `1-gallery` … `14-motion-scrubber` captures

## Verify (this module only)
```
./gradlew :gallery:compileDevKotlin
./gradlew :gallery:lint
./gradlew :gallery:testDevUnitTest
./gradlew checkMetadata
```
`checkMetadata` is a root task (there is no module-scoped one); it validates every app's
store listing and also reports the pre-existing `news.md` / `watch.md` problems.
