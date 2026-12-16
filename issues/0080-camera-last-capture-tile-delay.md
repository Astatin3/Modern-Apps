# 0080 — The last-capture tile lagged several seconds behind a photo

Status: fixed
Area: camera
Commit: 297bc1f041

## Symptom

After pressing the shutter, the bottom-left last-capture thumbnail took a few seconds to show the
new photo (the user report: "its image takes a few seconds to show in the bottom-left last-capture
tile").

## Expected

The tile shows the just-taken capture immediately after the take, without waiting on provider
thumbnail generation or the motion-photo key-frame scan.

## Actual

A default Photo press is a Motion Photo (`motionPhotoDurationMutable` default `MS250`), so the
capture ends as a silent MP4. Two serial delays sat between the shutter and the tile:

1. `VideoPosterEmbedder.embed` scanned eight evenly spaced frames for the sharpest key frame
   (`SCORE_SAMPLES = 8`, each decoded through `MediaMetadataRetriever` at 320 px) — measured ~4.2 s
   on the OnePlus 5T — before the file was copied to MediaStore.
2. Only then did the save return a URI and the last-capture collector load a thumbnail through the
   platform provider (`ContentResolver.loadThumbnail` on the fresh video row), which can take
   seconds more.

## Repro

With the default Photo mode (Motion Photo on), press the shutter while pointing the camera at a
scene that differs from the previous capture; watch the bottom-left tile. Logcat
`VideoPoster` "Embedded ... poster" arrives ~4 s after the `MotionPhoto` "pre-roll clip" line, and
the tile changes only after that.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/data/VideoPosterEmbedder.kt` — `sharpestFrameMs`
  decodes `SCORE_SAMPLES = 8` `OPTION_CLOSEST` frames before `extractPoster` picks the poster.
- Logcat timeline on the device (09:09:23.437 tap → `MotionPhoto` pre-roll clip 23.614 →
  `VideoPoster` "Embedded 7084-byte poster" 27.863): 4.25 s between clip finalize and poster.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/CameraViewModelStartup.kt` — the
  `lastCaptureUriMutable.collect` block called `loadThumbnail(uri)` on the provider for every new
  URI.
- Screenrecord of the device (frame timestamps from `ffprobe`): before the fix the tile changed
  ~4 s after the tap; after the fix it changed within ~0.3 s of the tap while the poster scan was
  still running.

## Fix

Save paths publish the capture's own tile bitmap directly and mark the saved URI so the collector
skips the provider load:
- `saveStillBytes` / `saveStillBitmap` publish a sampled decode of the saved JPEG bytes (or a
  downscale of the processed bitmap) via `publishCaptureThumbnail`, then `markLastCaptureTilePublished(uri)`.
- `saveVideoStaged` publishes a cheap first-sync-frame tile from
  `VideoPosterEmbedder.quickPoster(file)` right after a Motion Photo clip finalizes, then embeds the
  sharpest-frame poster and replaces the tile with it when the save finishes (and marks the URI).
- `CameraViewModel.thumbnailGeneration` is bumped by every `publishCaptureThumbnail`; the URI
  collector snapshots it before a load and discards a result that a newer publish or capture
  superseded, so a slow provider load can never overwrite a published tile with an older or failed
  one.

Verified on the device (OnePlus 5T, Android 15): with the tile previously showing the dark
front-camera capture, a rear-camera Motion Photo switched the tile to the bright scene at video
t=2.02 s while `VideoPoster` "Embedded ... poster" logged at 09:17:24.216 (tap 09:17:20.027),
i.e. the tile landed ~0.3 s after the shutter instead of after the 4.2 s scan; the poster replace
and `markLastCaptureTilePublished` emitted no provider load (logcat showed only the publish/emit
skip lines). `./gradlew :camera:compileDevKotlin :camera:testDevUnitTest :camera:lint
:camera:checkDevAarMetadata :camera:assembleRelease` is green.
