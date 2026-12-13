# Gallery structural format — `mgal` v1 (design spec)

The gallery reads three media families and writes sidecar metadata in a fourth. Everything is
filesystem-visible under `DCIM/` (and any SAF-granted folder); nothing depends on MediaStore-only fields.

## Families (read)

| Family | On-disk shape | Item identity | Cover |
|---|---|---|---|
| Flat still | `<name>.{jpg,jpeg,png,webp,avif,heic}` | the file | the image |
| Flat video | `<name>.{mp4,mkv,webm,3gp}` | the file | decoded frame |
| Classic motion (v0/XMP) | JPEG with `GCamera:MicroVideo=1`; clip = **last** `MicroVideoOffset` bytes of the file (offset = trailer length, per `MotionPhotoWriter`) | the JPEG | the JPEG |
| Structured motion | `<name>.mp4` + `<name>.json` (+ optional `<name>.jpg` full-res still) | the `.mp4` | `json.coverMs` frame, else the still, else frame 0 |
| Burst folder | dir with children `0000.<ext>`… contiguous 4-digit names (+ optional `meta.json`) | the directory | frame `meta.cover`, else `0000` |

`<name>.jpg` + `<name>.mp4` siblings with no json are structured motion with defaults (cover = still).

## Sidecars (write)

`<name>.json` next to a structured-motion `.mp4`:

```json
{
  "format": "mgal.motion",
  "version": 1,
  "coverMs": 1240,
  "still": "motionphoto123.jpg",
  "capturedAt": "2026-12-13T18:04:00Z",
  "clip": { "durationMs": 3000, "width": 640, "height": 480 },
  "source": "camera"
}
```

`meta.json` inside a burst folder:

```json
{ "format": "mgal.burst", "version": 1, "cover": 3, "intervalMs": 125, "capturedAt": "2026-12-13T18:04:00Z" }
```

Rules:
- Unknown keys are preserved verbatim on rewrite (read → patch known keys → write).
- `coverMs`/`cover` outside the clip/frame range is ignored (fall back to default) and never written.
- The gallery never rewrites a classic XMP motion photo. Its chosen cover lives in the app DB (`ItemCover`), and the UI offers "Convert to structured" only if the folder is writable.
- Writes require write access to the item's folder: a persisted SAF tree grant, or a file created by the app itself. Without it, the choice is stored in the app DB only and the UI says so ("Saved in this app only — enable folder access to write next to the file").
- Timestamps are ISO-8601 UTC with `Z`. Numbers are integers (ms / index).

## Discovery

Roots: `DCIM/` (recursive) by default; the user may add SAF folders. A directory with ≥1 item is a
folder. Folder list order: `DCIM/Camera` first, then alphabetical. Burst detection only inspects
directories whose children include ≥2 files matching `^\d{4}\.(png|jpe?g|webp|avif)$`.

## Compatibility

- Existing `DCIM/Camera/*.jpg` (with and without XMP clips) keeps working; `photos/`-style libraries
  are unaffected.
- The camera is not required to change: when it later writes structured motion/bursts, the gallery
  picks them up with no code change.
