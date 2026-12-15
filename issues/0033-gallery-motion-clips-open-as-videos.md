# 0033 — Motion-photo clips open in the gallery as ordinary videos

Status: fixed
Area: gallery
Commit: 657815bf8b

## Symptom

A motion photo whose clip is a video file (not an XMP trailer on a still) is presented by the
gallery as a normal video: tapping it opens the video dialog/player with transport controls. The
clip is an implementation detail of the still; the gallery should never surface it as a video.

## Expected

Motion-photo clips are treated specially everywhere in the gallery: no video dialog, no player, no
duration pill. Opening one shows the still (the picked key frame) and behaves like a photo — zoom,
swipe, share, edit, delete — with the `LIVE` affordance that already exists for XMP motion photos
(`ui/ViewerPage.kt` `LivePill`, `platform/MotionPhotoProbe`).

## Actual

`ui/ViewerPage.kt` decides playback purely from `item.kind == Kind.VIDEO && videoUri != null`, and
`ViewerScreen`/`LibraryScreen` classify a clip as `Kind.VIDEO` from its MIME type. Nothing checks
whether a video file is the motion payload of a still, so the clip gets the full video treatment.

## Repro

1. Capture a motion photo with the camera (`dev.astatin3.ma.camera`, Motion photo on).
2. Open `dev.astatin3.ma.gallery` and tap the item: the video player opens with transport controls.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/ViewerPage.kt` — `isVideo` from `Kind.VIDEO` only;
  `VideoClipPlayer` is mounted for every video.
- `gallery/src/main/java/dev/astatin3/ma/gallery/platform/MotionPhotoProbe.kt` — only probes still
  containers (XMP trailer / `MicroVideoOffset`); a standalone clip file is never linked back to its
  still.
- Issue 0032 already made XMP motion photos stills-only; this is the same policy for clip files.

## Open question (to settle in the fix)

Displaying the key frame must not require decoding the whole clip. Coil's video frame decoder seeks
to a timestamp and decodes one frame, so a preview-only path (frame at t, no full decode) should be
possible; the fix must measure decode time and memory on a 250 ms 1080p clip before choosing.

## Fix

The camera now marks its motion takes and the gallery reads that mark instead of guessing from
the file type.

- `library/media`'s `VideoPosterTag` gained a second flag bit (`motionPhoto`), carried in the same
  trailing `uuid` box the camera already appends to every recording's cache file. Reading is
  unchanged for old files: the bit is simply clear.
- `VideoPosterEmbedder.embed(file, motionPhoto)` sets it, and `saveVideoStaged(..., motionPhoto)`
  passes it from both motion finalize paths (`onSessionMotionPhotoFinalized` and the PHOTO-mode
  timed take in `onCamera2RecordingFinalized`). Normal video, timelapse and slow-motion takes stay
  untagged.
- `MediaStoreSource.rowItem` reads the box for each video row (`MotionClipTag.isMotionPhoto`, on
  `Dispatchers.IO`) and classifies a tagged row as `Kind.MOTION` with `durationMs = null`, so the
  grid drops the duration pill and `MediaGridCell` shows the LIVE badge.
- The viewer already mounted its player only for `Kind.VIDEO`, so a motion clip now stops opening
  the player; `ViewerScreen` paints its key frame through a `videoFrameMillis` request
  (`rememberMotionStillModel`) instead of handing the video URI to the image decoder.

Verified on the OnePlus 5T: a fresh 250 ms take carries `flags = 3` (rotation baked + motion) in its
trailing box, the grid tile shows LIVE with no duration, and opening it shows the frame fullscreen
with zoom, share, favorite, info and delete — no transport controls, no scrub bar.
