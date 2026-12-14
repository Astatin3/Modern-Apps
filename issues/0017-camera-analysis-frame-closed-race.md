# 0017 — Analysis frames are closed underneath their consumer during teardown

Status: fixed
Area: camera
Commit: 91f1c055c

## Symptom

Switching modes or leaving the camera logs consumer exceptions from the analysis stream:

```
E AnalysisImageSource: consumer threw
E AnalysisImageSource: java.lang.IllegalStateException: Image is already closed
E PhotoAnalyzer: java.lang.IllegalStateException: buffer is inaccessible
E AnalysisImageSource: java.lang.IllegalStateException: buffer has been freed
```

## Expected

A frame handed to the analysis consumer stays readable for the whole `onFrame` call; teardown waits
for or fences the in-flight consumer.

## Actual

`ImageAnalysisFrame` reads `image.width`/`image.planes` lazily, and `AnalysisImageSource.close()`
closes the `ImageReader` immediately, so a consumer running on the analysis executor dereferences an
already-invalidated image. The frame snapshot is taken at consumption time instead of at dispatch.

## Evidence

- Log lines above, captured on a Pixel 8a release build while switching Photo/Pano/Portrait.
- `camera/src/main/java/dev/astatin3/ma/camera/platform/camera2/AnalysisImageSource.kt`
  (`ImageAnalysisFrame`, `AnalysisFrameDispatcher.dispatch`, `close`).

## Fix

`AnalysisFrameDispatcher` hands frames to the consumer inside a `FrameDeliveryFence` (a `ReentrantLock`
around acquire/frame construction and the `onFrame` call); `close()` seals the fence before clearing
the listener and closing the reader, so an in-flight consumer finishes first. A delivery queued
before the seal closes its own frame without invoking the consumer, so every frame closes exactly
once on the success, rejected, dropped and sealed paths. `ImageAnalysisFrame` captures width, height,
timestamp, crop and planes eagerly instead of reading them lazily from a possibly freed `Image`.
`AnalysisFrameDeliveryFenceTest` pins the ordering (seal waits for a running consumer, queued
deliveries close unread, a sealed source refuses entries); `AnalysisImageSourceTest` and the QR tests
still pass.
