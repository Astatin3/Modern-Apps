# 0064 — Video saves decode and score frames for the poster, then fsync the file

Status: open
Area: camera
Commit: —

## Symptom

A video save (and a Motion Photo take, which is a video save) keeps the IO thread busy after the
muxer has finished, and writes stall on a synchronous fsync.

## Expected

One synchronously-decodable frame is enough for the poster box.

## Actual

`VideoPosterEmbedder` samples `SCORE_SAMPLES = 8` frames with `OPTION_CLOSEST`, allocates a
`width*height` `IntArray` per frame for a Laplacian variance, then decodes/scales the winner and
retries the JPEG up to four times. `VideoPosterTag` then calls `raf.fd.sync()` after writing the
box, so every video save pays a synchronous flush of the whole just-muxed file.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/data/VideoPosterEmbedder.kt` — the scoring loop,
  `sharpestFrameMs`, the retry loop.
- `library/media/src/main/java/com/vayunmathur/library/media/VideoPosterTag.kt` — `raf.fd.sync()`.
- Caller: `data/CameraSaveRouting.kt`.

## Notes

Fix direction: use the first sync frame (`OPTION_CLOSEST_SYNC`) as the poster, or sample two at
160 px; drop the fsync (the rollback path does not need durability). The `likely` label covers the
magnitude: the number of decodes is verified, their cost is not measured.
