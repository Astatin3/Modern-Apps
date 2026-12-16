# 0057 — Plain media inside a SAF tree only appears when the tree is a plain filesystem path

Status: open
Area: gallery
Commit: —

## Symptom

A tree added as a library source shows its structured items (motion clips, bursts) but none of its
plain photos and videos when the tree is not backed by a plain filesystem path (a cloud provider, a
SAF-only mount). Such a folder looks empty or half-populated in the library even though the picker
shows files.

## Expected

Every media document in a selected tree is listed, whatever the tree's URI scheme.

## Actual

`RootsRepository.discover` lists plain media only through MediaStore
(`mediaStore.list(resolver, primaryRoots(treeUris))`), and `primaryRoots` keeps only tree base paths
that are non-empty and do not start with `content://`. The tree walk itself contributes only
structured motions (`structuredMotions`) and bursts (`burstItem`), never plain media.

## Repro

Add a tree backed by a content provider (e.g. a cloud storage provider exposing a documents tree) as
a library source: its motion clips/bursts appear, its ordinary photos/videos do not.

## Evidence

- `gallery/src/main/java/dev/astatin3/ma/gallery/data/RootsRepository.kt` — `discover` and
  `primaryRoots`, plus the `structuredMotions`/`burstItem` calls in the walk.
