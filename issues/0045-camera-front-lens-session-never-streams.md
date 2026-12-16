# 0045 — The front camera never streams: its session configures and is torn down

Status: fixed
Area: camera
Commit: 0c8a0ca39

## Symptom

Found while verifying 0044. Switching the camera to the front lens leaves a black pane: the preview
never appears, no error is shown, and the pane stays black until the app is closed. Starting the app
with the front lens already selected does the same.

## Expected

The front viewfinder streams at the sensor rate, like the back one, and a front capture works.

## Actual

The front session reaches `configure` and starts streams, then the camera device is closed about
0.5 s later; the app retries through `runSessionBindWithBackoff` and the pane stays black. Both with
and without the 0044 frame-rate pin, so the pin is not the cause. On the back camera the RAW ring is
`null` and the YUV ring `null` while Motion Photo is on; the front session in the same state still
carries a RAW ring.

## Repro

OnePlus 5T (`36b33e7b`, Android 15, arm64-v8a), Motion Photo on (250 ms), PHOTO mode.

1. Back camera streaming.
2. Tap Flip camera (bottom right).
3. The pane goes black; `dumpsys media.camera` shows an empty `Active Camera Clients` list.

The same happens if the front lens is the remembered lens at launch (`am start` shows the front's
configure line and then no open client).

## Evidence

- App log (`Camera2Session`, release build): `configure attempt gen=0 reuse=false hw=3 preview=set
  jpeg=FrameSize(width=4608, height=3456) jpegR=null ring=null raw=FrameSize(width=2328,
  height=1748)/RAW_SENSOR analysis=FrameSize(width=1280, height=960) motion=set
  caps=[0, 1, 2, 5, 6, 4, 7, 3]` — five outputs (preview 1440x1080 YUV, JPEG, RAW ring, analysis,
  1920x1080 PRIVATE encoder surface).
- HAL log for camera 1, right after the streams start:
  `QCamera: close_camera_device: camera id 1`, `mm-camera: isp_util_forward_event_to_internal_pipeline:
  isp pipeline not support this stream identity 50006`, `Camera3-Device: disconnectImpl`.
- `dumpsys media.camera` after the flip: no active camera client (camera 1 opened and was closed);
  the back camera in the same build keeps `Camera ID: 0 … State: 2` streaming.
- A/B: with `applyPreviewParams` not writing `CONTROL_AE_TARGET_FPS_RANGE`, the front session fails
  the same way (configure line identical, device closed), so this predates 0044.
- Lens characteristics: the front advertises `[10 15]`, `[10 20]`, `[7 24]`, `[24 24]`, `[7 30]`,
  `[30 30]`, `[10 30]` and `caps=[0, 1, 2, 5, 6, 4, 7, 3]`.

## Notes

The front is the only lens that configures a RAW ring in this state, and the only one whose session
dies right after `configureStreams`. The back camera's previous RAW-ring failure (0022) was a
bandwidth problem on an over-cap full-sensor ring; the front ring here is 2328x1748, under the cap,
so `StreamSelection.selectRawRingSize` keeps it. The next step is to isolate the stream: retest the
front with the RAW ring excluded (`StreamSelection` / `supportsYuvRingReprocess`), then with Motion
Photo off (no encoder surface), and check whether the remaining combination streams. If the RAW ring
is the trigger, the fix likely belongs beside 0022's: only configure a RAW ring when the lens
actually needs it (and never on the front, whose ring frames are only used by Night-class paths).

## Root cause (found while fixing 0018)

The RAW ring was innocent. The front's five-output configure is unchanged in the fixed build and the
session streams:

```
Camera2Session: configure attempt gen=0 reuse=false hw=3 preview=set jpeg=FrameSize(width=4608, height=3456)
  jpegR=null ring=null raw=FrameSize(width=2328, height=1748)/RAW_SENSOR analysis=FrameSize(width=1280, height=960)
  motion=set caps=[0, 1, 2, 5, 6, 4, 7, 3]
Camera2Preview: preview geometry view=1080x1440 stream=1440x1080 sensor=270 display=0 rel=270
  textureRel=0 textureK=1.0x1.0 textureT=0.0x0.0 displayed=1080.0x1440.0 scale=1.0
dumpsys media.camera: (Camera ID: 1, ... State: 2 ... Client Package Name: dev.astatin3.ma.camera)
```

What the earlier evidence actually showed was the NIGHT extension probe, not the preview: in a dim
room the front (like the back) fails `Camera2NightPreview`'s probe (`extension 4 not in
supportedExtensions for camera 1`), the probe opens and closes camera 1 for its extension session —
that is the `close_camera_device: camera id 1` / `isp pipeline not support this stream identity` /
`disconnectImpl` in the HAL log — and the fallback latch was then cleared in the same frame by
`CameraScreenEffects` (0018), so the regular preview never re-bound and no client stayed open. The
pane was black on both lenses in a dim room; the front just made it look lens-specific.

## Fix

Same change as 0018: the night-extension latch is no longer cleared from the effect keyed on the
preview-branch flags. Verified on the OnePlus 5T release build: flip to the front, the session
streams (`Camera ID: 1 ... State: 2`, correct `sensor=270` portrait geometry), the night probe falls
back once, and a shutter press saves a new capture.
