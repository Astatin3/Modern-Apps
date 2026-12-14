# 0024 — A working Slo-Mo recording is rejected after frame drops

Status: open
Area: camera
Commit: —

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
