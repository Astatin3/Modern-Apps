# 0023 — Gallery OOMs at launch reading whole videos for thumbnails

Status: fixed
Area: gallery
Commit: e4923b0e8

## Symptom

Opening the Library on a OnePlus 5T (268 MB heap growth limit) logs
`Throwing OutOfMemoryError ... Failed to allocate a 1067372914 byte allocation` on a fresh launch,
every video tile is blank (only the duration pill renders), and scrolling the grid re-runs the same
allocation several times a second, so the grid drops frames.

## Expected

A grid tile decodes at the tile's size (a few hundred KB) and a video tile paints a frame.

## Actual

`MediaThumbnail` handed the image loader a bare content URI for every item. For a video that is not
an image: `ContentResolverFetcher` returns an `ImageDecoder.Source`, `BitmapDecoder.decode(source)`
refuses the container, and `ImageLoader.sourceOutcome` fell back to
`result.openStream()?.use { it.readBytes() }` — the whole file into one byte array. That decode then
failed too, so the tile stayed blank, nothing was cached, and the next scroll tried again.

The 45-53 MB allocations first seen were whole videos of that size; the 1.07 GB figure is
`VID_20261214_134933_600.mp4` (1,067,372,902 B, a 10-minute take recorded in this session). The
allocation sizes are not multiples of 4, so they were byte arrays, not ARGB bitmap buffers — the
earlier unsized-bitmap-decode hypothesis was wrong.

```
W tin3.ma.gallery: Throwing OutOfMemoryError "Failed to allocate a 1067372914 byte allocation with 26579712 free bytes and 25MB until OOM, target footprint 268435456, growth limit 268435456"
```

## Repro

Release APK installed with `adb -s 36b33e7b install -r -g gallery/build/outputs/apk/release/gallery-release.apk`,
then `adb logcat -c`, `adb shell am force-stop dev.astatin3.ma.gallery`,
`adb shell am start -n dev.astatin3.ma.gallery/.MainActivity`; the failures appear within 10 s. The
same allocation failures repeat while swiping the grid (`adb shell input swipe`), six times in 8 s.

## Evidence

- `adb logcat` on the OnePlus 5T release build, fresh launch: two 1.07 GB allocation failures.
- Scrolling only (logcat cleared, three up/down swipes): six more 1.07 GB allocation failures in 8 s
  — the per-scroll frame drops came from these full-heap collections, not from drawing.
- `adb shell screencap` before the fix: dark tiles with duration pills (`10:07`, `1:02`) and no cover
  image anywhere in the Today section.
- `MediaThumbnail` passed no `videoFrameMillis`; `ImageLoader.sourceOutcome` was the only caller of
  `readBytes()` on a resolved stream.

## Fix

- `gallery/.../ui/MediaThumbnail.kt`: `VIDEO` and `MOTION` items build an `ImageRequest` with
  `videoFrameMillis` (the item's picked cover, first frame by default), so the tile decodes a frame
  through `MediaMetadataRetriever` instead of attempting an image decode.
- `library/image/.../ImageLoader.kt`: the stream fallback buffers at most 8 MiB
  (`util/BoundedRead.kt`) and fails with the observed size over the cap. No caller can read an
  unbounded local file into memory again.
- `library/image/.../decoders/VideoFrameDecoder.kt`: frames fit the request box at the video's own
  aspect ratio (the old code passed the box straight to `getScaledFrameAtTime`, which stretched 16:9
  frames into square tiles), the container rotation the retriever leaves off is applied, an unsized
  frame is capped at 2048 px, and SAF document URIs (structured motion) bind through their file
  descriptor.
- `library/image/.../compose/AsyncImage.kt`: `deriveDecodeSize` treats a single bounded layout axis
  as a square bound instead of leaving the request unsized until layout.

Verified with the same OnePlus 5T release build:

| Check | Before | After |
|---|---|---|
| Fresh launch `Failed to allocate` lines | 2 (1.07 GB) | 0 |
| Allocations during 8 s of scrolling | 6 (1.07 GB) | 0 |
| Video tiles painted | no | yes (covers + duration pills) |
| Warm scroll, janky frames | — (tiles blank) | 0.32% (p50 7 ms, p90 11 ms, p99 14 ms) |
| Cold scroll, janky frames | — | 2.2% (p99 77 ms, first-time frame extraction) |

Java heap after scrolling: 19 MB. No `Canvas: trying to use a recycled bitmap` entries after the
rotation change. Unit tests: `DeriveDecodeSizeTest` (6), `VideoFrameTargetSizeTest` (7),
`BoundedReadTest` (3) green; `:gallery:lint`, `:library:image:lint`, `:gallery:lintVitalRelease`
green.

## Notes

- The grid is a `LazyVerticalGrid`, not a RecyclerView; the per-scroll cost was the repeated 1 GB
  allocation, not item rebinding.
- Structured-motion thumbnails depend on `MediaMetadataRetriever` accepting a SAF descriptor; a
  denied or non-seekable descriptor still leaves the tile blank (no crash, no large read).
- Cover frames come from `ItemCoverEntity`/sidecars (`item.coverMs`); videos without a picked cover
  show the first frame.
