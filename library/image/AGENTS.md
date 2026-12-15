# AGENTS.md — library/image/ (':library:image')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/image/` + allowed shared modules. Do not root-scan.

- Gradle: :library:image / dir: library/image/
- Package roots present: (image loading pipeline — `image/` + `compose/`/`decoders/`/`fetchers/`/`util/` subpackages)
- Entry files: ImageLoader.kt + compose/AsyncImage.kt (no MainActivity/Route — library)
- Deps: `:library:media` (pure-JVM trailing-poster box codec; permission-free by design)
- Network: this module loads local data only; network apps opt into HTTP(S) by
  handing `ImageLoader.Builder.remote()` a fetch function they build from
  `NetworkClient` — no library-to-library edge either way
- Metadata: metadata_data/library-image.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Shared image pipeline — requests, memory/disk caches, fetchers (http/asset/file/content/bitmap/byte-array), bitmap/SVG/video-frame decoders, Compose `AsyncImage` + animated images, Coil compat shim.
**How to use:** `AsyncImage` in Compose with an `ImageRequest`; custom sources add a `fetchers/Fetcher`; transforms via `Transformation`; percent sizing via `util/PercentSizing`.
**Entry points:** `ImageLoader.kt` → `ImageRequest.kt` → `compose/AsyncImage.kt`.
**Gotchas:** `coilcompat/` is a Coil compat shim, not a target for new code — new code uses this pipeline directly. Cache keys must include transformations or stale variants render. When a fetcher offers only a stream and the streaming decoder refuses it, `ImageLoader.sourceOutcome` buffers at most 8 MiB (`util/BoundedRead.kt`) — a video must be requested with `videoFrameMillis`, never as a plain URI: the old unbounded `readBytes()` fallback read a 1.07 GB take whole and OOM'd the caller (gallery #0023). `VideoFrameDecoder` fits the frame into the request box at the video's own aspect ratio (an exact box stretched a 16:9 frame), applies the container rotation the retriever leaves off, caps an unsized frame at 2048 px, serves the file's trailing poster only when it covers the request box (a 640 px camera poster is skipped for a fullscreen request), and binds SAF document URIs through their file descriptor. `deriveDecodeSize` treats a single bounded layout axis as a square bound instead of leaving the request unsized. Decoded posters are persisted in `cacheDir/video-posters` (`VideoPosterCache`, JPEG 85, keyed by `videoPosterCacheKey`, bounded to 2000 files / 32 MiB) so a cold launch reads a tile instead of re-running `MediaMetadataRetriever`; the cache stores the pre-transformation frame and every read/write is best-effort. A trailing `VideoPosterTag` box inside the video itself is read before the disk cache and the retriever for first-frame requests (the tag is the item's own poster; a picked cover time still decodes), and a miss whose source the app can open RW is backfilled with the decoded first frame (failures remembered in memory, so a read-only file is not retried per tile).

## Key files
- com/vayunmathur/library/image/ImageLoader.kt
- com/vayunmathur/library/image/ImageRequest.kt
- com/vayunmathur/library/image/ImageResult.kt
- com/vayunmathur/library/image/MemoryCache.kt
- com/vayunmathur/library/image/DiskCache.kt
- com/vayunmathur/library/image/Transformation.kt
- com/vayunmathur/library/image/Size.kt
- com/vayunmathur/library/image/compose/AsyncImage.kt
- com/vayunmathur/library/image/compose/AsyncImageState.kt
- com/vayunmathur/library/image/compose/AnimatedImage.kt
- com/vayunmathur/library/image/coilcompat/CoilCompat.kt — Coil compat shim, not a target for new code
- com/vayunmathur/library/image/decoders/BitmapDecoder.kt
- com/vayunmathur/library/image/decoders/SvgDecoder.kt
- com/vayunmathur/library/image/decoders/VideoFrameDecoder.kt
- com/vayunmathur/library/image/decoders/VideoPosterCache.kt
- com/vayunmathur/library/image/fetchers/Fetcher.kt
- com/vayunmathur/library/image/fetchers/AssetFetcher.kt
- com/vayunmathur/library/image/fetchers/FileFetcher.kt
- com/vayunmathur/library/image/fetchers/ContentResolverFetcher.kt
- com/vayunmathur/library/image/fetchers/BitmapFetcher.kt
- com/vayunmathur/library/image/fetchers/ByteArrayFetcher.kt
- com/vayunmathur/library/image/util/BoundedRead.kt
- com/vayunmathur/library/image/util/PercentSizing.kt
- com/vayunmathur/library/image/util/Sha256.kt

## Verify (this module only)
```
./gradlew :library:image:compileDevKotlin
./gradlew :library:image:lint
```
