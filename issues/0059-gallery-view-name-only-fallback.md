# 0059 — An ACTION_VIEW request without a media id resolves by display name only

Status: open
Area: gallery
Commit: —

## Symptom

An external "view this media" intent whose URI carries no MediaStore `_id` opens whichever library
item happens to have the same display name first, so with two same-named files in different folders
the viewer can show the wrong one.

## Expected

The fallback matches on item identity (volume + relative path, or the document id / full URI), not
just the file name.

## Actual

`viewItemId` falls back to `snapshot?.items?.firstOrNull { it.name == name }?.id` — the first item
whose display name matches, with no folder/volume or document-id check.

## Repro

1. Put two files with the same display name in different folders (e.g. `IMG_0001.jpg`).
2. Fire an `ACTION_VIEW` intent for one of them from a file manager that does not pass a MediaStore
   id: the viewer can open the other one.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/Navigation.kt` — `viewItemId`:
  `snapshot?.items?.firstOrNull { it.name == name }?.id`.
