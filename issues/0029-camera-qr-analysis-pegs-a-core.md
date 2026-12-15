# 0029 — The QR/barcode analysis thread pegs a CPU core while the viewfinder is idle

Status: fixed
Area: camera
Commit: 039da4fda8

## Symptom

Found while verifying 0028. With the camera open on the plain PHOTO viewfinder, pointing at an
unremarkable wall, the `Camera2Analysis` thread runs at about 96% of a core continuously.

## Expected

Barcode scanning in the background should be a small fraction of a core when no code is in view; the
phone should not heat up from an idle viewfinder.

## Actual

```
$ adb shell top -H -b -n 2 -d 2 -p $(adb shell pidof dev.astatin3.ma.camera)
  TID USER         PR  NI VIRT  RES  SHR S[%CPU] %MEM     TIME+ THREAD
21547 u0_a290      20   0  14G 214M  51M R 96.4   2.7   2:18.71 Camera2Analysis dev.astatin3.ma.camera
```

A thread dump at the same moment shows the thread inside ZXing:
`com.google.zxing.oned.OneDReader.doDecode` → `com.google.zxing.MultiFormatReader.decodeInternal`.

## Repro

1. Launch `dev.astatin3.ma.camera`, leave the plain PHOTO viewfinder open with no barcode in view.
2. `adb shell top -H -b -n 1 -p $(adb shell pidof dev.astatin3.ma.camera)` — `Camera2Analysis` near 100%.

## Evidence

- `platform/QrBarcodeScanner.kt` sets `POSSIBLE_FORMATS` to `QR_BARCODE_FORMATS`, `TRY_HARDER` and
  `ALSO_INVERTED`, and `onAnalysisFrame` re-attempts a full decode every `QR_SCAN_INTERVAL_MS = 250L`
  on the 2x2-subsampled luma of a 1080p frame (`PhotoAnalyzer`/`QrBarcodeScanner` hints from 91f1c055c).
  `TRY_HARDER` plus the inverted retry makes one attempt cost on the order of a tenth of a second on
  this SoC, so 4 attempts/s saturate the analysis executor.
- Not currently a jank source: UI frame stats stay at 0.33% janky (see 0028), so this is a
  battery/thermal cost and a risk for long recordings, not the freeze itself.

## Candidate fix (not implemented)

- Skip the decode when the luma is nearly identical to the last attempted frame (a small signature
  comparison), so a static scene costs almost nothing and a code entering the frame triggers a scan;
  and/or drop `ALSO_INVERTED` (stock cameras do not scan inverted barcodes) and raise the interval.

## Fix

The core peg was not one cost but two, both on the analysis thread, and the dump above caught only
the scanner half:

- `PhotoAnalyzer` converted every Motion-Photo frame (1.2 MP) to ARGB inline, with a per-pixel
  `ByteBuffer.get` and a `duplicate()` per sample in `Yuv420ToArgb` — about a full core by itself.
  `Yuv420ToArgb` now reads plane rows in bulk with integer BT.601 math, and `MotionFrameCopy` copies
  planes on the analysis thread and converts them on one shared worker (dropping a frame while one is
  in flight).
- The scanner ran ZXing with `TRY_HARDER` (the 1D readers then scan every row) and live PDF417 (its
  detector alone was about a third of a core at 4 Hz). `TRY_HARDER` is gone and PDF417 is no longer
  scanned live; QR, Aztec, DataMatrix and the retail 1D formats stay, still at 250 ms.

Measured on the same device/build path (`adb shell top -H`, viewfinder idle on a wall):

| | before | after |
|:--|--:|--:|
| `Camera2Analysis` | 100% | 21% |
| `MotionFrameCopy` | — | 25% (the conversion, off the delivery path) |

The delivery path is no longer blocked, so the Motion-Photo ring fills at its 8 fps cadence instead
of a few frames per shot (see 0031).
