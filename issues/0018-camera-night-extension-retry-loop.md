# 0018 — Night extension preview retries on every PHOTO entry and always falls back

Status: open
Area: camera
Commit: —

## Symptom

In a dim room, every return to PHOTO mode attempts the Camera2 night extension, fails to configure,
and rebuilds the regular preview, adding latency and log noise to each mode switch.

## Expected

A lens whose night extension cannot configure is not retried on every entry; the failure is
remembered for the bind and the regular preview serves directly.

## Actual

```
I Camera2NightPreview: extension capture session configure failed
I Camera2Night: Camera2 extension preview failed for 0:PHOTO; regular preview serves this session
```

repeats once per PHOTO activation (three times in ~30 s of mode switching on a Pixel 8a), each time
tearing down and rebuilding the preview session.

## Evidence

- Release-build log on a Pixel 8a while switching Photo/Pano/Portrait in low light.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/Camera2NightPreview.kt` (extension configure +
  fallback path).
