# 0055 — A vanished last capture leaves a blank thumbnail forever, and the fallback decode reads whole files

Status: fixed
Area: camera
Commit: 297bc1f041

## Symptom

Two faults in the same place, the bottom-left "last capture" button:

1. After the last capture is deleted (or its content URI stops resolving), the button stays a blank
   placeholder for the rest of the app's life, even with new photos in the gallery.
2. When `loadThumbnail` throws, the fallback path reads the whole capture into memory
   (`InputStream.readBytes()`), so a long video or a big SAF document can take the app down with an
   `OutOfMemoryError` instead of just missing a thumbnail.

## Expected

A last capture whose file no longer exists falls back to the newest gallery item (or a placeholder,
never a permanently blank tile), and the fallback decode is streamed/bounded.

## Actual

`camera_last_capture` is persisted and restored unconditionally, consumed once at startup; when the
URI fails, `loadThumbnail` returns null and nothing retries with another item. The fallback
`openInputStream(...).readBytes()` buffers the entire file before `BitmapFactory` sees it.

## Repro

For (1): take a photo, delete it from the gallery, relaunch the camera app — the button is blank even
though the gallery has photos. For (2): set the last capture to a large video and relaunch, watching
the heap.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/data/CameraSettings.kt` — `camera_last_capture` is
  saved and restored.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraViewModelStartup.kt` — it is consumed
  once at startup.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraStartup.kt` — `loadThumbnail`
  returns null on `IOException`/`SecurityException` after a `readBytes()` fallback, with no
  newest-photo fallback.
- Observed during 0045 verification: the tile stayed blank while
  `content://media/external/images/media/1000003042` no longer resolved.

## Fix

`loadThumbnail` is replaced by `loadLastCaptureThumbnail(uri)`: the platform `loadThumbnail` is
tried first, then `decodeThumbnailStream` (two stream passes with `inJustDecodeBounds` +
`inSampleSize`, never `readBytes()`); when the persisted URI does not resolve it falls back to
`newestGalleryUri()` — the newest MediaStore image or video under `DCIM/%` (5-arg query on the
files collection, sorted `DATE_MODIFIED DESC, _ID DESC`, returning the row's typed collection URI)
— and the collector calls `setLastCaptureUri(fallbackUri)` so the click target and persisted
`camera_last_capture` follow what the tile shows. An in-memory `thumbnailFromJpegBytes` (bounds
parse then sampled decode) and `thumbnailFromBitmap` (downscale only) feed the save paths'
published tiles, and `thumbnailGeneration` discards any in-flight load a publish superseded.

Verified on the device: deleting the last capture (the clip opened and deleted in the gallery) and
relaunching the camera shows the newest remaining DCIM photo in the tile (`Gallery` content-desc
present at the tile bounds), and a second relaunch keeps it.
