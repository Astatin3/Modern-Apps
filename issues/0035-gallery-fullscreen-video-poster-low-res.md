# 0035 — Fullscreen video shows the grid preview frame instead of a full-resolution first frame

Status: fixed
Area: gallery
Commit: 847f570ada

## Symptom

Fullscreening a video paints a low-resolution image — the same frame/size the grid cell used —
rather than a full-resolution decode of the first frame.

## Expected

The first frame (or the chosen cover frame) decoded at full display resolution, sharp when zoomed,
before playback starts.

## Actual

`ui/ViewerPage.kt` builds the poster with `ImageRequest.Builder(...).data(uri).videoFrameMillis(
item.coverMs ?: FIRST_FRAME_MILLIS)` and paints it through `AsyncImage(ContentScale.Fit)`. The
request sets no size, so Coil's video frame decoder decodes at the request's target size — which is
derived from the composable's measured bounds at the time the request resolves; when the page is
laid out from a grid transition that can be the tile's size, and the frame then gets upscaled. (This
size derivation is a hypothesis from reading the code; it needs a measured check — log the decoded
`Bitmap` dimensions in `VideoFrameDecoder` for a 4K clip on device.)

## Repro

1. Open a 4K video in the gallery, tap to fullscreen.
2. Observe the still before playback: soft, matching the grid thumbnail's resolution, not the clip's.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/ViewerPage.kt` — poster `ImageRequest` without an
  explicit `size(...)`; `FIRST_FRAME_MILLIS = 0L`.
- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/MediaThumbnail.kt` — grid path, the other source
  of the same frame.

## Fix direction

Request the frame at the screen's resolution (`size(displayWidth, displayHeight)` or
`Size.ORIGINAL`), keep the grid path cheap, and confirm on device that a 3840x2160 clip's fullscreen
poster is decoded at screen size with no visible upscaling.

## Fix

Two causes, both in the poster path:

- `library/image`'s `VideoFrameDecoder` served the file's trailing poster box for a first-frame
  request without checking its size. Camera clips embed a poster capped at 640 px
  (`VideoPosterEmbedder.POSTER_MAX_EDGE`), so a fullscreen request painted that 640 px JPEG
  upscaled. `embeddedPosterCoversRequest` now compares the request box (or, unsized, the loader's
  2048 px frame edge) with the poster's own pixels and returns null when the poster would have to be
  upscaled; the decoder then goes through `MediaMetadataRetriever` for the real frame. The existing
  poster is never overwritten by the backfill path because it is still present.
- `ui/ViewerPage.kt` now requests the poster with `Size.Original` instead of leaving the size to
  the layout constraints, so a page laid out from a grid transition can no longer resolve at the
  tile's size. `Size.Original` is capped at the loader's 2048 px frame edge.

Verified on the OnePlus 5T: clearing `cache/video-posters` and opening a 1080p camera clip writes a
1920x1080 poster (the clip's native frame) while grid tiles still write their 356x200 posters;
before the change the same request produced the 640x360 embedded poster.

Tests: `:library:image:test` (new `embeddedPosterCoversRequest` cases), `:gallery:lint`,
`:gallery:lintVitalRelease`, `:gallery:testDevUnitTest`.
