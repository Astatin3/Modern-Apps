# 0031 — Motion photos save as a near-still and the gallery never shows motion

Status: fixed
Area: camera
Commit: 039da4fda8

## Symptom

A Motion Photo came out of the camera as effectively a single frame, and the gallery viewer showed
every motion photo as an ordinary still (no LIVE pill, no clip playback).

## Expected

A 3 s Motion Photo carries ~24 frames of clip, and the gallery plays it on the settled page.

## Actual

The saved JPEG had a valid MicroVideo XMP packet and a valid appended MP4, but the clip held 4 frames
(0.8 s at the encoder's derived 5 fps):

```
$ ffprobe -count_frames clip.mp4
nb_read_frames=4  avg_frame_rate=5/1  duration=0.800000
```

And the gallery's probe returned null for a valid file.

## Repro

1. Camera, PHOTO with Motion-Photo on and a 3 s duration, take a shot.
2. Pull `DCIM/Camera/IMG_*.jpg`, read `MicroVideoOffset` from the XMP, probe the trailer MP4.
3. Open the same file in `dev.astatin3.ma.gallery`.

## Evidence

Two independent causes, each measured:

- `PhotoAnalyzer` converted each Motion-Photo frame inline on the analysis thread
  (`Yuv420ToArgb.convert`: per-pixel `ByteBuffer.get`, and a `duplicate()` per sample), about a full
  core, so `FrameDropGate` only let a few frames per second through and the ring held 4 frames.
- `MotionPhotoProbe.probe` called `MediaStore.setRequireOriginal(uri)` and opened the result. The
  viewer opens items through the generic file collection, so the URI became
  `...?requireOriginal=1` and opening it threw
  `UnsupportedOperationException: Caller must hold ACCESS_MEDIA_LOCATION permission to access
  original`, which the probe swallowed — every classic motion photo probed as a still.
- The XMP APP1 was also inserted before the Exif APP1, while AndroidX `ExifInterface` reads
  `TAG_XMP` from the segment after Exif.

## Fix

`039da4fda8`: off-thread Motion-Photo frame conversion (`MotionFrameCopy` + bulk/integer
`Yuv420ToArgb`), `TRY_HARDER` and live PDF417 dropped from the scanner, XMP injected after the Exif
segment (stale XMP replaced), and the gallery probe picking whichever of the original/plain URI
actually opens.

Verified on `36b33e7b` with release installs: a fresh shot has Exif then XMP and a 19-frame / 2.71 s
clip at the declared offset (`ffprobe`), and the gallery shows the LIVE pill and extracts the clip
into `cacheDir/motion/`. Analysis thread 100% -> 21% (`adb shell top -H`).
