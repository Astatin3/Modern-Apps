# 0034 — Motion photos cannot have their key frame picked from the editor, and offer playback

Status: fixed
Area: gallery
Commit: 657815bf8b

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

## Fix

The key-frame picker now covers clip-file motion photos, and the editor opens them as photos.

- `MotionClip` describes a clip by URI instead of a cache `File`, so the same picker serves a
  classic XMP trailer (`MotionPhotoProbe`, extracted into `cacheDir/motion/`) and a clip-file take
  whose own file is the clip (`MotionClipTag.clip`). Duration comes from the retriever's fd-based
  read, falling back to the MediaStore duration column for the file URI.
- `EditorScreen` resolves the clip for both kinds, decodes the first frame as the editor's source
  when the item has no still of its own (`Kind.MOTION`), and always allows Save so the take can be
  exported as a JPEG. `ViewerScreen` offers Edit for motion items.
- `FrameExtract.thumbnails` decodes the filmstrip with three retrievers in parallel (each holds a
  full frame) and falls back to a full frame shrunk locally when `getScaledFrameAtTime` returns
  null; `EditorFrameSheet` distinguishes "still decoding" (empty tiles) from "no frames", which it
  previously claimed for the ~10 s the decode took.

Verified on the OnePlus 5T: the editor opened the clip's first frame, the Key frame sheet showed the
filmstrip, picking a frame re-rendered the editor image, and Save published
`DCIM/Gallery edits/VID_20261215_155210_593_edit.jpg` at the clip's 1080x1920 size.
