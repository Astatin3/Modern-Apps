package dev.astatin3.ma.camera.platform

import android.hardware.camera2.CameraManager
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.AdaptiveVideoBitratePolicy
import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.domain.VideoQualityOption
import dev.astatin3.ma.camera.domain.VideoQualityTier
import dev.astatin3.ma.camera.domain.clampVideoQualityOption
import dev.astatin3.ma.camera.platform.camera2.CharacteristicsFacade
import kotlin.math.roundToInt

/**
 * Everything a recording start needs that depends only on the lens facing
 * and the selected video codec: the resolved Camera2 id, encoder mime,
 * quality tier, capture rotation source and the adaptive-boost probe.
 *
 * Building this reads HAL characteristics and enumerates the platform
 * encoder list, which costs hundreds of milliseconds on some devices, so
 * it is done off the main thread and cached: at startup and whenever the
 * facing or codec changes, and on the record path only for a cache miss.
 * A record press then copies values instead of probing, which is what kept
 * the viewfinder from freezing between the shutter tap and the engine
 * opening the camera.
 */
internal data class RecordingPlan(
    val facing: LensFacing,
    val codec: VideoCodec,
    val cameraId: String,
    val mime: String,
    val useAv1: Boolean,
    val useHevc: Boolean,
    val tier: VideoQualityTier,
    val sensorOrientationDegrees: Int,
    val snapshotLensFacing: LensFacing?,
    /** Whether the encoder takes the high-motion boosted bitrate at [tier]. */
    val boostAllowed: Boolean,
    /** Frame rate the recording is encoded at. */
    val fps: Int = VIDEO_BITRATE_PROBE_FPS,
    /** Stored resolution/fps request this plan was resolved from; null = highest supported. */
    val requestedQuality: VideoQualityOption? = null,
) {
    /**
     * True when this plan is still the one a press for
     * [facing]/[codec]/[requestedQuality] must use.
     */
    fun matches(
        facing: LensFacing,
        codec: VideoCodec,
        requestedQuality: VideoQualityOption? = null,
    ): Boolean =
        this.facing == facing && this.codec == codec &&
            this.requestedQuality == requestedQuality
}

/** Encoder mime/flags resolved once from the user's codec choice. */
internal data class VideoEncoderSelection(
    val mime: String,
    val useAv1: Boolean,
    val useHevc: Boolean,
)

internal fun resolveVideoEncoder(codec: VideoCodec): VideoEncoderSelection {
    val useAv1 = codec == VideoCodec.AV1 && CodecSupport.isHardwareAv1EncoderAvailable
    val useHevc = !useAv1 && codec != VideoCodec.AVC && CodecSupport.isHevcEncoderAvailable
    val mime = when {
        useAv1 -> android.media.MediaFormat.MIMETYPE_VIDEO_AV1
        useHevc -> android.media.MediaFormat.MIMETYPE_VIDEO_HEVC
        else -> android.media.MediaFormat.MIMETYPE_VIDEO_AVC
    }
    return VideoEncoderSelection(mime, useAv1, useHevc)
}

/** Normal (non-slo-mo) rates offered, highest first within a tier. */
private val VIDEO_FRAME_RATE_OPTIONS = listOf(60, 30)

/**
 * Rates a Motion Photo take may use. Higher than the video menu's: a short
 * clip only needs frames, and 120 fps gives a 100 ms take enough of them.
 * Still gated by the same HAL/encoder probing as the video options.
 */
internal val MOTION_FRAME_RATE_OPTIONS = listOf(120, 60, 30)

/**
 * Resolution/fps combinations this lens and encoder can actually stream:
 * the exact PRIVATE size, the HAL's AE range, the per-size minimum frame
 * duration when reported, and the encoder's size/fps/bitrate support.
 * Ordered highest tier first, highest fps within a tier.
 */
internal fun supportedVideoQualityOptions(
    snapshot: dev.astatin3.ma.camera.platform.camera2.LensCharacteristicsSnapshot?,
    codec: VideoCodec,
    supportsEncoder: (mime: String, width: Int, height: Int, fps: Int, bitrate: Int) -> Boolean =
        { mime, width, height, fps, bitrate ->
            CodecSupport.supportsVideoBitrate(mime, width, height, fps, bitrate)
        },
    frameRates: List<Int> = VIDEO_FRAME_RATE_OPTIONS,
): List<VideoQualityOption> {
    val encoder = resolveVideoEncoder(codec)
    val privateSizes = snapshot?.streamConfig
        ?.sizesFor(android.graphics.ImageFormat.PRIVATE).orEmpty()
    val aeRanges = snapshot?.aeTargetFpsRanges.orEmpty()
    val tiers = listOf(
        VideoQualityTier.UHD,
        VideoQualityTier.FHD,
        VideoQualityTier.HD,
        VideoQualityTier.SD,
    )
    return tiers.flatMap { tier ->
        frameRates.mapNotNull { fps ->
            if (privateSizes.isNotEmpty() && privateSizes.none {
                    it.width == tier.width && it.height == tier.height
                }
            ) {
                return@mapNotNull null
            }
            if (aeRanges.isNotEmpty() && aeRanges.none { fps in it }) {
                return@mapNotNull null
            }
            if (!streamSupportsFrameRate(snapshot, tier, fps)) {
                return@mapNotNull null
            }
            if (!supportsEncoder(encoder.mime, tier.width, tier.height, fps, tier.baseBitrateBps)) {
                return@mapNotNull null
            }
            VideoQualityOption(tier, fps)
        }
    }
}

private fun streamSupportsFrameRate(
    snapshot: dev.astatin3.ma.camera.platform.camera2.LensCharacteristicsSnapshot?,
    tier: VideoQualityTier,
    fps: Int,
): Boolean {
    val format = snapshot?.streamConfig?.formats
        ?.get(android.graphics.ImageFormat.PRIVATE) ?: return true
    val duration = format.minFrameDurationNanosBySize[
        android.util.Size(tier.width, tier.height)
    ] ?: return true
    return duration <= 1_000_000_000L / fps
}

/**
 * Builds the blocking part of a recording start. Must run off the main
 * thread (binder characteristics read + MediaCodecList capability probes).
 * Returns null when this facing has no usable Camera2 camera, exactly the
 * case the record press reports as "recording failed".
 */
internal fun buildRecordingPlan(
    manager: CameraManager,
    facing: LensFacing,
    codec: VideoCodec,
    requestedQuality: VideoQualityOption? = null,
): RecordingPlan? = try {
    val cameraId = CharacteristicsFacade.resolveCamera2Id(manager, facing)
    if (cameraId == null) {
        null
    } else {
        val snapshot = CharacteristicsFacade.tryFromCameraManager(manager, cameraId)?.snapshot
        buildRecordingPlan(snapshot, cameraId, facing, codec, requestedQuality)
    }
} catch (e: RuntimeException) {
    Log.status("Camera2Recorder", "Recording plan probe failed for $facing", e)
    null
} catch (e: android.hardware.camera2.CameraAccessException) {
    Log.status("Camera2Recorder", "Recording plan probe failed for $facing", e)
    null
}

/**
 * Plan for an already-resolved lens and snapshot. The preview session uses
 * this when it prepares the Motion Photo encoder surface, so the surface
 * size, mime and frame rate are exactly the plan a press would record with.
 */
internal fun buildRecordingPlan(
    snapshot: dev.astatin3.ma.camera.platform.camera2.LensCharacteristicsSnapshot?,
    cameraId: String,
    facing: LensFacing,
    codec: VideoCodec,
    requestedQuality: VideoQualityOption? = null,
): RecordingPlan {
    val encoder = resolveVideoEncoder(codec)
    // The option list is the same probe the menu offers, so the stored
    // choice clamps exactly the way the UI displays it. The fallback below
    // preserves the pre-dropdown FHD/30 plan when no combination passes.
    val options = supportedVideoQualityOptions(snapshot, codec)
    val selected = clampVideoQualityOption(requestedQuality, options)
    val tier = selected?.tier ?: run {
        // Tier must also be a stream size this lens advertises (PRIVATE is
        // the honest proxy for the encoder surface): a tier the HAL cannot
        // stream fails configure, as UHD on a 1080p front lens does.
        val privateSizes = snapshot?.streamConfig
            ?.sizesFor(android.graphics.ImageFormat.PRIVATE).orEmpty()
        listOf(
            VideoQualityTier.UHD,
            VideoQualityTier.FHD,
            VideoQualityTier.HD,
            VideoQualityTier.SD,
        ).firstOrNull { candidate ->
            (privateSizes.isEmpty() || privateSizes.any {
                it.width == candidate.width && it.height == candidate.height
            }) && CodecSupport.supportsVideoBitrate(
                encoder.mime,
                candidate.width,
                candidate.height,
                VIDEO_BITRATE_PROBE_FPS,
                candidate.baseBitrateBps,
            )
        } ?: VideoQualityTier.FHD
    }
    val fps = selected?.fps ?: VIDEO_BITRATE_PROBE_FPS
    val boostedBps = (tier.baseBitrateBps *
        AdaptiveVideoBitratePolicy.HIGH_MOTION_BOOST_FACTOR).roundToInt()
    return RecordingPlan(
        facing = facing,
        codec = codec,
        cameraId = cameraId,
        mime = encoder.mime,
        useAv1 = encoder.useAv1,
        useHevc = encoder.useHevc,
        tier = tier,
        sensorOrientationDegrees = snapshot?.sensorOrientationDegrees ?: 0,
        snapshotLensFacing = snapshot?.lensFacing,
        boostAllowed = CodecSupport.supportsVideoBitrate(
            encoder.mime, tier.width, tier.height, fps, boostedBps,
        ),
        fps = fps,
        requestedQuality = requestedQuality,
    )
}

/**
 * The plan for [facing]/[codec]/[requestedQuality], from the cache when it
 * still matches and otherwise built away from the main thread. Suspends only
 * on a cache miss; the shutter path calls this from its start coroutine,
 * never inline.
 */
internal suspend fun CameraViewModel.recordingPlanFor(
    facing: LensFacing,
    codec: VideoCodec,
    requestedQuality: VideoQualityOption? = null,
): RecordingPlan? {
    cachedRecordingPlan
        ?.takeIf { it.matches(facing, codec, requestedQuality) }
        ?.let { return it }
    val manager = app.getSystemService(CameraManager::class.java) ?: return null
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        buildRecordingPlan(manager, facing, codec, requestedQuality)
    }?.also { cachedRecordingPlan = it }
}
