# 0014 — Slo-Mo preview freezes when the encoder surface is never consumed

Status: fixed
Area: camera
Commit: 7ba7872b3

## Symptom

On a OnePlus 5T (Android 15), entering Slo-Mo shows the viewfinder for a moment and then it freezes
(stale frame); the mode cannot be used for preview. Part of the "camera freezes after button
inputs" report in 0002.

## Expected

The Slo-Mo viewfinder streams at the high-speed rate continuously, before and after recording.

## Actual

The constrained high-speed capture session is configured with the encoder input surface from
`Camera2RecordingCore.prepareEncoderSurface()` as a required output, but the codec is never started
and no drain runs until record is pressed. Frames written into the unstarted encoder fill its input
buffer queue, the camera HAL stalls, and the preview stops updating while the camera client stays
open.

## Evidence

- `adb shell dumpsys gfxinfo dev.astatin3.ma.camera` — `Total frames rendered` froze (66 → 66 over
  3 s) after tapping video toggle then Slo-Mo.
- `adb shell dumpsys media.camera` — `Device 0 is open`, `Request ID counter: 1`,
  `captureIntent VIDEO_RECORD`, `aeTargetFpsRange [120 120]`: the session was configured and one
  repeating request submitted, but no frames flowed.
- Code: `Camera2RecordingCore.kt` (`prepareEncoderSurface`, `startVideoCodec`, `startDrain`) and
  `Camera2SloMoPreviewSession.kt` (preview opened the high-speed session with the encoder surface
  before any drain existed).

## Fix

`Camera2RecordingCore` now starts the codec once (`videoCodecStarted`) and runs a preview drain for
the life of the preview: encoded output buffers are recycled and the one-time
`INFO_OUTPUT_FORMAT_CHANGED` format is remembered. `startDrain()` stops the preview drain, replays
the remembered format into the new muxer, and starts the recording drain unchanged (slo-mo PTS
synthesis and EOS intact). `Camera2SloMoPreviewSession` starts the preview drain as soon as
`prepareEncoderSurface()` succeeds and releases it with the session.

Verified on the OnePlus 5T release build: Slo-Mo preview `Total frames rendered` advanced 115 → 206
and 553 → 615 over 3 s samples (including after a rebuild), a 3 s recording saved a 6.9 MB H.264
file (1280x720, 332 frames, 11.07 s stretched playback), and no camera client remained open
afterwards. Unit tests: `./gradlew :camera:testDevUnitTest` (adds `PreviewDrainHandoffTest`).
