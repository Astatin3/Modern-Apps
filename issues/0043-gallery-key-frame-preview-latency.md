# 0043 — Key-frame preview is slow to load and scrubbing waits on every decode

Status: fixed
Area: gallery
Commit: c025075000

## Symptom

Opening a motion clip's key-frame sheet shows no preview for about half a second, and dragging the
timeline slider does not move the preview: the frame only changes once the drag ends, another few
hundred milliseconds later. Picking a key frame therefore feels sluggish.

## Expected

The sheet shows the clip's current frame the moment it opens, a drag repaints the preview as the
thumb moves, and the frame at the thumb is shown before the sheet is used to commit a pick. A save
still writes the full-resolution frame.

## Actual

Every frame read is a `MediaMetadataRetriever` call that costs a few hundred milliseconds on this
class of device (a 0.2 s HEVC clip: 300-400 ms per frame, on a software HEVC decoder). One pick
paid for several reads in a row, serialised on a single retriever:

- the editor decoded the key frame at full resolution (`FrameExtract.frameAt`) on every open and
  on every pick;
- the sheet decoded its own 480 px preview on every slider move, so a drag queued decodes and the
  last one rendered after the drag;
- `saveEdit` reused the editor's bitmap when it had one, so the full-resolution frame was decoded
  only for a pick that had no bitmap yet.

## Repro

OnePlus 5T (`36b33e7b`, Android 15, arm64-v8a). Open the gallery, open the motion clip
(`DCIM/Camera/VID_20261215_201138_616.mp4`, 3 frames, 0.2 s), overflow → Edit, then Key frame, and
drag the slider. Record with `adb shell screenrecord --time-limit 20 --bit-rate 8000000 /sdcard/x.mp4`
and dump 30 fps PNGs (`ffmpeg -vf fps=30`) to time the editor image, the sheet's first preview and
each preview change during the drag.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorScreen.kt` — the key-frame effect decoded
  `FrameExtract.frameAt` (full resolution) and `saveEdit` took `keyFrame: Bitmap?`.
- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/EditorFrameSheet.kt` — the preview decoded
  `FrameExtract.scaledFrameAt` per slider tick.
- `gallery/src/main/java/dev/astatin3/ma/gallery/platform/FrameExtract.kt` — a fresh retriever per
  clip parse and no frame cache, so a repeated position decoded again.
- Screen recording of the device (`adb shell screenrecord`, 30 fps PNG dump): the editor image landed
  about 0.5 s after the Edit tap, and the sheet's preview appeared 0.5 s after the Key frame tap with
  no update during a 1.2 s drag.

## Fix

- `FrameExtract` keeps one retriever per clip (an LRU of two, released on eviction) and caches
  preview frames by clip, 16 ms time bucket and longest edge (32 MiB, `sizeOf` = `byteCount`).
  `scaledFrameAt` reads the cache, decodes through the kept retriever, and returns a cache-owned
  bitmap (callers never recycle it). `frameAt` stays the full-resolution read.
- `FrameExtract.prefetchSamples` decodes an eight-frame strip across the clip with three retrievers
  in parallel — each owning a contiguous slice of the timeline, so the first frame of every slice
  covers the clip early — and reports frames as they land. `cachedSample` is the plain cache read a
  drag uses.
- `EditorFrameSheet` paints the strip while the thumb moves and decodes the exact frame only after
  the thumb rests for 120 ms; on a clip under 320 ms the strip is denser than one video frame, so
  the nearest sample is the frame under the thumb and no extra decode runs. The editor's frame is
  the first paint.
- The editor paints the camera's key frame first: `MotionClipTag.posterFrame` decodes the poster
  JPEG the camera embedded in the clip (milliseconds), and the 1024 px preview decode replaces it.
- The editor's preview is `scaledFrameAt` at 1024 px instead of a full-resolution decode, and
  `saveEdit` decodes the full frame itself, so a save never writes a preview-sized image.

Measured on a OnePlus 5T (0.2 s HEVC clip): the editor image lands about 0.1 s after the Edit tap
(was 0.5 s), the sheet shows a frame immediately, and a drag repaints on each tick.
