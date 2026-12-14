# 0024 — A working Slo-Mo recording is rejected after frame drops

Status: fixed
Area: camera
Commit: c38dcc68e

## Symptom

Recording a 3 s Slo-Mo clip on a OnePlus 5T ends with the retryable "recording failed" error and no
saved file, although the staged file is a correct slow-motion clip.

## Expected

The clip is saved (296 frames at 4x slowdown) and the viewfinder returns for the next recording.

## Actual

```
D Camera2SloMoPreview: read-back frames=296 firstPtsUs=0 lastPtsUs=9833333 spanUs=9833333
  effectiveFps=30.000001 capture=120 playback=30 wallMs=3083 -> false
D Camera2SloMoPreview: slo-mo finalized readable=true stretchedOk=false wallMs=3083
I SloMo: Camera2 slo-mo failed for 0:SLOW_MO; showing retryable bind error
```

`SloMoStretchMath.isStretched` requires the PTS span to reach 80 % of `wallDuration * captureFps /
playbackFps` (12.33 s here). The device captured 296 frames in 3.08 s (~96 fps against a 120 fps
operating point), so the span is 9.83 s — 79.7 % of nominal — and the clip is discarded even though
it plays 3.19x slow.

## Evidence

- Log lines above (read-back + finalize + fallback latch) on the release build.
- Muxed PTS are synthesized at `1 / playbackFps` per captured frame
  (`SloMoTimestampStretch.playbackPtsUs`), so playback spacing is correct by construction; only the
  span gate is wrong.

## Next steps

Gate on a minimum real slowdown (span `>= 2 x wallDuration`) instead of the nominal capture rate, so
expected high-speed frame drops pass while a realtime capture still fails; pin both directions in the
`SloMoStretchMath` tests and verify a 3 s recording saves on device.

## Fix

`SloMoStretchMath.isStretched` no longer compares the PTS span against a fraction of the nominal
capture rate. A clip is stretched when its PTS span is at least `MIN_SLOWDOWN_FACTOR = 2.0` times the
wall duration and the effective fps (`frames / span`) stays within tolerance of `playbackFps`; the
unused `captureFps` parameter was removed and its sole caller migrated. `SloMoStretchMathTest` pins
the device numbers (296 frames / 3.083 s passes), and a realtime span, a 0.5x span and an
off-playback effective fps all fail.

Verified on the OnePlus 5T (release APK): two consecutive 3 s Slo-Mo takes logged
`effectiveFps=30.0 ... -> true` and `slo-mo finalized readable=true stretchedOk=true`, and saved
`SLOMO_20261214_132757_095.mp4` (6.68 MB) and `SLOMO_20261214_132814_355.mp4` (6.60 MB) into
MediaStore.
