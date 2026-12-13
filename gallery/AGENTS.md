# AGENTS.md — gallery/ (':gallery')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `gallery/` + allowed shared modules. Do not root-scan.

_Install: ./install gallery (dev by default)._
- Gradle: :gallery / dir: gallery/
- Package roots present: ui
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:image, :library:log, media3 exoplayer + ui-compose-material3
- Metadata: metadata_data/gallery.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** An offline gallery for the user's own photos and videos, with motion photos and bursts kept as single items and optional sidecar metadata written next to the files.
**Key features:**
- Library, folder and search tabs over local media
- Structured motion photos (`.mp4` + `.json`) and burst folders read as one item, with classic XMP motion photos still supported
- Sidecar metadata follows the `mgal` v1 layout in [FORMAT.md](FORMAT.md); writes happen only where the app has write access to the folder
- No network permission at all
**Architecture / data-flow:** `MainActivity` → `Navigation` (`Route.Gallery`) → `ui/GalleryTabsScreen` (tab state + `AppScaffold`) → `ui/LibraryScreen` / `ui/FoldersScreen` / `ui/SearchScreen`. All three tabs are placeholders until the `data`/`domain`/`platform` slices land.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/GalleryTabsScreen.kt` → `ui/LibraryScreen.kt`.
**Gotchas:**
- Tabs are internal `GalleryTab` state, not nav routes; only `Route.Gallery` exists, so adding a screen means adding a route plus its `@Preview` capture (`RouteScreenshotCoverage`)
- `FORMAT.md` is the authoritative on-disk format spec (`mgal` v1); check it before adding media parsing
- The manifest removes `INTERNET` / `ACCESS_NETWORK_STATE` that `:library:image` / `:library:network` merge in — do not re-add them
- Search goes through the scaffold's `search = ScaffoldSearch(...)` on the Search tab; never a standalone search field

## Key files
### Root — entry + navigation
- dev/astatin3/ma/gallery/MainActivity.kt
- dev/astatin3/ma/gallery/Route.kt
- dev/astatin3/ma/gallery/Navigation.kt
### ui/ — tab shell + placeholders
- dev/astatin3/ma/gallery/ui/GalleryTabsScreen.kt — tab state, title/search/bottom bar, content switch
- dev/astatin3/ma/gallery/ui/LibraryScreen.kt — library empty state
- dev/astatin3/ma/gallery/ui/FoldersScreen.kt — folders empty state
- dev/astatin3/ma/gallery/ui/SearchScreen.kt — search results empty state
### Screenshot previews
- gallery/src/screenshotTest/kotlin/dev/astatin3/ma/gallery/ui/GalleryMetadataPreviews.kt — `1-gallery` capture

## Verify (this module only)
```
./gradlew :gallery:compileDevKotlin
./gradlew :gallery:lint
./gradlew :gallery:testDevUnitTest
./gradlew checkMetadata
```
`checkMetadata` is a root task (there is no module-scoped one); it validates every app's
store listing and also reports the pre-existing `news.md` / `watch.md` problems.
