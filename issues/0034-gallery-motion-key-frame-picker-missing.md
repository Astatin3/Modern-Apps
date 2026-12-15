# 0034 — Motion photos cannot have their key frame picked from the editor, and offer playback

Status: open
Area: gallery
Commit: —

## Symptom

For motion photos the viewer/editor offer playback affordances, and the editor cannot choose which
clip frame becomes the still. The desired behaviour is the opposite of a player: no play control at
all, and an explicit frame picker in the editor.

## Expected

- The viewer never plays a motion photo.
- The editor exposes "key frame" selection for motion items: a scrubber of decoded frames, pick one,
  and the crop/rotate/adjust tools plus Save operate on that frame.
- The picked frame is what the still shows afterwards (Save writes a plain JPEG, per issue 0032).

## Actual

`EditorControls` exposes the key-frame entry only when the editor's motion probe finds a clip
(`EditorScreen.kt` `clip = MotionPhotoProbe.probe(...)`, `EditorFrameSheet`), and that probe only
understands XMP-trailer stills. Motion clips stored as separate video files therefore never get a
frame picker and, if opened, present the video player instead (issue 0033).

## Repro

1. Capture a motion photo (Motion photo on) and open it in the gallery editor.
2. No key-frame entry is shown for the clip-file case; the viewer offers the video player.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorScreen.kt` — key-frame path gated on
  `MotionPhotoProbe.probe`.
- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorFrameSheet.kt` — 12-frame contact sheet
  built from `FrameExtract`; reusable for the clip-file case.
- Issue 0032 fixed this for XMP motion photos only.
