package dev.astatin3.ma.camera.platform

import android.hardware.camera2.CameraManager
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.AdaptiveVideoBitratePolicy
import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.domain.VideoQualityTier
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
) {
    /** True when this plan is still the one a press for [facing]/[codec] must use. */
    fun matches(facing: LensFacing, codec: VideoCodec): Boolean =
        this.facing == facing && this.codec == codec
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
): RecordingPlan? = try {
    val cameraId = CharacteristicsFacade.resolveCamera2Id(manager, facing)
    if (cameraId == null) {
        null
    } else {
        val snapshot = CharacteristicsFacade.tryFromCameraManager(manager, cameraId)?.snapshot
        buildRecordingPlan(snapshot, cameraId, facing, codec)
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
 * size and mime are exactly the plan a press would record with.
 */
internal fun buildRecordingPlan(
    snapshot: dev.astatin3.ma.camera.platform.camera2.LensCharacteristicsSnapshot?,
    cameraId: String,
    facing: LensFacing,
    codec: VideoCodec,
): RecordingPlan {
    val useAv1 = codec == VideoCodec.AV1 && CodecSupport.isHardwareAv1EncoderAvailable
    val useHevc = !useAv1 && codec != VideoCodec.AVC && CodecSupport.isHevcEncoderAvailable
    val mime = when {
        useAv1 -> android.media.MediaFormat.MIMETYPE_VIDEO_AV1
        useHevc -> android.media.MediaFormat.MIMETYPE_VIDEO_HEVC
        else -> android.media.MediaFormat.MIMETYPE_VIDEO_AVC
    }
    // Tier must also be a stream size this lens advertises (PRIVATE is the
    // honest proxy for the encoder surface): a tier the HAL cannot stream
    // fails the capture-session configure, as UHD on a 1080p front lens does.
    val privateSizes = snapshot?.streamConfig
        ?.sizesFor(android.graphics.ImageFormat.PRIVATE).orEmpty()
    val tier = listOf(
        VideoQualityTier.UHD,
        VideoQualityTier.FHD,
        VideoQualityTier.HD,
        VideoQualityTier.SD,
    ).firstOrNull { candidate ->
        (privateSizes.isEmpty() || privateSizes.any {
            it.width == candidate.width && it.height == candidate.height
        }) && CodecSupport.supportsVideoBitrate(
            mime, candidate.width, candidate.height, VIDEO_BITRATE_PROBE_FPS, candidate.baseBitrateBps
        )
    } ?: VideoQualityTier.FHD
    val boostedBps = (tier.baseBitrateBps *
        AdaptiveVideoBitratePolicy.HIGH_MOTION_BOOST_FACTOR).roundToInt()
    return RecordingPlan(
        facing = facing,
        codec = codec,
        cameraId = cameraId,
        mime = mime,
        useAv1 = useAv1,
        useHevc = useHevc,
        tier = tier,
        sensorOrientationDegrees = snapshot?.sensorOrientationDegrees ?: 0,
        snapshotLensFacing = snapshot?.lensFacing,
        boostAllowed = CodecSupport.supportsVideoBitrate(
            mime, tier.width, tier.height, VIDEO_BITRATE_PROBE_FPS, boostedBps,
        ),
    )
}

/**
 * The plan for [facing]/[codec], from the cache when it still matches and
 * otherwise built away from the main thread. Suspends only on a cache miss;
 * the shutter path calls this from its start coroutine, never inline.
 */
internal suspend fun CameraViewModel.recordingPlanFor(
    facing: LensFacing,
    codec: VideoCodec,
): RecordingPlan? {
    cachedRecordingPlan?.takeIf { it.matches(facing, codec) }?.let { return it }
    val manager = app.getSystemService(CameraManager::class.java) ?: return null
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        buildRecordingPlan(manager, facing, codec)
    }?.also { cachedRecordingPlan = it }
}
