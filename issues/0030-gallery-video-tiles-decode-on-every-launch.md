# 0030 — Gallery video tiles decode a poster on every launch and offer no stored thumbnail

Status: fixed
Area: gallery
Commit: 382f8c44f

## Symptom

Scrolling the library re-decoded every visible video's poster with `MediaMetadataRetriever` on each
cold launch, and the tiles the user asked about were not stored anywhere, so the grid had no
thumbnail to paint until a decode finished.

## Expected

A video tile paints instantly, and the thumbnail lives with the video rather than being recomputed.

## Actual

`VideoFrameDecoder` ran `MediaMetadataRetriever.getFrameAtTime` per request (100-400 ms for the large
takes here). `ImageLoader`'s disk cache stores raw payload bytes and skips local `content://` data, so
nothing was reused across launches.

## Repro

1. Clear the app's cache, open the gallery grid over 61 DCIM videos.
2. `adb shell dumpsys gfxinfo dev.astatin3.ma.gallery` after 25 swipes down plus 25 up.

## Evidence

Cold (poster cache directory removed) vs warm, identical scroll on `36b33e7b`:

| pass | frames | janky | p50 | p90 | p99 |
|:--|--:|--:|--:|--:|--:|
| cold | 2788 | 0.86% | 7 ms | 14 ms | 26 ms |
| warm | 2773 | 0.58% | 7 ms | 14 ms | 17 ms |

## Fix

Two layers, committed together:

- `382f8c44f` — `VideoPosterCache` (in `library/image/decoders`): a JPEG poster per
  video/frame/size under `cacheDir/video-posters/`, written atomically, bounded at 2000 files /
  32 MiB with oldest-first eviction. The decoder consults it before the retriever. 61 posters
  (1.1 MiB) after the cold pass above.
- `c9e2b22e3` — `VideoPosterTag` (in `library/media`): the poster is also embedded in the video file
  as a trailing ISO-BMFF `uuid` box (first-frame requests only), appended at EOF with a truncate-back
  on failure, capped at 48 KiB. New recordings are tagged by the camera before the MediaStore copy;
  a file without a tag is backfilled when the decoder can open it read-write. Reader order is
  embedded box -> disk poster cache -> retriever. Other players ignore the box, and
  `MediaMetadataRetriever` cannot read it, so the tag is an optimisation for this app's own tiles.
