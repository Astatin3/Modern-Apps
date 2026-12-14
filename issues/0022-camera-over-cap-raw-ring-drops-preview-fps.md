# 0022 — Over-cap RAW ring drops the whole preview to ~16 fps

Status: fixed
Area: camera
Commit: ad92ea5a1

## Symptom

On the OnePlus 5T the Photo viewfinder runs at ~16 fps instead of ~30 fps, and mode taps feel
sluggish. The same lens shows a full-sensor RAW ring beside the preview.

## Expected

A live preview at the display rate; an optional feature (RAW night ring) never costs the whole
stream combination its frame rate.

## Actual

`StreamSelection.selectRawRingSize` capped the RAW ring at `MAX_RAW_RING_PIXELS` but fell back to the
*smallest over-cap* RAW size when nothing fit. This HAL advertises only `4656x3496` RAW
(~32 MB/frame, ~1 GB/s at 30 fps), so profile 0 always configured a full-sensor RAW ring and the HAL
throttled the entire session combination to ~16 fps.

## Evidence

- `dumpsys gfxinfo`: 8 frames / 0.5 s ≈ 16 fps; logcat configure line showed
  `raw=FrameSize(4656x3496)/RAW_SENSOR`.
- With the RAW ring forced off, the same session held ~30 fps (`raw=null/null`), isolating RAW
  bandwidth as the limiter.
- After the fix: `raw=null/null ring=2592x1940 analysis=1280x960`, 152 frames / 5 s ≈ 30.4 fps over
  a 30 s stay-awake run; Slo-Mo preview and a 7.0 MB recording still work.

## Fix

An over-cap-only RAW stream now yields no RAW ring; night capture falls back to the existing YUV
path. Devices that advertise a capped RAW size keep RAW night. Unit test
`StreamSelectionTest` pins both directions.
