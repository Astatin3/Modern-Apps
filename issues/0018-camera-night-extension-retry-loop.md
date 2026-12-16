# 0018 — Night extension preview retries on every PHOTO entry and always falls back

Status: fixed
Area: camera
Commit: 0c8a0ca39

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

## Fix

The latch existed but could never hold: `CameraScreenEffects`' keyed `repeatOnLifecycle` effect
lists `useCamera2NightPreview` among its keys and its body called `clearCamera2NightFallback()`, so
setting the latch flipped a key, restarted the effect and cleared the latch in the same frame. The
night branch then re-composed over a session the lens cannot configure and the regular preview
stayed unregistered — a permanent black pane, not just latency.

The latch is now cleared only on a lens/mode change and by a `LifecycleEventObserver` on `ON_START`
(the one honest retry per resume); the keyed effect only tears down transient capture state.

Verified with night forced on (`onLuminance` low-light flag pinned, not part of the change): with
the clear back in the keyed effect the log shows `latch set` immediately followed by `latch
cleared`, no `TextureView` and no active camera client; with the fix the latch holds, the regular
preview binds and camera 0 stays `State: 2` streaming. Without the force, a dim-room launch
(`Camera2NightPreview: Camera2 NIGHT extension unusable for camera 0`) also streams.
