# AGENTS.md — library/media/ (':library:media')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/media/` + allowed shared modules. Do not root-scan.

- Gradle: :library:media / dir: library/media/
- Package roots present: (audio codecs + MP4 poster tag — one package, pure Kotlin/Java)
- Entry files: OpusTranscoder.kt (no MainActivity/Route — library)
- Deps: (none)
- Metadata: metadata_data/library-media.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Pure-JVM media plumbing — Opus encode/remux/tag (Ogg), PCM buffers, polyphase resampling, Vorbis comments, frame sharpness scoring (`SharpnessScore`), and the trailing MP4 poster box (`VideoPosterTag`). Used by music/cast/communicate recording and playback paths, and by camera/gallery for video thumbnails and key frames.
**How to use:** Transcode via `OpusTranscoder`, remux via `OpusRemuxer`, tag via `OggOpusTagger` + `VorbisComments`; resample with `PolyphaseResampler`; read/append a video's embedded JPEG poster with `VideoPosterTag.read`/`append`. The box's flag bit 1 (`motionPhoto`) marks a clip as a Motion Photo take: the camera writes it and the gallery reads it back to present the clip as a photo. Passing `keyFrameMs` to `append` writes the generation-2 layout (its own usertype and version, plus a big-endian i64 time), so the poster's frame time travels with the clip; generation-1 boxes read back with `keyFrameMs = null`.
**Entry points:** `OpusTranscoder.kt` → `OpusRemuxer.kt` → `OggOpusTagger.kt`; `VideoPosterTag.kt` for poster boxes.
**Gotchas:** Container/poster helpers stay pure Java/Kotlin (`java.io`/`java.nio`, no Android media APIs) so they run in JVM unit tests; only the Opus remux/tag path touches `android.media`.

## Key files
- com/vayunmathur/library/media/OpusTranscoder.kt
- com/vayunmathur/library/media/OpusRemuxer.kt
- com/vayunmathur/library/media/OggOpusTagger.kt
- com/vayunmathur/library/media/OggStreamWriter.kt
- com/vayunmathur/library/media/OpusHead.kt
- com/vayunmathur/library/media/PcmBuffers.kt
- com/vayunmathur/library/media/PolyphaseResampler.kt
- com/vayunmathur/library/media/VorbisComments.kt
- com/vayunmathur/library/media/ByteArrayMediaDataSource.kt
- com/vayunmathur/library/media/VideoPosterTag.kt — trailing ISO-BMFF `uuid` box: version/flags/JPEG payload (generation 1) or version/flags/keyFrameMs/JPEG (generation 2), EOF-only tolerant reader for both, append with truncate-on-failure; also the shared retriever-rotation decision
- com/vayunmathur/library/media/SharpnessScore.kt — variance of the 4-neighbour Laplacian over luma, the focus ranking the camera uses to pick a motion take's key frame

## Verify (this module only)
```
./gradlew :library:media:compileDevKotlin
./gradlew :library:media:testDebugUnitTest
./gradlew :library:media:lint
```
