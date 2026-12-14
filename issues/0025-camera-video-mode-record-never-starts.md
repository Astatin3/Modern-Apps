# 0025 — Video, Cinematic and Timelapse recording never starts

Status: fixed
Area: camera
Commit: 55894b42a

## Symptom

In Video or Cinematic mode (and with the hardware shutter) the record press does nothing on a
OnePlus 5T: the live viewfinder stays up, the button stays an idle red circle, no timer appears, no
file is written and no error is shown. Slo-Mo records normally. Reproduced from a cold start on the
release build.

## Expected

The press starts a take, the timer pill runs and stopping saves the video.

## Actual

`startRecording()` armed the pending recording and then tore the preview session down to hand the
camera to the engine:

1. `camera2RecordingState.engine = engine`, `startPending = true`, `recordingActive = true`
2. `teardownSession()` — which stops any live engine (`if (engine != null) stopCamera2Recording()`)
3. `stopCamera2Recording()`'s `startPending` branch cancels the just-armed take, deletes the cache
   file and clears `recordingActive`

So every press was a complete no-op. The recording preview never mounted, so no surface was ever
registered, and nothing was logged because no failure path ran.

## Evidence

Temporary diagnostics in `CameraVideoRecording.kt` on the release build (removed before the fix
commit):

```
I Camera2Recorder: DIAG press countdown=0 isRec=false cam2Rec=false timer=0 mode=VIDEO
I Camera2Recorder: DIAG startRecording armed tier=FHD file=/data/user/0/.../cache/VID_20261214_134605_296.mp4
   (no DIAG surface= line: the recording preview never registered a surface)
I Camera2Recorder: DIAG press countdown=0 isRec=false cam2Rec=false timer=0 mode=VIDEO
```

`dumpsys media.camera` kept the same single preview client across the press (no teardown/reopen),
matching the cancel path.

## Fix

`teardownSession()` now runs before the recording state is armed, so it only stops the previous
preview session and never the new take. A 3 s watchdog also aborts a pending start whose recording
preview publishes no surface — previously such a start latched `recordingActive`, so every later
press only cancelled it and the record button stayed dead until the process restarted.

Verified on the OnePlus 5T (release APK): Video-mode press shows the red stop square and a running
timer, and the take saves.

All three video-type modes were then exercised on the device: Video (10-minute take),
Cinematic and Timelapse each started with a running timer and saved their file
(`VID_20261214_134933_600.mp4`, `CINE_20261214_140111_626.mp4`, `TL_20261214_140140_922.mp4`),
and the camera module's recording unit tests pass.
