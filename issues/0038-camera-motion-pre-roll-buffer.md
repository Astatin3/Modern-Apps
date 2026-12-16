# 0038 — Motion photo never starts before the press: no pre-roll buffer

Status: fixed
Area: camera
Commit: a9e8fa3c9

## Symptom

A motion photo's clip begins at the shutter press, so with a 250 ms setting the photo's moment sits
at the start of the clip. The user wants the clip to straddle the press: half buffered before it,
half recorded after.

## Expected

While Motion photo is enabled and the device can afford it, keep the last N/2 of the clip window in
memory (encoded or pre-encoded frames) so that pressing the shutter produces a clip that starts
N/2 before the press and ends N/2 after it. Off by default; on devices without the headroom the
current press-start behaviour stays.

## Actual

`platform/Camera2MotionPhotoSession.kt` attaches the encoder surface to the repeating request at
press time (`startMotionPhotoRecording`) and stops after the timed window; nothing is buffered
before the press. The in-session path already keeps the encoder input surface alive so the stall is
gone (issue for that is closed); buffering a rolling window is the next step.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/platform/Camera2MotionPhotoSession.kt` —
  `MotionPhotoEncoderSurface`, `SessionMotionPhotoRecorder`, `MotionPhotoTakeLifecycle`; recording
  starts on press.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/RecordingPlan.kt` — plan gating for the
  in-session path; a buffered window must obey the same plan (and the AVC/UHD exclusion).

## Notes

- Two viable designs, both need measurement: (a) encode continuously into a ring of `MediaCodec`
  output buffers, discarding all but the last N/2 ms, then mux from the ring on press; (b) keep the
  encoder stopped and buffer raw frames (YUV/`Image` + timestamps) from a second less-demanding
  stream — cheaper codec-wise, costlier in memory and copy time.
- Memory: 250 ms at 1080p30 HEVC ≈ 8 frames; buffer sizes must be read from the codec
  (`getOutputFormat`/`getInputBufferSize`), not assumed. Gate on real free memory at bind.
- Must not regress the current guarantee: the viewfinder never blanks on press.
