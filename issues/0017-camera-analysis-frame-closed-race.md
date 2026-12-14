# 0017 — Analysis frames are closed underneath their consumer during teardown

Status: open
Area: camera
Commit: —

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
