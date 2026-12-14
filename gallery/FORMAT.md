# Gallery structural format — `mgal` v1 (design spec)

The gallery reads five media families (stills, videos, classic XMP motion, structured motion, burst
folders) and writes two `mgal` sidecar formats. Everything is filesystem-visible under `DCIM/` (and any
SAF-granted folder); nothing depends on MediaStore-only fields.

## Families (read)

| Family | On-disk shape | Item identity | Cover |
|---|---|---|---|
| Flat still | `<name>.{jpg,jpeg,png,webp,avif,heic}` | the file | the image |
| Flat video | `<name>.{mp4,mkv,webm,3gp}` | the file | decoded frame |
| Classic motion (v0/XMP) | JPEG with `GCamera:MicroVideo=1`; clip = **last** `MicroVideoOffset` bytes of the file (offset = trailer length, per `MotionPhotoWriter`) | the JPEG | the JPEG |
| Structured motion | `<name>.mp4` + `<name>.json` (+ optional `<name>.jpg` full-res still) | the `.mp4` | `json.coverMs` frame, else the still, else frame 0 |
| Burst folder | dir with children `0000.<ext>`… contiguous 4-digit names (+ optional `meta.json`) | the directory | frame `meta.cover`, else `0000` |

`<name>.jpg` + `<name>.mp4` siblings with no json are structured motion with defaults (cover = still).

A burst's cover is a **frame index**; every other cover is a **time in milliseconds**. The two are never
converted into one another.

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

Fields (both formats):
- `format` is required and must be exactly `mgal.motion` or `mgal.burst`; a different string makes the
  whole sidecar unreadable.
- `version` is an integer. A missing version or any value ≤ 1 is read as v1; a value > 1 makes the
  sidecar unreadable, so a newer writer is never misread.
- `coverMs` (motion) and `cover` (burst) are optional integers. Absent or unparsable means "no choice
  in the sidecar"; the reader then falls back to the app database and the default (time 0 / frame 0).
- `still`, `capturedAt`, `intervalMs` and `clip` are optional. A value of the wrong JSON type reads as
  absent, never as an error.
- Unknown keys are preserved verbatim on rewrite (read → patch known keys → write).

Rules:
- `coverMs` is clamped to `0..durationMs` when the duration is known, and to non-negative otherwise;
  `cover` is clamped to `0..frameCount-1`. Writes clamp before serializing, so an out-of-range cover is
  never stored.
- The gallery never rewrites a classic XMP motion photo. Its chosen cover lives in the app DB (`ItemCover`).
- Writes require write access to the item's folder: a persisted SAF tree grant, or a file created by the app itself. Without it, the choice is stored in the app DB only and the UI says so ("Saved in this app only — folder access needed to write next to the file"). A classic XMP still always takes the app-DB path and the UI says its cover stays in the app.
- Timestamps are ISO-8601 UTC with `Z`. Numbers are written as JSON integers (ms / index).

## Discovery

Roots: `DCIM/` (recursive) from MediaStore; persisted SAF tree grants are walked metadata-only for
structured motion and bursts. A directory with ≥1 item is a folder. Folder list order: `DCIM/Camera`
first, then alphabetical. Burst detection only inspects directories whose children include ≥2 files
matching `^\d{4}\.(png|jpe?g|webp|avif)$`.

## Compatibility

- Existing `DCIM/Camera/*.jpg` (with and without XMP clips) keeps working; `photos/`-style libraries
  are unaffected.
- The camera is not required to change: when it writes structured motion or bursts, the gallery
  picks them up with no code change.
