# 0019 — Release installs fail on devices without fs-verity support

Status: open
Area: tooling
Commit: —

## Symptom

`./install release --device=36b33e7b camera gallery` fails on a OnePlus 5T (Android 15):

```
Failure [INSTALL_FAILED_BAD_SIGNATURE: Failed to enable fs-verity to verify with idsig:
java.io.IOException: Failed to enable fs-verity on /data/app/vmdl…/base.apk: Inappropriate ioctl for device]
Install complete: 0/2 succeeded, 2 failed.
```

## Expected

The install script falls back to a plain session install when the device rejects the `.idsig`
sidecar, since fs-verity is only needed for preinstalled MAOS system apps.

## Actual

`install` always stages `<apk>.idsig` and aborts the module when PackageManager rejects the fs-verity
request; there is no opt-out. Workaround used: `adb install -r -g <module>/build/outputs/apk/release/<module>-release.apk`.

## Evidence

- Command output above; the same APKs install fine with `adb install`.
- `install` lines 600–624 stage the sidecar unconditionally.
