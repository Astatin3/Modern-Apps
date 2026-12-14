# 0021 — ZSL ring readers sized to ring capacity stall every stream

Status: fixed
Area: camera
Commit: 5c1d4fbe0

## Symptom

On a OnePlus 5T release build the Photo viewfinder advanced only a few frames and then stopped
(`Total frames rendered` stuck at 16 while the app stayed open), with repeated
`YuvRingSource`/`RawRingSource` `maxImages has already been acquired` errors.

## Expected

The viewfinder keeps streaming while the ZSL ring holds frames; a held ring never starves its own
reader.

## Actual

Each ring `ImageReader` was sized exactly to the held-ring capacity (8 YUV / 6 RAW). Once the ring
was full, every reader buffer was held as an acquired ring frame, so `acquireLatestImage()` threw
before the session could offer the next frame and evict the oldest; the HAL stalled all streams.

## Evidence

- `adb shell dumpsys gfxinfo dev.astatin3.ma.camera` — frames 4, 12, 16, 16, 16, 16 after launch.
- Logcat: `YuvRingSource: maxImages (8) has already been acquired`,
  `RawRingSource: maxImages (6) has already been acquired`.

## Fix

`ReprocessRing.RING_READER_HEADROOM` + `ringReaderMaxImages()` size both reader pools one buffer
beyond the held ring (YUV 9, RAW 7); ring capacities stay 8/6. Regression test
`ReprocessRingTest` asserts both pools exceed ring capacity.

Verified on the OnePlus 5T release build: frames advanced 3 → 71 over ten samples with no
`IllegalStateException`, Slo-Mo preview and a 6.5 MB recording still work.
