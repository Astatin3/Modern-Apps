# 0011 — Gallery stays on the loading spinner forever

Status: fixed
Area: gallery
Commit: fdec7ec0e

## Symptom

Opening the gallery showed the top loading indicator and nothing else, no matter how long the app
stayed in front. The user described it as "the gallery is not visible, the loading spinner is still
there".

## Expected

The grid paints as soon as discovery completes (~1 s for 472 DCIM items on a Pixel 8a).

## Actual

`RootsRepository.snapshots` produced its first snapshot normally (verified: `transform done items=472`
one second after launch), but every screen kept rendering the snapshot from the first composition, so
the shell stayed on `isRefreshing = snapshot == null`.

## Evidence

- Instrumented build: `compose snapshot=472` on recomposition, while the gallery entry logged
  `entry snapshot=0 refreshing=true` exactly once. The route entry content was never re-invoked.
- `MainNavigation`/`NavDisplay` keeps composable entry content per `NavKey`, so a lambda registered by
  `entry<Route.Gallery> { ... }` closes over the `GalleryNav` instance built during the FIRST
  composition. `GalleryNav` held the snapshot (and grouping, favorites, tree URIs) as plain values, so
  the cached entry could never see a newer snapshot.

## Repro

1. `./install dev --device=<serial> gallery` (pre-fix build).
2. Open the gallery and wait; the spinner never resolves even though MediaStore rows exist.

## Fix

`GalleryNav` now holds the four `collectAsState` `State` objects and exposes non-composable getters
(`snapshot`, `grouping`, `favorites`, `isRefreshing`, `treeUris`). Entry bodies read those getters
during composition, registering snapshot reads, so the cached entry recomposes when discovery, prefs,
or the DB change. `sourceFolders` moved into the entry body (`remember(nav.treeUris)`), and the viewer
reads `nav.favorites` instead of a captured set.

Verified on the Pixel 8a: "Today"/"Yesterday" sections with real photo thumbnails, no spinner;
`./gradlew :gallery:compileDevKotlin :gallery:testDevUnitTest` exit 0; `./check gallery` fails only on
the pre-existing `:verifyLibraryBoundaries`.
