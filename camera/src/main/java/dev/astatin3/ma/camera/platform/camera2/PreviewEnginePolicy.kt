package dev.astatin3.ma.camera.platform.camera2

import dev.astatin3.ma.camera.platform.CameraMode

/**
 * Preview-engine selection: Camera2 is the only preview engine. Every
 * mode is supported because each mode's capture/analysis also lives on
 * the Camera2 session (stills, recording, slo-mo, night extension,
 * analysis bitmaps). A failed bind is retried with backoff by the preview
 * composable; it never selects another engine.
 */
object PreviewEnginePolicy {

    /** Modes the Camera2 preview engine supports: all of them. */
    val supportedModes: Set<CameraMode> = CameraMode.entries.toSet()

    /** Why the preview cannot serve [mode], or null when it can. */
    fun exclusionReason(mode: CameraMode): String? =
        if (mode in supportedModes) null else "mode $mode is not supported"

    /** True when [mode] should render through the Camera2 preview engine. */
    fun usesCamera2(mode: CameraMode): Boolean = exclusionReason(mode) == null
}

/**
 * Stable identity for one Camera2 bind attempt (lens + mode). The NIGHT
 * extension latch keys on it, so a failed extension probe suppresses the
 * extension only for that exact lens/mode while the regular preview serves.
 */
object Camera2BindKey {
    fun bindKey(cameraId: String, mode: CameraMode): String = "$cameraId:${mode.name}"
}
