# 0001 — Gallery grid renders no thumbnails at all

Status: open
Area: gallery
Commit: —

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

Needs: pass a real thumbnail at the `GalleryTabsScreen` call site (and the folder detail / user
folder detail / pick-items / search call sites), and have it resolve the model through
`ItemUris.contentUri(item)` (falling back to the first burst frame via `BurstFrames` for
`burst:` items).
