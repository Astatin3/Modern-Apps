# 0028 — The camera preview freezes for about a second, over and over

Status: fixed
Area: camera
Commit: deb6bc87d

## Symptom

The user reports the camera freezing "every other second": the live preview advances, then stops
for roughly a second, repeatedly, while the app stays responsive otherwise.

## Expected

The viewfinder keeps up with the sensor (30 fps on this device) and never stalls.

## Actual

The YUV reprocess ring's `ImageReader` ran out of buffers and stayed dry. Logcat (release build
`v2.6.12`, pid 17278, tag `YuvRingSource`, handler thread `Camera2Preview-BACK`) repeated about once
a second:

```
E YuvRingSource: acquireLatestImage threw
E YuvRingSource: java.lang.IllegalStateException: maxImages (9) has already been acquired, call #close before acquiring more.
    at android.media.ImageReader.acquireLatestImage(ImageReader.java:544)
    at dev.astatin3.ma.camera.platform.camera2.YuvRingOutput$$ExternalSyntheticLambda0.onImageAvailable(...)
W ImageReader_JNI: Unable to acquire a buffer item, very likely client tried to acquire more than maxImages buffers
```

## Repro

1. Launch `dev.astatin3.ma.camera` (`adb shell monkey -p dev.astatin3.ma.camera -c android.intent.category.LAUNCHER 1`), leave it on the plain PHOTO viewfinder.
2. `adb logcat -d --pid=$(adb shell pidof dev.astatin3.ma.camera) | grep 'already been acquired'` — about one per second.
3. `adb shell screenrecord --time-limit 8 /sdcard/cam.mp4` — 18 frames in 7.7 s, with frame gaps of
   0.90 s, 1.28 s, 1.52 s and 1.60 s.

## Evidence

- `platform/camera2/YuvRingSource.kt` (`YuvRingOutput.onImageAvailable`) acquires with
  `reader.acquireLatestImage()` and hands the frame to the listener on the reader's handler thread;
  `Camera2Session.onRingFrame` then posted the ring insertion to the session executor. Between the
  acquire and that posted offer the frame is owned by nobody, so the reader's pool
  (`ringReaderMaxImages(8) = 9`) could be fully acquired — and an `ImageReader` that cannot acquire
  a buffer never reaches the ring's eviction path, so nothing ever closed a frame and the pool stayed
  dry. The ring's `ReprocessRing.offer` evicts and the caller closes the oldest, which is the only
  thing that returns buffers.
- `ReprocessRing.kt` `RING_READER_HEADROOM = 1` left no room for a frame taken out of the ring by an
  in-flight capture (`captureFromRing`/`captureRawBurst` remove frames and keep them until the still
  or burst completes), so a shutter during a full ring could exhaust the pool the same way.
- Thread dump taken while the errors were repeating: `Camera2Preview-BACK` parked in
  `YuvRingOutput$$ExternalSyntheticLambda0.onImageAvailable`, i.e. the reader's own delivery thread
  was blocked, which back-pressures the HAL and the preview.
- Heap was not the cause: `dumpsys meminfo` showed 28 MB Java / 27 MB native.

## Fix

- Ring insertion now happens on the reader's handler thread: `Camera2Session.onRingFrame` /
  `onRawRingFrame` offer to the ring and close the evicted frame inline, so an acquired image is
  owned by the ring before the next delivery. Only the preview-metadata patch stays on the executor
  (`tryExecute`, so a shut-down executor drops the patch instead of throwing).
- All other ring readers take the same `ringLock`: `captureFromRing`/`captureRawBurst` selection and
  removal, `onPreviewResult`'s metadata patch, teardown's `drainAll`, and the `ringFrameCount`/
  `ringEvictedFrames` diagnostics. The lock is never held across a capture or encode.
- `RING_READER_HEADROOM` is 2 (pool = ring capacity + 2): one buffer for the frame being offered, one
  for a frame a capture pulled out while the ring refills. `ReprocessRingTest` now asserts the
  `>= capacity + 2` bound.

Verified on the OnePlus 5T (release APK, camera foreground for 30 s after a 6 s warm-up):

```
$ adb logcat -d --pid=$(adb shell pidof dev.astatin3.ma.camera) | grep -c "already been acquired"
0
$ adb logcat -d --pid=$(adb shell pidof dev.astatin3.ma.camera) | grep -c "Unable to acquire\|YuvRingSource"
0
```

Preview smoothness, same screen recording command as the repro: 74 frames in 8 s (was 18), largest
gap 0.85 s (was 1.60 s); `dumpsys gfxinfo dev.astatin3.ma.camera`: 1500 frames, 5 janky (0.33%),
p50 5 ms / p90 6 ms / p99 11 ms. A screenshot confirms the live preview renders.
