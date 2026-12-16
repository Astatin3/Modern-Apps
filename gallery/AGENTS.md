# AGENTS.md — gallery/ (':gallery')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `gallery/` + allowed shared modules. Do not root-scan.

_Install: ./install gallery (dev by default)._
- Gradle: :gallery / dir: gallery/
- Package roots present: ui, data, domain, platform, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt, intents/ViewMediaIntent.kt
- Deps: :library:room, :library:image, :library:log, media3 exoplayer + ui-compose-material3, exifinterface
- Metadata: metadata_data/gallery.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** An offline gallery for the user's own photos and videos, with motion photos and bursts kept as single items and optional sidecar metadata written next to the files.
**Key features:**
- Library, folder and search tabs over local media, with All/Months/Years grouping; every media grid fills right-to-left (the first cell of a row at the right, the next to its left) with oldest first, so the newest item sits bottom-left and the grid opens already scrolled there
- Filesystem folders, SAF source folders granted through a system folder picker, and manual user folders (create, rename, delete, add/remove items)
- Structured motion photos (`.mp4` + `.json`) and burst folders read as one item, with classic XMP motion photos still supported
- Full-screen pager viewer with zoom and iOS-style chrome (info, share, favorite, delete); motion photos show their still with a LIVE pill and never play in the viewer — a clip-file motion photo paints its own key frame instead of a still
- Frame scrubber bottom sheet for bursts: pick a cover frame or save one to `DCIM/Gallery frames/`
- Lossless video editor for videos (viewer overflow → Edit): quarter-turn rotation and a trim range, saved as a new MP4 in `DCIM/Gallery edits/`; neither tool re-encodes
- Motion key-frame sheet is one timeline slider over the clip: the frame at the slider's position previews above it and becomes the edit's still when the drag ends (or the sheet is closed). A frame decode costs a few hundred milliseconds, so the sheet prefetches an eight-frame sample strip when it opens and a drag repaints from it (a cache read); the exact frame at the thumb replaces the sample once the thumb rests, and a clip short enough for the strip to be denser than one video frame needs no extra decode. The camera already picked the clip's sharpest frame at capture, so the editor opens on it (`GalleryItem.keyFrameMs`, carried in the poster box) and no frame scoring happens in the gallery
- Non-destructive editor on every still and motion photo (viewer overflow → Edit): free-aspect crop, rotate, horizontal flip and brightness/contrast/saturation, saved as a new JPEG in `DCIM/Gallery edits/`; motion photos — classic XMP stills and clip-file takes alike — can pick a key frame from the clip in the editor, and saving always writes a regular photo
- Open-with handling for images and videos: `ACTION_VIEW` intents open the requested item in the viewer as the stack root, so Back returns to the calling app
- Sidecar metadata follows the `mgal` v1 layout in [FORMAT.md](FORMAT.md); writes happen only where the app has write access to the folder
- No network permission at all
**Architecture / data-flow:** `MainActivity` → `Navigation` (`Route.Gallery` plus detail/dialog leaves) → `ui/GalleryTabsScreen` (tab state + `AppScaffold`) → `ui/LibraryScreen` / `ui/FoldersScreen` / `ui/SearchScreen`. `Navigation` owns `RootsRepository.snapshots`, `GalleryPrefs.grouping`/`favorites`, the SAF grant set (`SourceGrants` plus the folder picker) and the user-folder repository calls; the tab screens are stateless and take snapshot data plus callbacks. `RootsRepository` combines MediaStore with a metadata-only SAF walk into one `GallerySnapshot` of folders, items and user folders, and applies the resolved cover to every item. `MediaStoreSource` prunes the query to the watched roots in SQL (`RELATIVE_PATH = ? OR RELATIVE_PATH LIKE ? ESCAPE '\'`) and leaves the sort to `foldBursts`, so unrelated provider rows (screenshots, downloads, chat images) are never materialised and the provider builds no second ordering; `underAnyRoot` still gates every row. Folder detail screens own their `AppScaffold`; dialogs are `DialogPage` routes with composables under `ui/dialogs/`. Item taps open `Route.Viewer(scope, startId)`, which resolves its item list from the snapshot (or `userFolderItems` for user-folder scopes) and runs the pager under `FullscreenPage()`. Viewer-local actions live in `ViewerActions`; the motion scrubber is page-local sub-state, not a route.
**Routes:** `Gallery` (shell; tabs are internal state) and `FolderDetail(path)`, `UserFolderDetail(id)`, `PickItems(folderId)`, `CreateFolder`, `RenameFolder(id)`, `DeleteFolder(id)`, `RemoveItem(folderId, itemId)`, `Viewer(scope, startId)`, `Editor(itemId)`, `ItemInfo(id)`, `DeleteItem(id)`. Viewer `scope` is `all`, `folder:<path>` or `user:<id>` and resolves the same list for the pager and for delete.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/GalleryTabsScreen.kt` → `ui/LibraryScreen.kt`. `MainActivity` validates incoming `ACTION_VIEW` intents into a `ViewMediaRequest` (`intents/ViewMediaIntent.kt`), re-parses them in `onNewIntent`, and passes that state to `Navigation`.
**Gotchas:**
- Tabs are internal `GalleryTab` state, not nav routes; every `Route` leaf needs a matching `@Preview` capture (`RouteScreenshotCoverage`)
- `ViewMediaIntent.from` accepts only `ACTION_VIEW` with a `content`/`file` URI that is an image or video (or has no type); `mediaId` comes from numeric segments on `content://media/...`, otherwise the decoded last path segment matches item names once the snapshot loads. A VIEW launch resets the stack to `Viewer("all", id)` as the root (no `Gallery` beneath), so an id absent from the loaded snapshot stays on Gallery and the `"all"` viewer waits for the first snapshot (`isReady = !nav.isRefreshing`) rather than flashing empty
- Previews cannot decode MediaStore ids, so every screen takes a `thumbnail` slot, and `ViewerScreen`/`ViewerPage` take a preview-only `painterOverride: Painter?`; production passes null. The previews use deterministic painters instead of real media
- The photo editor keeps the source untouched: `EditorScreen` previews a downscaled `ImageDecoder` decode (EXIF orientation applied) and saves a fresh full-resolution JPEG through `EditExporter`. Rotation/flip/colour re-render off the main thread on every change, but the crop is only a source-rectangle draw, so the crop rectangle is expressed in the rotated/flipped image and changing it never re-encodes. `EditorScreen` also takes the preview-only `painterOverride` seam for `RouteScreenshotCoverage`
- MediaStore item URIs use the row's typed collection (`content://media/external/images/media/<id>` / `.../video/media/<id>`, built by `ItemUris.contentUri` and `BurstFrames.mediaStoreFrames`); the generic `.../file/<id>` collection is rejected by `MediaStore.createDeleteRequest` on Android 15 with `IllegalArgumentException: All requested items must be Media items` — never build delete URIs from `MediaStore.Files`
- The burst frame-scrubber sheet is gated by viewer-local state, so `MotionScrubberSheet` carries the `// DIALOG LOCAL EXCEPTION` marker and `docs/structure/exceptions.tsv` stays in sync
- A clip-file motion photo is an ordinary MP4 tagged by the camera in its trailing poster box (`MotionClipTag.poster`, `Dispatchers.IO`): `MediaStoreSource` classifies a tagged video row as `Kind.MOTION` with no duration, so it gets no player and no duration pill, and takes the box's key-frame time as the item's `keyFrameMs`. The tag is the only signal — the file name and MIME say "video". The tail read is the row scan's only file IO, so its answer is cached per `(id, size, modified)` in a bounded `LruCache` (`MediaStoreSource.motionTag`): a rescan of an unchanged library opens no files.
- Classic XMP motion probing reads `ExifInterface.TAG_XMP` and slices the trailer on `Dispatchers.IO`; any probe failure silently leaves the still. It must not rely on `MediaStore.setRequireOriginal`: the rewritten `?requireOriginal=1` stream throws without `ACCESS_MEDIA_LOCATION`, so the probe picks whichever of the original/plain URI actually opens (the redacted stream still carries the XMP packet and the trailer). Classic motion is `Kind.STILL` until the probe succeeds, so a LIVE pill appears only after a successful probe, never from the file extension. Structured motion is labelled from `Kind.MOTION`. The viewer never plays a motion clip; playback is reserved for `Kind.VIDEO`
- A video page paints its cover underneath `VideoClipPlayer`: a tap toggles playback (restarting from the end), and dragging the seek bar pauses, seeks live with `SeekParameters.CLOSEST_SYNC` (throttled to ~70 ms, skipped for sub-frame moves, and revealing the surface on the first scrub even before playback), then restores `SeekParameters.EXACT`, commits the final position and resumes playback if it was playing. Controls stay up while paused and for 3 s after playback starts or any touch, hiding again while playing; the elapsed label shows the thumb position during a drag, and `ViewerPage`'s duration pill paints only while playing with the controls hidden
- Motion editing uses the clip only for the key-frame picker: `EditorScreen` resolves a `MotionClip` for both kinds — a classic XMP still through `MotionPhotoProbe`, a `Kind.MOTION` clip through `MotionClipTag.clip` — because `Route.Editor` stays a plain item id. A picked key frame becomes the edit's source and makes the edit non-identity even with no other adjustment; a clip-file motion photo starts from its resolved cover (the camera's key frame, or the user's own pick) and can always be saved, and saving writes a plain JPEG through `EditExporter.save` like any other still — the clip is never appended, so an edited motion photo is a regular photo; the source file is never rewritten
- Covers resolve sidecar > Room > the camera's key frame from the poster box (`GalleryItem.keyFrameMs`) > 0 (`domain.coverMs` for motion, `clampCover` for bursts); `RootsRepository` applies the choice to every snapshot, so a Room fallback survives restart. `SidecarStore.writeCover` patches `<base>.json` for structured motion and `meta.json` for a SAF burst; classic XMP stills, MediaStore-folded bursts and folders without a writable SAF tree keep the choice in `ItemCoverEntity` (Room) and the messenger names the reason. A burst cover is a frame index, never `domain.coverMs`
- A video/motion tile asks the loader for a **frame**: `MediaThumbnail` builds an `ImageRequest` with `videoFrameMillis` (the item's cover, first frame by default). A bare content URI for a video made the image decoder refuse it and the loader read the whole file into memory — a 1.07 GB take OOM'd the 268 MB heap (#0023); with the frame request the tile paints and the grid stops allocating per scroll. A first-frame request reads the video's own trailing poster box before decoding, but only when that poster is at least as large as the request box (it is capped at 640 px, so a fullscreen page decodes the real frame through `MediaMetadataRetriever` instead of upscaling it); when the file has none and the app can open it RW, the decoder appends the decoded frame so later reads need no retriever. `ViewerPage` requests its poster with `Size.Original` (capped at the loader's 2048 px frame edge) rather than relying on layout-derived sizes, which could be the grid tile's.
- The editor's crop overlay reads the *down* position to pick a corner and reads `positionChange()` before `consume()` — `detectDragGestures` reports the post-slop position (tens of pixels off the handle the user aimed at) and a consumed change reports a zero delta, so either mistake silently turns the drag into a no-op. Its side margin (`EDGE_INSET`) keeps the handles out of the system back-gesture strip, which steals edge drags in gesture navigation.
- Filmstrip thumbnails decode on `Dispatchers.IO` and stay in one per-item cache capped at `MotionScrubberSheet.THUMB_COUNT` (16); deleting a burst removes the directory's frames and `meta.json`, a MediaStore item goes through `createDeleteRequest`, and a user-folder viewer only drops membership
- Previews are numbered with two digits (`Preview01Gallery` … `Preview14MotionScrubber`) because the metadata collector sorts rendered file names, so unpadded `Preview10…` would sort before `Preview1…`
- `FORMAT.md` is the authoritative on-disk format spec (`mgal` v1); check it before adding media parsing
- The manifest removes `INTERNET` / `ACCESS_NETWORK_STATE` that `:library:image` / `:library:network` merge in — do not re-add them
- Search goes through the scaffold's `search = ScaffoldSearch(...)` on the Search tab; never a standalone search field
- User-folder membership lives in `UserFolderEntryEntity`; `RootsRepository` joins it with the discovered snapshot (`userFolders` on `GallerySnapshot`, `userFolderItems(id)`)
- Source folders are SAF trees the user grants from the Folders tab top bar; `SourceGrants.grant` takes a persistable read+write permission and records the URI in `GalleryPrefs.treeUris`, removal releases it, and both `RootsRepository` (structured motion and burst discovery) and `SidecarStore` (sidecar writes) only see granted trees

## Key files
### Root — entry + navigation
- dev/astatin3/ma/gallery/MainActivity.kt — sole launcher, hosts `Navigation`, captures and re-parses incoming VIEW intents
- dev/astatin3/ma/gallery/Route.kt — type-safe route keys for the shell, details, viewer and dialogs
- dev/astatin3/ma/gallery/Navigation.kt — route registration, snapshot/prefs state, VIEW target resolution and root-stack opening, `ViewerActions` (cover writes and confirmed deletes)
### intents/ — validated external contracts
- dev/astatin3/ma/gallery/intents/ViewMediaIntent.kt — `ViewMediaIntent.from(intent)`: validates image/video `ACTION_VIEW` and extracts the optional MediaStore `mediaId` into `ViewMediaRequest`
### data/ — discovery, sidecars, Room index
- dev/astatin3/ma/gallery/data/GalleryPrefs.kt — single preferences owner (SAF trees, grid density, grouping, favorites)
- dev/astatin3/ma/gallery/data/SourceGrants.kt — SAF grant owner: persist/release a picked tree, decode its display name
- dev/astatin3/ma/gallery/data/GalleryDatabase.kt — Room v1 entities + migrations companion
- dev/astatin3/ma/gallery/data/GalleryDao.kt — user folders, entries, item covers
- dev/astatin3/ma/gallery/data/GalleryRepository.kt — the one `RoomRepository` owner
- dev/astatin3/ma/gallery/data/MediaStoreSource.kt — flat stills/videos + burst folders
- dev/astatin3/ma/gallery/data/SidecarStore.kt — SAF sidecar reads and patched cover writes
- dev/astatin3/ma/gallery/data/RootsRepository.kt — snapshot flow (MediaStore + metadata-only SAF walk) plus user-folder summaries and membership items
- dev/astatin3/ma/gallery/data/FrameExporter.kt — publishes a scrubbed frame to `DCIM/Gallery frames/` via `MediaStore` `IS_PENDING`
- dev/astatin3/ma/gallery/data/EditExporter.kt — publishes an edited JPEG (quality 92, plain still — never a motion photo) to `DCIM/Gallery edits/` via the same `IS_PENDING` dance
- gallery/schemas/dev.astatin3.ma.gallery.data.GalleryDatabase/1.json — exported Room v1 schema (reference; bump with the database version)
### platform/ — Android-backed media plumbing
- dev/astatin3/ma/gallery/domain/EditAdjustments.kt — edit parameters + clamping/move maths
- dev/astatin3/ma/gallery/platform/PhotoEditor.kt — rotate/flip → crop → colour pipeline
- dev/astatin3/ma/gallery/data/EditExporter.kt — JPEG copy into `DCIM/Gallery edits/`
- dev/astatin3/ma/gallery/ui/EditorScreen.kt — editor screen (crop overlay + controls)
- dev/astatin3/ma/gallery/platform/MotionPhotoProbe.kt — classic XMP clip probe + trailer extraction into `cacheDir/motion/` for the viewer LIVE label and editor key-frame picker
- dev/astatin3/ma/gallery/platform/VideoRemuxer.kt — rotate (muxer orientation hint) and trim (keyframe-aligned sample copy) without re-encoding
- dev/astatin3/ma/gallery/data/VideoEditExporter.kt — publishes a remuxed video to `DCIM/Gallery edits/` through a pending MediaStore video row
- dev/astatin3/ma/gallery/ui/VideoEditorScreen.kt — rotate/trim editor for `Kind.VIDEO` (`Route.VideoEditor`)
- dev/astatin3/ma/gallery/platform/MotionClipTag.kt — reads a video's trailing poster box once for both the camera's motion flag and the key frame it picked at capture, describes the clip for the editor's key-frame picker, and decodes the poster JPEG for the editor's first paint
- dev/astatin3/ma/gallery/platform/VideoClipPlayer.kt — video page player: poster-over surface, tap play/pause, live-scrubbing seek bar, auto-hiding controls
- dev/astatin3/ma/gallery/platform/BurstFrames.kt — ordered frame URIs for MediaStore and SAF bursts
- dev/astatin3/ma/gallery/platform/FrameExtract.kt — off-main duration/frame/thumbnail reads; keeps one retriever per clip and a preview-frame cache so a repeated position costs no decode, and prefetches the key-frame sheet's sample strip in parallel
- dev/astatin3/ma/gallery/platform/PhotoEditor.kt — rotate/flip → crop → colour-matrix edit of a decoded bitmap on `Dispatchers.Default`
- dev/astatin3/ma/gallery/platform/ItemUris.kt — item id → typed MediaStore collection content URI (images/video; a `Kind.MOTION` clip is a video row) + MIME type
- dev/astatin3/ma/gallery/platform/ItemDeleter.kt — MediaStore delete-request URIs vs direct SAF document deletion
### domain/ — pure Kotlin
- dev/astatin3/ma/gallery/domain/GalleryItem.kt — item model + `Kind`
- dev/astatin3/ma/gallery/domain/ClipOffset.kt — trailer-length clip start
- dev/astatin3/ma/gallery/domain/BurstNaming.kt — frame names, contiguity, clamp
- dev/astatin3/ma/gallery/domain/MotionSidecar.kt — `mgal.motion` parse/patch
- dev/astatin3/ma/gallery/domain/BurstSidecar.kt — `mgal.burst` parse/patch
- dev/astatin3/ma/gallery/domain/LibraryGrouping.kt — day/month/year sections
- dev/astatin3/ma/gallery/domain/CoverPolicy.kt — cover priority (sidecar > Room > discovered > camera key frame) + clamp
- dev/astatin3/ma/gallery/domain/EditAdjustments.kt — pure edit model (turns, flips, normalized crop, brightness/contrast/saturation ranges) with identity + clamping helpers
### ui/ — tab shell, grids, folders and dialogs
- dev/astatin3/ma/gallery/ui/GalleryTabsScreen.kt — tab state, title/search/FAB/bottom bar, content switch
- dev/astatin3/ma/gallery/ui/LibraryScreen.kt — grouped three-column grid, oldest first, opening scrolled to the newest (bottom-left) + All/Months/Years control
- dev/astatin3/ma/gallery/ui/RtlMediaGrid.kt — the three-column `RtlMediaGrid` all media grids use: right-to-left placement with each item's own content kept left-to-right via `LtrContent`
- dev/astatin3/ma/gallery/ui/LibrarySectionHeader.kt — day/month/year headings (Today/Yesterday)
- dev/astatin3/ma/gallery/ui/MediaGridCell.kt — square cell, duration/LIVE pills, picker checkbox
- dev/astatin3/ma/gallery/ui/MediaThumbnail.kt — default `AsyncImage` cover
- dev/astatin3/ma/gallery/ui/FoldersScreen.kt — Source folders section (remove action + empty hint), filesystem rows, My folders section
- dev/astatin3/ma/gallery/ui/FolderRow.kt — cover mosaic, count, long-press menu
- dev/astatin3/ma/gallery/ui/FolderDetailScreen.kt — day-grouped folder items, optional add/remove
- dev/astatin3/ma/gallery/ui/PickItemsScreen.kt — checkbox picker over the library
- dev/astatin3/ma/gallery/ui/SearchScreen.kt — name/folder/date search results
- dev/astatin3/ma/gallery/ui/ViewerScreen.kt — pager host, settled-page motion probe/burst frame resolution, chrome and scrubber state
- dev/astatin3/ma/gallery/ui/ViewerPage.kt — one page: still/model painter seam, zoom, LIVE/duration pills, video playback
- dev/astatin3/ma/gallery/ui/ViewerChrome.kt — overlay back/date/overflow and share/favorite/info/delete bars
- dev/astatin3/ma/gallery/ui/EditorScreen.kt — editor screen: downscaled live preview, key-frame pick, full-res JPEG save, control bar wiring
- dev/astatin3/ma/gallery/ui/EditorControls.kt — editor bottom bar (rotate/flip/adjust/crop/key-frame buttons and the three sliders)
- dev/astatin3/ma/gallery/ui/EditorFrameSheet.kt — key-frame timeline slider over a prefetched sample strip: picks which clip frame becomes the still
- dev/astatin3/ma/gallery/ui/EditorCropOverlay.kt — draggable free-aspect crop overlay and its fit/crop geometry
- dev/astatin3/ma/gallery/ui/MotionScrubberSheet.kt — burst filmstrip, slider, set-cover/save-frame actions
- dev/astatin3/ma/gallery/ui/dialogs/ — create/rename/delete folder, remove-item, item-info and delete-item dialogs
### Screenshot previews
- gallery/src/screenshotTest/kotlin/dev/astatin3/ma/gallery/ui/GalleryMetadataPreviews.kt — `1-gallery` … `15-editor` captures

## Verify (this module only)
```
./gradlew :gallery:compileDevKotlin :gallery:testDevUnitTest
./gradlew :gallery:lint :gallery:lintVitalRelease
./gradlew :gallery:metadata
./gradlew checkMetadata
```
`checkMetadata` is a root task (there is no module-scoped one); it validates every app's
store listing and also reports the pre-existing `news.md` / `watch.md` problems. `metadata`
re-renders the 15 previews into `metadata_data/photos/gallery/phone/`.
