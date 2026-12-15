# 0033 — Motion-photo clips open in the gallery as ordinary videos

Status: open
Area: gallery
Commit: —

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
