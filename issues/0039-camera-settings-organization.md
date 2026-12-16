# 0039 — Camera settings are an ungrouped stack of rows

Status: fixed
Area: camera
Commit: 8d6d69796

## Symptom

The camera's settings page reads as a flat pile: nine sections in save order, several of them a
single switch whose section title repeats the row's own description, with motion-photo rows mixed
in among image-processing toggles and the codec/audio pickers sitting between the save location and
the selfie switch. Nothing groups the rows by what they affect.

## Expected

Sections named for the thing they configure, in a stable order that follows the capture pipeline
(output → photo → motion photo → video → processing → privacy), with one section per topic and no
section whose title duplicates the only row inside it.

## Actual

`ui/SettingsPage.kt` `CameraSettingsContent` stacks: `SaveLocationSection`, `CameraCodecSettings`
(codec, audio device), a `Selfie mirroring` section with one `SettingsSwitchRow` whose title is
"Mirror the front camera preview and saved selfies", `CameraPhotoFormatSettings`, a
`CameraPostProcessingSettings` block (noise reduction, edge sharpening, motion photo), and a
`Location` section.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/ui/SettingsPage.kt:150-365` — the stack.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraPostProcessingSettings.kt:40-70` — noise
  reduction, edge sharpening and motion photo as three sibling sections, motion photo last.
- `camera/src/main/java/dev/astatin3/ma/camera/ui/CameraCodecSettings.kt:40-140` — codec and audio
  device, two more sections, rendered before the photo rows.

## Fix

The page is now six titled sections, in the order a take is configured: Save location; Photos
(format, quality, selfie mirroring); Motion photo (pre-roll, clip length, frame rate); Video (codec,
audio input device); Processing (noise reduction, edge sharpening); Privacy (location tag). Each
topic's rows live in their own rows-only composable (`CameraPhotoFormatSettings`,
`CameraMotionPhotoSettings`, `CameraCodecSettings`, `CameraProcessingSettings`) and `SettingsPage`
owns the titles, so a section can be tested inside a plain `Column`.
`CameraPostProcessingSettings` is gone: `CameraProcessingSettings` replaces it with the two switches
it really held.

Verified: `:camera:testDevUnitTest` and `:camera:lint` green; the sections render in that order on
the test device.
