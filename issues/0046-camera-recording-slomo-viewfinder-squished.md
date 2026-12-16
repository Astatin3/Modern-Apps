# 0046 — The recording and slo-mo viewfinders stretch the stream into the view box

Status: fixed
Area: camera
Commit: 0c8a0ca39

## Symptom

While a video recording runs, and throughout Slo-Mo, the viewfinder image is stretched
non-uniformly: the same scene looks noticeably wider/taller than it does in the idle preview of
the same mode, and objects lose their proportions. Switching mode or aspect ratio can leave it
looking right again, so it reads as an intermittent "the camera stream is squished" glitch.

## Expected

Every live viewfinder surface shows the stream at its true aspect, cropped to cover the view box,
exactly like the regular preview.

## Actual

`Camera2RecordingPreview` and `Camera2SloMoPreviewSession` pinned their stream's buffer with
`PreviewSurfaceBridge.setDefaultBufferSize` but never installed the fill transform, so the
TextureView stretched the buffer to its box:

- Video mode's preview box is 3:4 (`CameraScreenState.previewAspectRatio` is `3f / 4f` for every
  non-PHOTO/PORTRAIT mode) while the recording preview stream is the recording tier capped at
  1920x1080 (`RECORDING_PREVIEW_MAX_WIDTH/HEIGHT`) — a 16:9 stream in a 3:4 box.
- The slo-mo HFR point on this device is 1280x720 16:9 (`HighSpeedSelection.size`), in the same
  3:4 box.

A featureless scene hides it completely, which is why it looked "fine" on a dark ceiling in earlier
device runs; it is glaring on any scene with structure.

## Repro

OnePlus 5T (`36b33e7b`, Android 15, arm64-v8a), release build, Video family.

1. Video mode, start a recording: the viewfinder is stretched (no `Camera2Preview: preview geometry`
   line exists for the recording surface, i.e. no transform was installed).
2. Slo-Mo mode: the same, with a 720p HFR stream.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/Camera2RecordingPreview.kt` (before): the
  `Available`/`SizeChanged` branches called `bridge.setDefaultBufferSize(size.width, size.height)`
  only — `setPreviewStream` (which pins and applies `PreviewTransform.computeTextureAffine`) was
  never called.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/Camera2SloMoPreviewSession.kt` (before): the same
  for `selection.size`.
- Preview box vs stream after the fix, release log: recording
  `preview geometry view=1080x1440 stream=1920x1080 ... textureK=1.0x1.3333334 textureT=0.0x-240.0`
  and slo-mo `view=1080x1440 stream=1280x720 textureK=1.0x1.3333334` — the non-identity vertical
  cover factor plus the -240 px offset is the crop that replaces the stretch.

## Fix

Both viewfinders now pin through `PreviewSurfaceBridge.setPreviewStream(size, sensorOrientation,
facing)`, the same path the live preview uses: the bridge pins the buffer to the stream size and
installs the centre-crop FILL transform. `Camera2RecordingState` carries
`previewSensorOrientationDegrees`/`previewLensFacing` (set from the recording plan next to
`previewStreamSize`), and `Camera2SloMoPreviewSession` keeps the characteristics snapshot its
selection was planned for.
