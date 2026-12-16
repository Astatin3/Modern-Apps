# AGENTS.md — camera/ (':camera')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `camera/` + allowed shared modules. Do not root-scan.

_Install: ./install camera (dev by default)._
- Gradle: :camera / dir: camera/
- Package roots present: ui, domain, platform, data, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt (`Route.Camera` / `Route.Settings`), ui/WearMainActivity.kt
- Deps: :library:ml, :library:wearlink, :library:log, Wear Compose (material + foundation)
- Metadata: metadata_data/camera.md (present)
- Rust: yes / screenshotTest: yes (phone + large-tablet preview-rendered over a screenshot-only fake viewfinder scene)

## Overview
**Purpose:** The most featureful open-source camera app — usable as the system camera and from the lockscreen. 100% offline.
**Key features:**
- Photo + video capture on a direct Camera2 implementation (`platform/camera2/` driver, sessions, extension and high-speed sessions) with per-mode sessions: single, portrait, night, slo-mo, video
- Panorama stitching + night-burst alignment in the native Rust `camera_stitch` engine
- Photo-sphere capture: guide waypoints spaced from the active lens's measured FOV at 40% overlap (rows reach the poles), heading/pitch from the fused rotation-vector sensor (gyro dead reckoning, then accelerometer+magnetometer, as fallbacks), stitch seeded with the HAL focal length, and output rendered onto a full 360×180 equirect canvas whose GPano XMP describes that sphere (Google Photos renders it as a sphere)
- Portrait mode with on-device segmentation (MediaPipe selfie + MODNet matting on a Vulkan compute runtime, `.maml` assets)
- QR/barcode scanning (zxing) and optional GPS geotagging written into EXIF
- Motion Photo: with the setting on, a plain PHOTO shutter records one fixed-length (1/3/5 s) silent MP4 in the live preview session (no camera teardown, viewfinder keeps streaming) instead of taking a still — no JPEG, no trailer; the clip lands as `VID_<timestamp>.mp4` and ordinary galleries play it as a video. With **Buffer before the press** on (`camera_motion_pre_roll`), half the clip is recorded before the press: the encoder runs while Motion Photo is on and the take starts from its ring
- Top-bar pickers: flash (Off/Auto/On via menu, long-press torch), aspect (4:3/16:9/1:1 menu), timer (Off/1/3/5/10 s menu), and one resolution menu per mode family — video lists real encoder+HAL resolution/fps combinations, PHOTO/PORTRAIT list real JPEG still sizes; choices persist in `data/CameraSettings.kt` and default to the highest supported (panorama/photosphere and slo-mo have no resolution menu)
- Settings page is grouped by topic, each section a title over rows-only child composables: Save location; Photos (Photo format, JPEG quality — 100/95/90/85/80, default 95 — and selfie mirroring); Motion photo (pre-roll, clip length, frame rate); Video (codec, audio input device); Processing (noise reduction, edge sharpening); Privacy (location tag). JPEG quality applies to HAL JPEG requests and every software JPEG producer (processed stills, night merge, panorama frames/stitch, video snapshots, AVIF EXIF carrier)
**Architecture / data-flow:** Single-screen `ui/CameraScreen` + `platform/CameraViewModel` over per-mode `platform/` session objects on the `platform/camera2/` driver; `domain/` holds pure lens-selection logic, `platform/` capability queries; heavy work (stitch, night align, bokeh) goes through Rust JNI (`platform/StitchNative`) and lands in MediaStore via `data/MediaStoreSaver`. `onCreateBeforeContent` only honors the `ACTION_IMAGE_CAPTURE` capture-for-result intent; `Content()` sits behind a camera+mic permission gate.
**Lens selection:** `platform/LensSelector.enumerateLenses` feeds `domain/LensDiscovery` with every top-level camera id plus each logical camera's `getPhysicalCameraIds()` sub-cameras (validated against their stream-configuration maps); the Camera2 preview always opens the facing's logical camera, so lens stops (sub-1x / tele included) are reached through the single continuous `ui/ZoomBar` row and pinch zoom, which apply the ratio to that session rather than opening a sub-camera id; live scrub/pinch moves go through `setZoomRatioLive` (no persistence, no lens sync), and only the committed final ratio (chip tap, scrub/pinch release, lens/Wear selection, via `setZoomRatio`) landing on a lens's nominal ratio syncs `selectedLens` to that lens (startup persistence + night-detection reset, via `syncSelectedLensToZoomStop`), while a ratio between stops leaves the selection alone.
**Entry points + reading order:** `MainActivity.kt` → `Route.kt` (`Route.Camera`/`Settings`) → `ui/CameraScreen.kt` → `platform/CameraViewModel.kt` → `platform/CameraSessions.kt` → `platform/PanoramaEngine.kt` / `NightCaptureEngine.kt`.

## One APK, two form factors (phone + watch)
This module is the single Camera APK for phones and watches: same
`applicationId = "dev.astatin3.ma.camera"` and signing on both. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), declares the
camera feature not-required (a watch has no camera; the watch
experience is a remote viewfinder streamed from the phone), and
carries `com.google.android.wearable.standalone=false`; distribution
is sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `platform/FormFactor.kt` reads
`PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the sole
launcher entry) forwards watches to `ui/WearMainActivity` before any
phone state (CameraViewModel, phone wear sync, permission gate) is
touched; phones get the camera UI. The module declares no broadcast
receivers, so `MainActivity`'s forward is the only form-factor gate:
the phone-side `platform/WearCameraSync` starts only on the phone
path, and the watch-side `sync/WearLinkBridge` is created only by
`ui/WearMainActivity` (`exported=false`, no launcher filter).

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.camera.WearCameraProtocol`; the golden-JSON tests in this module pin the shared code's wire format.
- Mirrored state + thumbnail: conduit data items (`/camera/state`, `/camera/thumbnail`, phone -> watch)
- Control ops + live viewfinder: conduit messages (`/camera/op` watch -> phone, `/camera/preview-frame` phone -> watch)
- **Transport: Watch conduit client** — phone side `platform/WearCameraSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `camera`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; state + thumbnail republish on conduit `Connected`.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`) routes `ui/WearRoute` over viewfinder / controls / last capture; the watch camera remote never opens a local camera — with no phone nearby it says so, honestly. Mirrored truth is in-memory only in `data/WearCameraStore` (no offline copy: nothing is usable without the phone).
- Wire protocol (`WearCameraProtocol`, WCF1 preview frames) lives in `:library:wearlink` at `com.vayunmathur.library.wearlink.camera`; this module's `WearCameraProtocolTest` pins the golden JSON/frame bytes (including the watch store's stale-frame rules). Live viewfinder frames travel as `/camera/preview-frame` messages (never the bounded STREAM primitive); phone drops frames latest-only, watch drops stale sequences and clears the live frame when the link drops or streaming stops — a frozen frame is never shown as live.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:camera:metadata` into `metadata_data/photos/camera/wear/`; phone/tablet shots keep their buckets.
**Gotchas:**
- Capture code lives in `platform/` (the Camera2 driver in `platform/camera2/`); there is no `util/` root in this module
- Camera2 session reopen after a surface destroy (background/resume, size change) is serialized in `platform/camera2/`: a session parks a reopen until the previous device's real `onClosed` (device `close()` only initiates HAL teardown), and `PreviewSurfaceBridge` forgets its pinned stream size on destroy so a new `SurfaceTexture` is re-pinned before configure
- Camera2 preview and slo-mo binds self-heal: `platform/CameraSessions.kt`'s `runSessionBindWithBackoff` retries unbounded on 300 ms, 600 ms, 1200 ms, then every 2 s (`nextSessionBindRetryDelay` caps at `SESSION_BIND_RETRY_MAX_DELAY_MS`), and each preview composable parks on its session's failure channel between attempts (no polling). There is no bind-failure screen — the surface shows a plain black fill while binding — and a session-key change or disposal cancels the effect and its pending delay immediately. The NIGHT extension probe is the only one-shot latch: a failed probe does not retry, it selects the regular preview engine for that lens/mode. The latch (`Camera2NightFallbackBindKey`) holds until a lens/mode change or a resume (`ON_START`); it is never cleared from an effect keyed on the preview-branch flags, because those keys change in the same frame the latch is set and re-arm the extension branch over a session it cannot use, which is a black pane with no camera client
- Every live preview surface pins its stream and installs the centre-crop FILL transform through `PreviewSurfaceBridge.setPreviewStream` (regular preview, recording viewfinder, slo-mo viewfinder): the bridge pins the texture buffer to the stream size and sets the `setTransform` matrix, so a stream whose aspect differs from the view box (an FHD 16:9 recording stream in the 3:4 box) crops instead of stretching. `setDefaultBufferSize` alone is not enough: the view then stretches the buffer to its box (`Camera2RecordingState.previewStreamSize`/`previewSensorOrientationDegrees`/`previewLensFacing` carry what the recording viewfinder needs)
- The front preview mirrors exactly when the saved capture does: `CameraScreenState.mirrorPreview` follows the same `mirrorFront` setting `mirrorCaptures` reads (`camera_mirror_front`, "Mirror the front camera preview and saved selfies"), so the viewfinder never shows the opposite of the file the shutter saves
- Preview-session disposal runs on the main thread, so `Camera2PreviewSession`/night/slo-mo `close()` shut their `Camera2Executor` down with `shutdown(timeoutMs = 0)`: the queued camera teardown finishes on the executor itself, while joining it here froze the UI for the camera close (~200 ms) on every mode and record-press switch
- ZSL ring frames are offered to `ReprocessRing` on the reader's handler thread (`Camera2Session.onRingFrame`/`onRawRingFrame`), never through the session executor: an acquired `Image` must be owned by the ring (or closed) before the next delivery, or the ring's `ImageReader` pool stays dry, `acquireLatestImage()` throws `maxImages has already been acquired`, and the preview stalls. Ring readers share `ringLock`; the pool is `ringReaderMaxImages(capacity) = capacity + RING_READER_HEADROOM` with headroom 2 (one buffer for the offered frame, one for a frame a capture pulled out)
- The live viewfinder pins `CONTROL_AE_TARGET_FPS_RANGE` to the highest *fixed* range the lens advertises at or below 30 fps (`domain/PreviewExposurePolicy.targetFpsRange`, resolved by `Camera2Controls.resolve` into `ResolvedRequestParams.aeTargetFpsRange` and written by `applyPreviewParams`): unset, the HAL's default range here is [10, 30], so AE traded frame rate for exposure in dim light and the preview ran at 24 fps, dropping to 15 fps as the scene darkened. Pinned, low light costs ISO instead, and the ZSL ring frames the same repeating request feeds inherit that exposure. The manual-exposure path caps the preview at 1/30 s for the same reason (`PreviewExposurePolicy.PREVIEW_MAX_EXPOSURE_NANOS`); stills resolve their own params without the range, and the NIGHT extension session opts out (`pinPreviewFrameRate = false`) since its own policy owns the long exposure.
- Listing screenshots are preview-rendered (`:camera:metadata`): Layoutlib can't open a camera, so `src/screenshotTest` draws the deterministic `FakeCameraPreview` scene behind the real top bar/grid/shutter/mode controls. `Route.Settings` is captured from the stateless `CameraSettingsContent` slice in `ui/SettingsPage.kt` with literal fixtures. The `screenshotFakePreview` parameter on `CameraScreen`/`CameraPreviewSurface` is the same seam in `main` — production-default null, never passed by `MainActivity`, so no fake frame can appear on device
- Volume keys act as the shutter, gated on the camera route being foreground; Esc/space covers desktop keyboards
- `.maml` model assets ship uncompressed (`noCompress`) — never compress them
- Capture rotation is one decision in `domain/CaptureRotation.kt` (sensor orientation from characteristics + physical display rotation + facing), consumed by stills (`StillCapturePlanner`), analysis frames, and video/slo-mo/Motion-Photo muxer hints. The activity is portrait-locked, so the window display rotation is always 0 and must never orient captures: the physical quadrant comes from the `OrientationEventListener` (fed to sessions via `CameraViewModel.setCaptureDisplayRotationDegrees`); preview sizing/metering keep the window rotation. The live preview never rotates: `CameraPreviewSurface` renders every surface fixed in the portrait window exactly as it does upright, while the ZoomBar numbers and the config-row icons rotate in place with that same physical quadrant (`ui/DeviceRotation.deviceRotationForOrientation`); glyph rotation only, never a second capture rotation. Metadata convention: JPEG/JPEG_R keep sensor pixels + EXIF orientation (flip-carrying for mirrored raw front pixels), AVIF bakes rotation/mirror into pixels with EXIF Normal and no `irot`, MP4 carries only the muxer orientation hint, night/pano RGB outputs bake pixels upright. No DNG writer is wired (`DngMetadata` only assembles requirements)

- Motion Photo is a timed video capture, not a still container: `MotionPhotoDuration` is the clip length in milliseconds (`Off`, 100/250/500 ms, 1/3/5 s; 250 ms is the default and the migration fallback), the press runs `CameraVideoRecording.startRecording(timedMillis = …)` with audio off, and the take's first muxed video sample starts the auto-stop (`Camera2RecordingState.timedCaptureMillis`/`timedCaptureStopJob`, gated by `awaitFirstVideoSample` on both the in-session recorder and the engine, so session/encoder latency never eats a sub-second window). The clip records at the Motion-photo frame rate (settings, `camera_motion_fps`, default 30), which is offered only for rates the HAL's AE ranges, the per-size minimum frame duration and the encoder all accept (`supportedVideoQualityOptions(frameRates = MOTION_FRAME_RATE_OPTIONS)`); the video menu's own 30/60 stays the recording choice. `isRecording` stays false so the shutter keeps its photo look (no red stop/pause/timer); the shutter is held via `isCapturing` until finalize (which also keeps the screen on), and finalize saves through `saveVideoStaged` exactly like a normal video. The still-only gates (AVIF selection, 4:3 crop, warmth/shadows bake) do not apply — the selected still format and crop are not used for the clip.
- The live preview session runs the Motion Photo take when it can: while Motion Photo is on, `Camera2SessionConfigure` adds a persistent `MediaCodec` input surface (`MotionPhotoEncoderSurface`, no codec running while idle) to the session, and the press attaches the encoder/muxer to it and adds that target to the repeating request (`platform/Camera2MotionPhotoSession.kt`, `RecordingSessionOwnership.EXTERNALLY_OWNED`), so the camera device and preview never close. On this OnePlus 5T the HAL rejects that surface in a reprocessable session, so the ZSL ring is disabled while the target exists, and a UHD plan (AVC) is excluded from the in-session path; when the session has no motion surface or the plan does not match, `startRecording` falls back to the engine-owned handoff (teardown, `RECORDING_SETTLE_MS`, recording preview). Zero-frame takes are discarded silently, never saved or retried into a closed session. Pre-roll keeps that target attached between takes: the press neither re-attaches nor tears the encoder down, so the viewfinder never blinks, and the session's `startMotionPhotoRecording` short-circuits to `onStreaming` while the pre-roll encoder runs.
- **Buffer before the press** keeps one encoder running while Motion Photo is on: it encodes the preview into a ring (`MotionPreRollRing`, two windows long and byte-capped, so a press right after enabling still finds a keyframe) and the press hands that ring to a fresh muxer (`MotionPreRollEncoder.takeOver` → `MotionPreRollTake`) that flushes the buffered frames rebased to the oldest sync sample and keeps muxing live frames on the same timeline, so nothing is re-encoded and the clip is one continuous track. The take drops samples past the window's end (press offset + post-roll), which is why the auto-stop waits only the post-roll and a late stop cannot stretch the clip. The ring requests a sync frame every half window (`KEY_I_FRAME_INTERVAL` 1 s is the backstop), so the clip starts on a keyframe within half a keyframe interval of one window before the press; a press before the ring holds a keyframe, or a device without twice the ring's memory free (`MotionPreRollPolicy.hasHeadroom`), keeps the press-start take.
- The Motion-Photo XMP (`PanoXmp.injectXmp`) goes **after** the camera's Exif APP1, never before it: AndroidX `ExifInterface.getAttribute(TAG_XMP)` reads the XMP segment that follows Exif, so an XMP inserted straight after SOI is invisible to readers. A stale XMP segment is replaced, not duplicated.
- Exposure compensation has exactly one writer: `applyExposureCompensation` (normalised `-1..1` slider → EV against the lens range) in `platform/CameraControls.kt`. `Camera2Preview` pushes only zoom/torch/flash, and each of the session setters (`Camera2Session.setZoomRatio`/`setTorch`/`setExposureCompEv`/`setFlashSetting`) drops an unchanged value before rebuilding the repeating request, so the preview's bind-time push and the view model's `refreshCapabilities` re-apply cost no binder traffic. Pushing the raw slider position as EV (as the preview once did) makes the two writers race and can leave the session at a fraction of the requested EV
- A frame conversion is gated by the consumer's own cadence, never done first: `BokehAnalyzer.wantsFrame()` (66 ms) is checked before `AnalysisImageSource.toBitmapFromPlanes()`, because a full 1280x960 ARGB conversion allocates ~10 MB that a dropped frame never reads. Panorama and the Wear preview tap still convert unconditionally (see issues/0068)
- Night merges run the native merge on `Dispatchers.Default` and the encode + MediaStore insert on `Dispatchers.IO` (`mergeNightFrames` is entered in an IO context): keeping the save on the CPU pool starved preview/analysis during a burst save. Video saves move the staged file with `MediaStoreSaver.copyFileInto` (a descriptor `transferTo`, 1 MiB stream fallback), not Kotlin's 8 KiB `copyTo` loop
- Live QR/barcode scanning runs without ZXing `TRY_HARDER` (it scans every row of the 1D readers and costs about a full core at the 250 ms cadence) and excludes PDF417 (its detector alone was about a third of a core); QR, Aztec, DataMatrix and the retail 1D formats stay.

## Key files
### Root — entry + navigation
- dev/astatin3/ma/camera/MainActivity.kt
- dev/astatin3/ma/camera/Route.kt
### domain/ — pure lens-selection logic
- dev/astatin3/ma/camera/domain/LensModel.kt
- dev/astatin3/ma/camera/domain/LensDiscovery.kt — offered-lens computation over pure `LensCandidate`s: every session-configurable camera the HAL exposes (top-level ids plus logical cameras' physical sub-cameras) is offered; a physical ultra-wide is never dropped for overlapping the logical zoom range; on logical-only devices the logical camera's zoom-ratio range synthesizes the ultra-wide (sub-1x) and telephoto (2x) stops no camera id exposes, anchored to the logical id (`PhysicalLens.synthesizedFromZoomRange`)
- dev/astatin3/ma/camera/domain/LensSelectionLogic.kt
- dev/astatin3/ma/camera/domain/ArgbToI420Converter.kt — bulk ARGB→YUV 4:2:0 for the AVIF hardware encoder
- dev/astatin3/ma/camera/domain/StillCaptureModePolicy.kt — ZSL vs MINIMIZE_LATENCY choice
- dev/astatin3/ma/camera/domain/CaptureRotation.kt — the one capture-rotation decision (sensor + physical display + facing) and EXIF convention
- dev/astatin3/ma/camera/domain/AnalysisRotation.kt — analysis-frame rotation (same formula as CaptureRotation)
- dev/astatin3/ma/camera/domain/PanoXmp.kt
- dev/astatin3/ma/camera/domain/SphereWaypoints.kt — FOV-derived photo-sphere waypoint layout + fused-orientation yaw/pitch math
### platform/ — capability queries
- dev/astatin3/ma/camera/platform/CameraCapabilities.kt
- dev/astatin3/ma/camera/platform/WearCameraSync.kt — phone conduit client node; mirrored state/thumbnail publish, op handling, preview streaming; wire protocol `com.vayunmathur.library.wearlink.camera.WearCameraProtocol` (WCF1 frames) in `:library:wearlink`; this module's `WearCameraProtocolTest` pins the golden JSON/frame bytes
- dev/astatin3/ma/camera/platform/LensSelector.kt
### ui/ — single screen + settings + panes
- dev/astatin3/ma/camera/ui/CameraScreen.kt — holds `FLAG_KEEP_SCREEN_ON` while any recording flag is set (a sleeping display makes the OS disable the camera mid-take)
- dev/astatin3/ma/camera/ui/CameraScreenState.kt
- dev/astatin3/ma/camera/ui/CameraScreenKit.kt
- dev/astatin3/ma/camera/ui/CameraScreenEffects.kt
- dev/astatin3/ma/camera/ui/CameraPreviewBox.kt
- dev/astatin3/ma/camera/ui/CameraPreviewOverlays.kt
- dev/astatin3/ma/camera/ui/CaptureFlashOverlay.kt
- dev/astatin3/ma/camera/ui/CameraOverlays.kt
- dev/astatin3/ma/camera/ui/CameraPanoramaOverlay.kt
- dev/astatin3/ma/camera/ui/CameraTopBar.kt
- dev/astatin3/ma/camera/ui/CameraBottomControls.kt
- dev/astatin3/ma/camera/ui/CameraShutterPane.kt
- dev/astatin3/ma/camera/ui/CameraShutterRow.kt
- dev/astatin3/ma/camera/ui/CameraModeBars.kt
- dev/astatin3/ma/camera/ui/CameraModesPane.kt
- dev/astatin3/ma/camera/ui/CameraSettingsBars.kt
- dev/astatin3/ma/camera/ui/CameraSettingsColumn.kt
- dev/astatin3/ma/camera/ui/CameraStatusIndicators.kt
- dev/astatin3/ma/camera/ui/CameraWideLayout.kt
- dev/astatin3/ma/camera/ui/ZoomBar.kt — the single zoom row (shown by default in `CameraSettingsColumn` when no setting pane is selected, hidden in zoom-locked panorama/photosphere; there is no zoom entry in the config row below it): continuous relative scrub (live via `setZoomRatioLive`, committed on release) + lens-stop chips, numbers rotating with device orientation. Scrub mapping is the pure `domain/ZoomScrub.kt` (log-scale, slop-compensated, monotonic across lens stops, chip set frozen mid-scrub)
- dev/astatin3/ma/camera/ui/SettingsPage.kt — stacks the settings rows under titled sections: Save location; Photos (format, quality, selfie mirroring); Motion photo (pre-roll, clip length, frame rate); Video (codec, audio input); Processing (noise reduction, edge sharpening); Privacy (location)
- dev/astatin3/ma/camera/ui/CameraPhotoFormatSettings.kt — Photo format dropdown + JPEG quality rows
- dev/astatin3/ma/camera/ui/CameraMotionPhotoSettings.kt — motion-photo pre-roll switch, clip length and frame-rate dropdowns
- dev/astatin3/ma/camera/ui/CameraCodecSettings.kt — video codec and audio input device dropdowns
- dev/astatin3/ma/camera/ui/CameraProcessingSettings.kt — noise reduction and edge sharpening switches
### platform/ — ViewModel, sessions, engines
- dev/astatin3/ma/camera/platform/CameraViewModel.kt
- dev/astatin3/ma/camera/platform/CameraViewModelActions.kt
- dev/astatin3/ma/camera/platform/CameraViewModelTypes.kt
- dev/astatin3/ma/camera/platform/CameraStartup.kt — startup probes plus the last-capture thumbnail loader: `loadLastCaptureThumbnail` tries the platform thumbnail, then a sampled stream decode (never `readBytes()`), and falls back to the newest DCIM MediaStore image/video when the persisted URI no longer resolves (a deleted last capture updates `lastCaptureUri` to the fallback)
- dev/astatin3/ma/camera/platform/CameraSessions.kt
- dev/astatin3/ma/camera/platform/CaptureOrientation.kt — pushes the physical display rotation to live sessions
- dev/astatin3/ma/camera/platform/CameraSingleCapture.kt
- dev/astatin3/ma/camera/platform/CameraPhotoCapture.kt
- dev/astatin3/ma/camera/platform/CameraCaptureProcessing.kt
- dev/astatin3/ma/camera/platform/CameraVideoRecording.kt — the record press tears the preview session down *before* arming the recording state (`teardownSession()` stops a live engine, so arming first cancels the new take), then resolves the cached `RecordingPlan` and builds/starts the engine off the main thread; the engine start waits `RECORDING_SETTLE_MS` for the previous session's asynchronous camera close, and a start whose recording preview publishes no surface within 3 s aborts back to the live preview instead of latching `recordingActive`
- dev/astatin3/ma/camera/platform/Camera2MotionPhotoSession.kt — in-session Motion Photo take (persistent encoder surface, pure `MotionPhotoTakeLifecycle`, `SessionMotionPhotoRecorder`)
- dev/astatin3/ma/camera/platform/MotionPreRoll.kt — pure pre-roll ring (`MotionPreRollRing`, `PreRollSample`) and window policy (`MotionPreRollPolicy.preRollMs`/`postRollMs`/`hasHeadroom`)
- dev/astatin3/ma/camera/platform/MotionPreRollEncoder.kt — the encoder that buffers before the press (`MotionPreRollSource`, `MotionPreRollTake`) and the muxer that takes over its ring
- dev/astatin3/ma/camera/platform/RecordingPlan.kt — the expensive part of a record press (Camera2 id, encoder mime/tier, boost probe) cached per facing+codec and rebuilt off-main at startup and on facing/codec changes, so the shutter never probes MediaCodecList or HAL characteristics on the main thread
- dev/astatin3/ma/camera/platform/Camera2VideoRecordingEngine.kt
- dev/astatin3/ma/camera/platform/Camera2SloMoGlue.kt
- dev/astatin3/ma/camera/platform/CameraManualControls.kt
- dev/astatin3/ma/camera/platform/CameraControls.kt
- dev/astatin3/ma/camera/platform/CameraNightMode.kt
- dev/astatin3/ma/camera/platform/CameraNightCapture.kt
- dev/astatin3/ma/camera/platform/NightCaptureEngine.kt
- dev/astatin3/ma/camera/platform/PanoramaEngine.kt
- dev/astatin3/ma/camera/platform/GpuStitcher.kt
- dev/astatin3/ma/camera/platform/StitchNative.kt — JNI bridge into `camera_stitch`
- dev/astatin3/ma/camera/platform/PortraitBokeh.kt
- dev/astatin3/ma/camera/platform/BokehAnalyzer.kt
- dev/astatin3/ma/camera/platform/PhotoAnalyzer.kt
- dev/astatin3/ma/camera/platform/VideoProcessor.kt
- dev/astatin3/ma/camera/platform/CodecSupport.kt
### platform/camera2/ — Camera2 driver
- dev/astatin3/ma/camera/platform/camera2/Camera2Driver.kt
- dev/astatin3/ma/camera/platform/camera2/Camera2Session.kt
- dev/astatin3/ma/camera/platform/camera2/Camera2SessionRingCapture.kt
- dev/astatin3/ma/camera/platform/camera2/Camera2ExtensionSession.kt
- dev/astatin3/ma/camera/platform/camera2/Camera2HighSpeedSession.kt
- dev/astatin3/ma/camera/platform/camera2/StillCapture.kt
- dev/astatin3/ma/camera/platform/camera2/StreamSelection.kt
### Watch experience (ui/ + data/ + sync/)
- dev/astatin3/ma/camera/ui/WearMainActivity.kt — watch entry (WearShellActivity)
- dev/astatin3/ma/camera/ui/WearRoute.kt, WearViewfinderScreen.kt, WearControlsScreen.kt, WearLastCaptureScreen.kt
- dev/astatin3/ma/camera/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
- dev/astatin3/ma/camera/data/WearCameraStore.kt — mirrored phone state + newest preview frame/thumbnail (in-memory only)
- dev/astatin3/ma/camera/sync/WearLinkBridge.kt — watch conduit client node; mirrored state/thumbnail receive, preview frames, op sends
### data/ — settings + saving
- dev/astatin3/ma/camera/data/MediaStoreSaver.kt
- dev/astatin3/ma/camera/data/CameraSettings.kt
- dev/astatin3/ma/camera/data/CameraSaveLocation.kt
- dev/astatin3/ma/camera/data/CameraSaveRouting.kt — `saveVideoStaged` embeds the recording's poster box (`VideoPosterEmbedder`) into the staged cache file before the MediaStore/SAF copy; a motion take passes `motionPhoto = true`, which sets the poster box's motion flag so the gallery reads the clip as a photo. Every save path publishes its capture's tile bitmap (`publishCaptureThumbnail`: sampled decode of the saved JPEG bytes, a downscale of the processed bitmap, and for video the poster; a Motion Photo first publishes a cheap first-sync-frame decode via `VideoPosterEmbedder.quickPoster`, then the sharpest-frame poster, because the key-frame scan decodes the clip several times) and marks the saved URI (`markLastCaptureTilePublished`) so the last-capture tile lands right after the take instead of waiting on the platform thumbnail API
- dev/astatin3/ma/camera/data/VideoPosterEmbedder.kt — extracts the poster frame, bakes container rotation, caps it at 48 KiB, and appends it via `VideoPosterTag`; a motion take's poster is its **sharpest frame** (eight evenly spaced frames scored with `library.media.SharpnessScore`, decoded at 320 px) and that frame's time goes into the box's generation-2 key-frame field, so the gallery shows and edits the key frame without scanning the clip again — ordinary videos keep the first sync frame and no key-frame time

## Verify (this module only)
```
./gradlew :camera:compileDevKotlin
./gradlew :camera:lint
./gradlew :camera:checkMetadata
```
