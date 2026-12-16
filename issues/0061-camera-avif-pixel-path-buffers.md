# 0061 — The AVIF path allocates two full-resolution buffers and shuffles every pixel in Kotlin

Status: open
Area: camera
Commit: —

## Symptom

Encoding an AVIF still is CPU- and memory-heavy: a 12 MP frame needs tens of megabytes of
intermediate buffers and a per-pixel Kotlin loop before the native encoder sees a byte.

## Expected

Hand the encoder the bitmap's pixels without an intermediate int array and a manual RGBA shuffle.

## Actual

`StillEncoder` takes `IntArray(width * height)` (`bitmap.getPixels`), allocates
`ByteArray(pixels.size * 4)` and loops over every pixel writing four bytes. `uprightCopy` also
returns a copy even when the rotation is 0 and nothing is mirrored. At 12 MP the arrays alone are
48 MB each.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/StillEncoder.kt` — `IntArray` +
  `getPixels` + the `ByteArray` loop; `uprightCopy`'s identity copy.
- Caller: `platform/Camera2StillCapture.kt` (save path).

## Notes

Fix direction: `Bitmap.copyPixelsToBuffer(ByteBuffer.allocate(w * h * 4))` and pass
`buffer.array()` to the native encoder, and skip `uprightCopy` for an identity transform.
Evidence is a source read; cost not measured.
