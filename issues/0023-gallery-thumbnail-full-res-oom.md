# 0023 — Gallery allocates full-resolution bitmaps while filling tiles

Status: open
Area: gallery
Commit: —

## Symptom

Opening the Library on a OnePlus 5T (256 MB heap limit) logs repeated
`Throwing OutOfMemoryError ... Failed to allocate a 45-53 MB allocation` from several image-decode
threads within the first seconds, and the load is slow.

## Expected

Grid tiles decode at the tile's measured size (a few hundred KB each); a 12 MP original is never
allocated to paint a square thumbnail.

## Actual

Two to five ~45-53 MB allocations happen concurrently right after launch (heap growth limit
268 MB):

```
W tin3.ma.gallery: Throwing OutOfMemoryError "Failed to allocate a 45493549 byte allocation with 71447680 free bytes and 68MB until OOM" (VmSize 14918588 kB)
W tin3.ma.gallery: Throwing OutOfMemoryError "Failed to allocate a 53060974 byte allocation with 69907984 free bytes and 66MB until OOM"
```

The loader recovers (tiles paint), but the allocation spikes are at the full-frame size of the
library's images/videos, not at the tile size.

## Evidence

- `adb logcat` on the OnePlus 5T release build (13:02-13:03), reproduced on a fresh launch.
- `MediaThumbnail` hands `AsyncImage` a bare content URI; `AsyncImage.deriveDecodeSize` requires both
  constraint dimensions to be bounded on the first pass, otherwise the request carries no size and
  the decoder allocates the original frame.
- `library/image/.../decoders/VideoFrameDecoder.kt` uses `getScaledFrameAtTime` only when the request
  carries a size.

## Next steps

1. Capture the allocating stack (perfetto or an OOM stack trace) to decide whether the spike is the
   still decoder, `VideoFrameDecoder`, or the pager.
2. Either bound the decode size in `MediaThumbnail` (pass an explicit size) or make
   `deriveDecodeSize` use the single bounded dimension when the other is unbounded.
