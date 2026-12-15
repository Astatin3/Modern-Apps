# 0032 — Editing a motion photo drops its motion, and the still cannot be re-chosen

Status: fixed
Area: gallery
Commit: d3117b1999

## Symptom

A motion photo could not be edited as a motion photo. The editor's only save wrote a plain JPEG copy,
so the result lost the clip and the LIVE badge, and nothing let a user choose which clip frame the
photo shows.

## Expected

Editing a motion photo keeps it a motion photo (still + clip, tone-mapped by the same XMP container),
and the still can be any frame of the clip.

## Actual

`EditExporter.save` always encoded one bitmap into `DCIM/Gallery edits/` with no trailer and no XMP;
the viewer's Edit entry was gated to `Kind.STILL`, which does include classic motion photos, so the
loss was silent — the edited copy simply stopped being a motion photo.

## Repro

1. Open a classic motion photo in `dev.astatin3.ma.gallery` (viewer shows LIVE).
2. Overflow -> Edit -> rotate -> Save.
3. Pull `DCIM/Gallery edits/IMG_*_edit.jpg`: no appended MP4, no `GCamera:MicroVideoOffset`.

## Evidence

Before the fix the saved file ended at the JPEG's EOI: `ffprobe` found no video stream and the probe
returned null, while the source file still declared a 2976361-byte trailer at offset 2976361.

The assembler's first device run also exposed a self-inflicted bug: the XMP packet was copied at
segment offset 2 instead of after the 2-byte length field, so the APP1 length covered the namespace
string and the "still" was not a decodable JPEG. `MotionPhotoAssemblerTest` now asserts the length
field, the namespace position and the xpacket terminator.

## Fix

`d3117b1999`:

- `MotionPhotoAssembler` builds the still + clip file: XMP APP1 right after SOI (a `Bitmap` JPEG has
  no Exif), `MicroVideoOffset` = appended clip length, `Container:Directory` primary length covering
  the JPEG and the packet (iterated to a fixed point because the packet is part of the length it
  declares), written in the shape `MotionPhotoProbe` parses.
- `EditExporter.saveMotion` shares the `IS_PENDING` publish; the source item is never written.
- `EditorControls` gains a `Key frame` button for motion items; `EditorFrameSheet` shows 12 frames
  from `FrameExtract`, and the picked frame becomes the edit source, so crop/rotate/adjust apply to
  it. Its time becomes `MicroVideoPresentationTimestampUs` (source value, else `-1`).
- `MotionPhotoProbe` exposes the declared offset and timestamp on `MotionClip`.

Verified on `36b33e7b` (release install): key frame at 0.904 s, rotate right, save -> 3292523-byte
file, primary length 316162 = trailer start, offset 2976361 = clip length, clip hash identical to the
original, `ffprobe` 19 frames / 1280x960 / 2.714 s, still PSNR y 39.9 against the reference frame
rotated 90 degrees (y 27.0 against the first frame), LIVE pill on the new item, source hash and mtime
unchanged.
