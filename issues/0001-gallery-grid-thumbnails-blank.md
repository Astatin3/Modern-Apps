# 0001 — Gallery grid renders no thumbnails at all

Status: fixed
Area: gallery
Commit: bf404fbc4

## Symptom

Installed `dev.astatin3.ma.gallery` on a Pixel 8a: every media tile in Library, folder detail,
search results and the item picker is empty (no image, no error). Photos exist in MediaStore and
the viewer shows them.

## Expected

Each tile shows the item's cover; folder rows show their mosaic.

## Actual

Tiles stay blank. `FolderRow` mosaics and `MediaGridCell` never paint an image.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/Navigation.kt:180-201` calls `GalleryTabsScreen`
  without a `thumbnail` argument, so the default at
  `gallery/src/main/java/dev/astatin3/ma/gallery/ui/GalleryTabsScreen.kt:61`
  (`thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile -> }`) is used — an empty
  composable. The slot is threaded through `LibraryScreen`, `FolderDetailScreen`, `SearchScreen`,
  `PickItemsScreen` and `FoldersScreen` but no production call site ever supplies it.
- Even with the slot supplied, `gallery/src/main/java/dev/astatin3/ma/gallery/ui/MediaThumbnail.kt`
  passes `model = item.id` to `AsyncImage`. For MediaStore items `item.id` is a bare row id
  (`"12345"`), not a URI, so the image loader cannot resolve it.
  `gallery/src/main/java/dev/astatin3/ma/gallery/platform/ItemUris.kt` already exists to build the
  `content://media/external/...` URI from that id and is used by `ViewerScreen`/`ViewerPage`, which
  is why the viewer works while the grid does not.

## Repro

1. Install `gallery` (`./install dev --device=<serial> gallery`).
2. Grant `READ_MEDIA_IMAGES`; open Library with photos in `DCIM/Camera`.

## Fix

`ui/MediaThumbnail.kt` now hands `AsyncImage` the resolved URI rather than the raw `GalleryItem.id`:
`ItemUris.contentUri(item)` for every file-backed item, and for `Kind.BURST` items the cover frame
from `BurstFrames.frames` (cover index from `coverMs` via `BurstFrames.coverIndex`), resolved on IO
inside `produceState`. A tile renders nothing only while a burst resolves or when no frame exists.

`Navigation.kt` supplies `thumbnail = { item, tile -> MediaThumbnail(item, tile) }` at every
production call site that takes the slot: `GalleryTabsScreen` (the Library/Folders/Search shell),
both `FolderDetailScreen` routes (filesystem and user folder), and `PickItemsScreen`. Folder
mosaics in `FoldersScreen` already resolve `coverIds` to snapshot items and thread the same slot, so
they now paint through the same resolver.

Verified with `./gradlew :gallery:compileDevKotlin :gallery:testDevUnitTest` (exit 0),
`./format gallery` (exit 0), `./check gallery` (only the pre-existing `:verifyLibraryBoundaries`
failure), and `./check structure` (only the pre-existing `wa_tokens` generated-source entries).
