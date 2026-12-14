plugins {
    id("common-conventions-app")
    // Listing images are hybrid. The viewfinder is the screen, and Layoutlib cannot
    // open a camera, so the phone images are hand-captured on a real device and
    // committed under metadata_data/photos/camera/phone/ (the release build picks
    // them up into graphics/phone-screenshots). The wide *controls* layout is real
    // preview-renderable UI, so src/screenshotTest captures it at expanded width
    // into the large-tablet bucket; the collect task only replaces buckets a run
    // rendered, so the hand-captured phone bucket survives `:camera:metadata`.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "photo_camera"
}

// Pixel Watch 5 is armeabi-v7a (32-bit) only: an arm64-only APK is rejected at install.
nativeAbis {
    armv7 = true
}

android {
    namespace = "dev.astatin3.ma.camera"
    defaultConfig {
        applicationId = "dev.astatin3.ma.camera"
    }
    androidResources {
        // *.maml are read straight out of the APK by the segmenters, so
        // leave them uncompressed: fp16 weights barely deflate, and a compressed asset would
        // have to be inflated into a heap buffer before it could be uploaded.
        noCompress += "maml"
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory(
            layout.buildDirectory.dir("rustJniLibs").get().asFile.absolutePath
        )
    }
}

// Native panorama stitcher + night burst aligner (Rust). See camera/src/main/rust/.
// camera_stitch also links vision_core (library/vision), and :library:ml's
// modelrunner is in the graph too, so the host .so set is not just camera's own.
// extraAbis: the .so must also load on the 32-bit Pixel Watch 5 (see nativeAbis above).
rustNativeLib("camera_stitch", "camera", extraAbis = listOf("armeabi-v7a"))

// Only the classes below actually load a native library: they call
// StitchNative directly (the two host-.so tests), execute a path that
// touches StitchNative.isAvailable (PanoramaEngine.startSweep/stitch,
// NightCaptureEngine.merge), or construct a segmenter that loads
// :library:ml's modelrunner (BokehAnalyzer -> SelfieSegmenter,
// StillBokehRenderer -> ModnetSegmenter). Tests that merely call the pure
// math helpers (NightCaptureEngine.mergeScaledDimensions,
// GpuStitcher.parseEstimate, LumaPlaneMath) or the pure Camera2 driver
// fakes under platform/camera2 never load either library and stay in the
// main task. Quarantine the loaders and the shared-JVM polluters below
// into testDevUnitTestNative (forkEvery = 1); the remaining classes batch
// 20-per-JVM in testDevUnitTest, which depends on the quarantine task so
// the usual invocation still runs everything.
rustNativeTests {
    nativeClasses.addAll(
        listOf(
            "dev.astatin3.ma.camera.platform.BokehAnalyzerMathTest",
            "dev.astatin3.ma.camera.platform.BurstConvertExtraTest",
            "dev.astatin3.ma.camera.platform.CameraControlsExtraTest",
            "dev.astatin3.ma.camera.platform.CameraCovC2LogicTest",
            "dev.astatin3.ma.camera.platform.CameraCovC2PanoramaSensorTest",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave4Test",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave8Test",
            "dev.astatin3.ma.camera.platform.CameraCovX4SessionsTest",
            "dev.astatin3.ma.camera.platform.LumaStatsNativeTest",
            "dev.astatin3.ma.camera.platform.NightCaptureEngineMathTest",
            "dev.astatin3.ma.camera.platform.PanoramaEngineExtraTest",
            "dev.astatin3.ma.camera.platform.PanoramaSaveExtraTest",
            "dev.astatin3.ma.camera.platform.PortraitBokehMathTest",
            "dev.astatin3.ma.camera.platform.StillEncoderNativeTest",
            "dev.astatin3.ma.camera.ui.CameraCovX4ComposeTest",
        )
    )
    // Shared-JVM polluters keep forkEvery = 1 in the same companion task:
    // CameraViewModel's init runs loadSettings() over the process-wide
    // DataStoreUtils singleton and starts viewModelScope collectors
    // (SharingStarted.Eagerly stateIn flows plus launch{} collectors)
    // that are never cleared when the test never calls onCleared;
    // persisted DataStore state also leaks into classes expecting
    // defaults. Audit rule: any test instantiating CameraViewModel or
    // launching MainActivity (which builds one), or using
    // DataStoreUtils / the CameraSettings extensions directly, belongs
    // here. All other classes batch.
    isolatedClasses.addAll(
        listOf(
            "dev.astatin3.ma.camera.MainActivityExtraTest",
            "dev.astatin3.ma.camera.data.SafPrepareExtraTest",
            "dev.astatin3.ma.camera.platform.AeConvergenceGateTest",
            "dev.astatin3.ma.camera.platform.CameraCovC2CapabilitiesTest",
            "dev.astatin3.ma.camera.platform.CameraCovC2SessionsTest",
            "dev.astatin3.ma.camera.platform.CameraCovW3MockSessionsTest",
            "dev.astatin3.ma.camera.platform.CameraCovW3SessionsTest",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave11Test",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave3Test",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave5Test",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave6Test",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave7Test",
            "dev.astatin3.ma.camera.platform.CameraCovW3Wave9Test",
            "dev.astatin3.ma.camera.platform.CameraCovX4CaptureTest",
            "dev.astatin3.ma.camera.platform.CameraCovX4CharacteristicsTest",
            "dev.astatin3.ma.camera.platform.CameraSessionBindRetryTest",
            "dev.astatin3.ma.camera.platform.CameraSessionsExtraTest",
            "dev.astatin3.ma.camera.platform.CameraSettingsExtraTest",
            "dev.astatin3.ma.camera.platform.CameraShutterCueTest",
            "dev.astatin3.ma.camera.platform.CameraViewModelLogicTest",
            "dev.astatin3.ma.camera.platform.CaptureProcessingMathTest",
            "dev.astatin3.ma.camera.platform.CaptureRoutingExtraTest",
            "dev.astatin3.ma.camera.platform.ControlsRecordingExtraTest",
            "dev.astatin3.ma.camera.platform.FinalCoverageExtraTest",
            "dev.astatin3.ma.camera.platform.ManualControlsExtraTest",
            "dev.astatin3.ma.camera.platform.ManualPreviewExposureTest",
            "dev.astatin3.ma.camera.platform.MediaStoreSaverAndProcessingTest",
            "dev.astatin3.ma.camera.platform.MotionPhotoCaptureStateTest",
            "dev.astatin3.ma.camera.platform.NightCaptureRestoreTest",
            "dev.astatin3.ma.camera.platform.NightLogicExtraTest",
            "dev.astatin3.ma.camera.platform.NightSessionEntryExtraTest",
            "dev.astatin3.ma.camera.platform.QuerySessionConfigExtraTest",
            "dev.astatin3.ma.camera.platform.RecordingRebindDeferralTest",
            "dev.astatin3.ma.camera.platform.Restore3AExtraTest",
            "dev.astatin3.ma.camera.platform.SessionEntryPointsTest",
            "dev.astatin3.ma.camera.platform.SessionLaddersExtraTest",
            "dev.astatin3.ma.camera.platform.SingleCaptureNightTest",
            "dev.astatin3.ma.camera.platform.SloMoLogicExtraTest",
            "dev.astatin3.ma.camera.platform.ZoomStopLensSyncTest",
            "dev.astatin3.ma.camera.platform.ZslGatingTest",
            "dev.astatin3.ma.camera.ui.BottomControlsComposeExtraTest",
            "dev.astatin3.ma.camera.ui.CameraBindFailedComposeTest",
            "dev.astatin3.ma.camera.ui.CameraCovC2ScreenStatesTest",
            "dev.astatin3.ma.camera.ui.CameraCovC2SettingsTest",
            "dev.astatin3.ma.camera.ui.CameraCovW3ComposeTest",
            "dev.astatin3.ma.camera.ui.CameraCovW3Wave6ComposeTest",
            "dev.astatin3.ma.camera.ui.CameraScreenComposeTest",
            "dev.astatin3.ma.camera.ui.CameraScreenModesComposeTest",
            "dev.astatin3.ma.camera.ui.CameraSettingsPageComposeTest",
            "dev.astatin3.ma.camera.ui.PreviewGalleryComposeExtraTest",
            "dev.astatin3.ma.camera.ui.SettingsInteractionsComposeTest",
        )
    )
}

dependencies {
    implementation(libs.androidx.exifinterface)
    implementation(libs.zxing.core)
    // On-device portrait segmentation and matting. MediaPipe Selfie Segmentation
    // (Apache-2.0) for the preview plus MODNet photographic-portrait matting
    // (Apache-2.0) for still capture, both on our own Vulkan compute runtime;
    // see camera/src/main/assets/README.md.
    //
    // ncnn is gone from the whole tree, not just this app: `:translate` was the last consumer and
    // it now runs SMaLL-100 on `:library:ml` too, so `libncnn_android.so` is in no APK here.
    implementation(project(":library:ml"))
    // Wear OS experience (live viewfinder + remote controls) lives in this
    // one APK: phone side platform/WearCameraSync, watch side
    // sync/WearLinkBridge + ui/Wear*, same applicationId and signing on
    // both form factors; FEATURE_WATCH (platform/FormFactor)
    // picks the side at runtime. Watch conduit client transport
    // (WearLinkClientNode) with no Play services.
    implementation(project(":library:wearlink"))
    // Watch experience (ui/Wear*): Wear Compose + the repo log facade the
    // watch sync code writes through.
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(project(":library:log"))
    // Trailing video-poster box codec: every finished recording carries its own
    // thumbnail, so the gallery needs no decode or cache for a camera video.
    implementation(project(":library:media"))
    implementation(libs.kotlinx.coroutines.android)
    // Mockito is already a cataloged test dep used the same way by
    // sibling modules (e.g. :office): ContentResolver is final-method
    // heavy, so null-stream failure paths are tested with a mock.
    testImplementation(libs.mockito.core)
}
