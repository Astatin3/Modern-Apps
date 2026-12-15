# 0032 — Motion photos stay still in the viewer and edits save a regular JPEG with a chosen key frame

Status: fixed
Area: gallery
Commit: d3117b1999

## Symptom

A motion photo played in the gallery viewer, and editing one either could not choose which clip
frame the photo shows or tried to keep the clip in the saved copy. The policy is now stills-only:
the gallery never plays motion, and an edited motion photo is a regular photo.

## Expected

A motion photo shows its still with the LIVE pill in the viewer, with no playback surface and no
motion frame-scrubber entry. Editing a motion photo lets the user pick any clip frame as the still,
and Save writes a plain JPEG like any ordinary photo edit.

## Actual

The viewer paints motion photos as stills with the LIVE pill and never starts playback; the frame
scrubber remains only for bursts (`Kind.BURST`). Overflow -> Edit -> Key frame picks a frame from
the classic XMP clip, and Save writes a regular JPEG in `DCIM/Gallery edits/` with no appended MP4
and no XMP motion packet.

## Repro

1. Open a classic XMP motion photo in `dev.astatin3.ma.gallery`: the viewer shows the still and
   LIVE pill, with no playback surface and no frame-scrubber overflow entry.
2. Overflow -> Edit -> Key frame -> pick a non-first frame -> Save.
3. Pull `DCIM/Gallery edits/IMG_*_edit.jpg`: `ffprobe` finds no video stream and the file ends at
   the JPEG's EOI, with no `GCamera:MicroVideoOffset`.

## Evidence

The saved edit is a plain JPEG; the source file still has its trailer and is never rewritten.
Classic XMP motion photos are `Kind.STILL` until `MotionPhotoProbe` succeeds, which drives the LIVE
label; the editor probes the same clip for `EditorFrameSheet` and `FrameExtract`.

## Fix

The current gallery keeps the key-frame picker but treats the clip as editor-only input:

- `EditorControls` has a `Key frame` button for motion items; `EditorFrameSheet` shows 12 frames
  from `FrameExtract`, and the picked frame becomes the edit source, so crop/rotate/adjust apply to
  it. A picked key frame makes the edit non-identity even with no other adjustment.
- Save always goes through `EditExporter.save` as a plain JPEG; the motion clip is never appended,
  so an edited motion photo is a regular photo.
- The viewer never mounts a motion player and offers the frame scrubber only for `Kind.BURST`; the
  `LIVE` pill still labels motion photos.
- `MotionPhotoAssembler`, `MotionPhotoAssemblerTest`, `MotionClipPlayer` and `EditExporter.saveMotion`
  are gone; `MotionPhotoProbe` keeps only the clip extraction the viewer label and key-frame picker
  need.

Verified on `36b33e7b` (release install): opening motion photo `1000002686` shows the still and LIVE
with no playback, tapping the still starts nothing, and Edit -> Key frame -> non-first frame -> Save
produces a plain JPEG with no video stream and a still matching the picked frame.
