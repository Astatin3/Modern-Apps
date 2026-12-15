package dev.astatin3.ma.camera.domain

import kotlin.math.abs

/**
 * One selectable recording resolution/frame-rate pair. The tier carries the
 * encoder size and base bitrate; [fps] is the playback/capture rate a normal
 * (non-slo-mo) recording targets.
 */
data class VideoQualityOption(val tier: VideoQualityTier, val fps: Int) {
    /** Menu/button label, e.g. `4K 30` or `1080p 60`. */
    val label: String get() = "${tier.resolutionLabel} $fps"

    /** Stable preference encoding, e.g. `UHD:30`. */
    fun encode(): String = "${tier.name}:$fps"

    companion object {
        /** Parses [encode] output; null for malformed or unknown values. */
        fun parse(raw: String?): VideoQualityOption? {
            val parts = raw?.split(':') ?: return null
            if (parts.size != 2) return null
            val tier = VideoQualityTier.entries.firstOrNull { it.name == parts[0] } ?: return null
            val fps = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
            return VideoQualityOption(tier, fps)
        }
    }
}

/** Short resolution label for a video tier, matching the usual camera UI names. */
val VideoQualityTier.resolutionLabel: String
    get() = when (this) {
        VideoQualityTier.UHD -> "4K"
        VideoQualityTier.FHD -> "1080p"
        VideoQualityTier.HD -> "720p"
        VideoQualityTier.SD -> "480p"
    }

/**
 * The resolution/fps a timed Motion Photo take records with: the chooser's
 * tier at the motion-photo [frameRate], clamped to what the lens/encoder
 * supports (an unsupported rate falls back to the closest one at that tier).
 * Null when nothing is supported — the caller then keeps the plain request.
 */
fun motionPhotoQualityOption(
    selection: VideoQualityOption?,
    frameRate: Int,
    supported: List<VideoQualityOption>,
): VideoQualityOption? {
    if (supported.isEmpty()) return null
    val tier = clampVideoQualityOption(selection, supported)?.tier ?: return null
    return clampVideoQualityOption(VideoQualityOption(tier, frameRate), supported)
}

/**
 * The option to show/record with from a stored request and the lens/encoder
 * options that are actually usable now.
 *
 * 1. An exact match wins.
 * 2. Else the same tier at the closest frame rate (a lens that lost 60 fps
 *    keeps the requested resolution at 30).
 * 3. Else the highest option at the requested frame rate.
 * 4. Else the highest option overall.
 *
 * A null request (never chosen) resolves to the first supported option, so
 * fresh installs keep today's highest-supported default.
 */
fun clampVideoQualityOption(
    requested: VideoQualityOption?,
    supported: List<VideoQualityOption>,
): VideoQualityOption? {
    if (supported.isEmpty()) return null
    if (requested == null) return supported.first()
    supported.firstOrNull { it == requested }?.let { return it }
    supported.filter { it.tier == requested.tier }
        .minByOrNull { abs(it.fps - requested.fps) }
        ?.let { return it }
    return supported.firstOrNull { it.fps == requested.fps } ?: supported.first()
}
