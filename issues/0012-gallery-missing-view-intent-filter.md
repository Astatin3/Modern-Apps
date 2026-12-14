# 0012 — Gallery was not offered as an image/video viewer

Status: fixed
Area: gallery
Commit: 673c8b03e

## Symptom

Tapping the last-photo preview in the camera (which fires `ACTION_VIEW` with the MediaStore content
URI and type `image/jpeg`) showed no gallery handler; the gallery never appeared in the open-with
list or the chooser.

## Expected

The camera's preview offers the gallery, and picking it opens that photo.

## Actual

`gallery/src/main/AndroidManifest.xml` declared only the LAUNCHER intent filter, so the app was not a
`VIEW` handler for `image/*` or `video/*`. Nothing consumed the incoming intent either.

## Repro

`adb shell cmd package resolve-activity -a android.intent.action.VIEW -d content://media/external/images/media/2686 -t image/jpeg`
returned no gallery component; the camera's `ExternalIntents.launch` found no handler and fell back
to a chooser without the gallery.

## Fix

- Manifest: `VIEW` filter for `image/*` and `video/*` with `DEFAULT` + `BROWSABLE`, mirroring
  `photos/`.
- New `intents/ViewMediaIntent.kt`: validated, non-throwing contract for `ACTION_VIEW` intents
  (`content`/`file` scheme, image/video type) exposing the MediaStore row id.
- `MainActivity` parses the intent in `onCreateBeforeContent` and on `onNewIntent` (re-delivery while
  the app is open).
- `Navigation` opens `Route.Viewer("all", id)` as the ROOT of the back stack (Back leaves the app for
  the camera, as in `photos/`), maps non-MediaStore URIs by display name, and waits for the first
  snapshot (`isReady = !nav.isRefreshing`).

Verified on the Pixel 8a: the gallery is a `VIEW image/jpeg` handler, and an `ACTION_VIEW` launch opens
the tapped photo full screen (user-confirmed).
