# 0009 — A granted source folder shows twice on the Folders tab

Status: open
Area: gallery
Commit: —

## Symptom

After granting a folder, the Folders tab lists it once under "Source folders" (a grant row with a
remove action) and again under the normal folder list (a discovered folder row) when that tree
contains media.

## Expected

One row per folder: the grant is what makes the tree readable, not a separate folder identity.

## Actual

`FoldersScreen` renders `sourceFolders` and `snapshot.folders` as independent sections with no
deduplication, because the snapshot's discovered folder path (`DCIM/Camera` or
`content://tree/relative/path`) is not mapped back to the tree URI it came from.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/ui/FoldersScreen.kt:77-105` (two sections, keys
  `source-<uri>` and `folder-<path>`).
- `gallery/AGENTS.md` documents the same gap.

## Fix

Needs a tree-URI → folder-path mapping exposed from `RootsRepository` (or a `treeUri` field on
`Folder`/`SourceFolder`) so the grant row can either subsume the discovered row or be hidden when a
matching discovered folder exists.
