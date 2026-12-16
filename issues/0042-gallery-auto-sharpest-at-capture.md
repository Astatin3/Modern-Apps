# 0042 — Auto sharpest frame is scanned in the gallery, after the photo is taken

Status: fixed
Area: gallery
Commit: be96d51bf

## Symptom

0037 added an "Auto: on" switch in the gallery's key-frame sheet; the scan runs when the editor
opens (or when "Pick sharpest" is tapped), so the camera's own photo shows an arbitrary first frame
until the gallery is opened, and every editor open re-scans.

## Expected

The camera picks the sharpest frame when it saves the motion photo, and stores both the frame and
its time with the file, so the gallery shows that frame immediately (grid, viewer, editor default)
with no later scan. The gallery-side Auto switch and its scan then have no job and go away.

## Actual

`gallery/.../FrameExtract.sharpestFrameMs` scores frames on demand from `EditorScreen` (when
`GalleryPrefs.autoSharpestKeyFrame` is on) and from the sheet's "Pick sharpest" button. The camera
(`data/VideoPosterEmbedder`) embeds the clip's **first sync frame** as the poster and stores no key
frame time, so nothing about the choice travels with the file.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorScreen.kt:126-138` — the editor-time scan.
- `gallery/src/main/java/dev/astatin3/ma/gallery/platform/FrameExtract.kt:148-186` —
  `sharpestFrameMs`.
- `camera/src/main/java/dev/astatin3/ma/camera/data/VideoPosterEmbedder.kt:1-40` — first-sync-frame
  poster, no key frame time.
- `library/media/src/main/java/com/vayunmathur/library/media/VideoPosterTag.kt:30-60` — the box
  carries the JPEG and the motion flag only.

## Fix

The camera chooses the key frame while it builds the poster:
`VideoPosterEmbedder` extracts the poster through `getScaledFrameAtTime(OPTION_CLOSEST)`, scores
eight candidate frames at 320 px with `library.media.SharpnessScore`, keeps the earliest on a tie,
and embeds the winning time in the poster's `uuid` box as a generation-2 layout (version 2,
big-endian i64 `keyFrameMs` after the JPEG length). Generation-1 readers ignore the unknown box
version, so older clips still parse. `SharpnessScore` moved to `library/media` because the camera and
the gallery both need it.

The gallery reads the time once per item (`MotionClipTag.poster` → `GalleryItem.keyFrameMs`); the
cover policy prefers a manual cover, then the box, then zero, so grid, viewer and editor show the
same sharpest frame with no extra decoding. The gallery-side scan, `GalleryPrefs.autoSharpest` and
the navigation wiring are deleted.

Verified: a motion capture logs `keyFrameMs=119` (`0` for a static scene) and the file ends in a
generation-2 box (version 2, flags 3, 9 KiB JPEG, key frame 125 ms); camera 673, gallery 45 and
media 105 unit tests pass; `:camera:lint` and `:gallery:lint` green.
