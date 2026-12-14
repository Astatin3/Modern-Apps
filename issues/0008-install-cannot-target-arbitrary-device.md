# 0008 — ./install could not target a device that is not a Pixel 8 or Pixel 9

Status: fixed
Area: install
Commit: 5d559aae5

## Symptom

With only a Pixel 8a attached, every `./install` invocation failed: the device argument is mandatory
and `8` matches model `Pixel_8` exactly.

## Expected

An explicit serial targets one connected device.

## Actual

`DEVICE_HINT` was restricted to `8|9|watch`; `Pixel_8a` matches none of them, so the script exited
with "No connected device matching '8' found".

## Evidence

- `install` device-selection block (pre-fix model comparisons).

## Fix

`--device=<serial>` is now accepted and matched against connected serials before the model cases;
the `8`/`9`/`watch` allowlist check was removed while bare numbers other than 8/9 still error.
Help text and the root `AGENTS.md` line document it.

Verified: `bash -n install` exit 0; `./install --dry-run --device=3C021JEKB11254 camera gallery`
prints the target serial and both modules, exit 0; `./install --dry-run 9 camera` still fails with
the no-matching-device error.
