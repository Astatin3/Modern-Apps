# 0026 — Long recordings abort when the display sleeps (the video is streamed to disk, not in memory)

Status: fixed
Area: camera
Commit: 55894b42a

## Symptom

The user reports that the camera fails to record very long videos and suspects the take is buffered
in memory instead of being written to disk while recording.

## Expected

A take runs until the user stops it, regardless of the screen timeout, and the file grows on disk as
it records.

## Actual

1. Nothing in the camera module held the screen on (`FLAG_KEEP_SCREEN_ON`/wake lock: no match in
   `camera/src/main`). When the system screen timeout elapsed during a take the display slept and
   the OS disabled the camera:

   ```
   I Camera2Preview: camera open error 3
   I Camera2Preview: openCamera failed for 0: CAMERA_DISABLED (1): connectHelper:2612: Camera "0" disabled by policy
   ```

   The engine surfaced that as an error and the recording ended early. After such an abort the
   pending-start state could also wedge the UI in "Camera couldn't start" until the app was
   relaunched (now covered by the watchdog from 0025).

2. The in-memory theory does not hold. The engine muxes into a cache file with
   `MediaMuxer(outputFile.absolutePath, MUXER_OUTPUT_MPEG_4)` and the drain threads write encoded
   samples as they arrive; saving copies that file stream-to-stream
   (`file.inputStream().copyTo(os)` in `MediaStoreSaver.saveVideoFile`/`saveVideoFileToUri`). Only
   stills and the small Motion-Photo clip are held in memory (and even those are written through
   temp files).

## Evidence

Measured on the OnePlus 5T with a release APK, screen timeout 30 s and USB stay-awake off, while a
single Video-mode take ran for 10 minutes:

| Sample | Cache file on disk | Java heap | Native heap |
|---|---|---|---|
| 50 s | 125 MB | — | — |
| 3.5 min | 337 MB | ~7 MB | ~79 MB |
| 10 min | 1.06 GB | ~14 MB | ~74 MB |

`dumpsys power` reported `mWakefulness=Awake` 45 s and 3.5 min into the take, past the 30 s timeout.
Stopping saved `VID_20261214_134933_600.mp4`: 1,067,372,902 bytes, MediaStore `duration=607772` ms
(10 min 7.8 s), cache copy deleted afterwards, crash buffer empty, no leftover camera clients.

## Fix

`CameraScreen` holds `FLAG_KEEP_SCREEN_ON` while any recording flag (`isRecording`,
`camera2Recording`) is set and clears it on stop/dispose.

## Notes

Storage ceiling, not memory: FHD records at a 25 Mbps base bitrate (~190 MB/min), the take is staged
in `cacheDir` and then copied into MediaStore, so a long take needs roughly twice its size in free
space. A direct-to-MediaStore muxer (`MediaMuxer(FileDescriptor)`) would remove the double space but
would also have to rework the SAF and timelapse-remux paths; not done here.
