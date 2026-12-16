# 0060 — Every AVIF still encodes a full-resolution JPEG carrier just to carry EXIF

Status: open
Area: camera
Commit: —

## Symptom

An AVIF capture takes noticeably longer than a JPEG one and produces a multi-megabyte temporary
file in the app cache for a still whose pixels are discarded.

## Expected

The EXIF carrier is the smallest valid JPEG that carries an APP1 segment; nothing about it is
decoded or kept.

## Actual

`CameraSaveRouting` builds the carrier by JPEG-encoding the *full-resolution* bitmap
(`bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)`), `ByteArrayOutputStream.toByteArray()`
copies it, `CameraCaptureProcessing` writes it to `cacheDir/avif_exif_*.jpg` and reads the whole
file back to slice the APP1 segment (`extractExifTiff(tmp.readBytes())`). At 12 MP that is a
full-size JPEG encode, two full copies of the bytes, and a write+read of the file — per AVIF still.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/data/CameraSaveRouting.kt` — the carrier compress.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraCaptureProcessing.kt` — the temp
  file write, `stampTempFile`, `extractExifTiff(tmp.readBytes())`.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraViewModelTables.kt` —
  `EXIF_TAGS_TO_COPY_TABLE` carries no dimension tags, so the carrier pixels are never read.

## Notes

Fix direction: compress a 16x16 bitmap into the carrier (the APP1 is the only thing read), or build
the TIFF in memory. Evidence is a source read; the cost per still has not been measured.
