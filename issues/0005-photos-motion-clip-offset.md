# 0005 — Photos viewer sliced the motion clip from the wrong end of the file

Status: fixed
Area: photos
Commit: b2fb4bbd2

## Symptom

Motion photos written by this camera never played in the Photos viewer: the extracted clip was not
an MP4.

## Expected

The viewer plays the embedded clip.

## Actual

`MotionPhotoVideo` treated `GCamera:MicroVideoOffset` as a start offset and copied from
`offset` to EOF. `MotionPhotoWriter` declares it as the **trailer length**, so the copy started
inside the JPEG.

## Evidence

- `photos/src/main/java/com/vayunmathur/photos/platform/MotionPhotoVideo.kt` (pre-fix copy loop).
- `MotionPhotoWriter` writes `MicroVideoOffset` as the trailer length.

## Fix

The extractor now requires a known file length with `0 < offset < total` and copies the last
`offset` bytes (`copyMotionClip`, internal for tests). Cache naming and the no-XMP path are
unchanged.

Verified: `PhotosSlice3JvmTest` 25/25, including a synthetic JPEG + trailer case that asserts the
output equals the trailer and differs from the old start-relative slice, and rejects offsets at or
beyond the file length.
