package dev.astatin3.ma.camera.platform

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Bundle
import android.view.Surface
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.platform.camera2.AudioEncoderPolicy
import dev.astatin3.ma.camera.platform.camera2.EncoderSurfaceHandoff
import dev.astatin3.ma.camera.platform.camera2.MuxerStartPolicy
import dev.astatin3.ma.camera.platform.camera2.RecordingSessionOwnership
import dev.astatin3.ma.camera.platform.camera2.SharedRecordingCoreLifecycle
import dev.astatin3.ma.camera.platform.camera2.toRaw
import java.io.File
import java.nio.ByteBuffer

/**
 * Shared codec/muxer/drain core (SloMoEnginePolicy piece 2), extracted from
 * [Camera2VideoRecordingEngine] so the same encoder, muxer and drain can
 * run under an externally-owned session — the constrained high-speed
 * session — instead of only under the engine's own regular session.
 *
 * This core owns no camera device and no capture session. Its caller owns
 * the session, lists [prepareEncoderSurface]'s surface as a configure-time
 * target, and drives the stop boundary (stop repeating first, then
 * [signalVideoEos]). The engine keeps that exact flow for its own regular
 * session; the slo-mo glue drives it from `Camera2HighSpeedSession`.
 *
 * Video drains in two modes: [startPreviewDrain] starts the codec once and
 * releases encoded frames during preview (remembering the one-time output
 * format) so the high-speed session never stalls on a full input queue;
 * [startDrain] stops that preview drain, hands the remembered format to the
 * muxer, and becomes the sole drain owner for the recording. [release]
 * stops the preview drain and releases the codec.
 *
 * Ordering is enforced twice: [EncoderSurfaceHandoff] for the codec-first
 * surface handoff and [SharedRecordingCoreLifecycle] for drain/EOS/finalize.
 */
class Camera2RecordingCore(
    val config: CustomRecordingConfig,
    private val initialBitrateBps: () -> Int,
    ownership: RecordingSessionOwnership = RecordingSessionOwnership.ENGINE_OWNED,
    /** Live input-device list for [config]'s preferred-device choice (engine-supplied). */
    private val audioInputDevices: () -> List<android.media.AudioDeviceInfo> = { emptyList() },
    /**
     * Caller-owned persistent input surface already configured as a camera
     * session target (Motion Photo in-session recording). When set the core
     * attaches the codec to it and never releases it; null keeps the
     * engine-owned [MediaCodec.createInputSurface] path.
     */
    private val persistentInputSurface: Surface? = null,
) {
    val lifecycle = SharedRecordingCoreLifecycle(ownership)
    private val encoderHandoff = EncoderSurfaceHandoff()

    private var preparedEncoderSurface: Surface? = null
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null

    @Volatile private var muxerStarted = false
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1

    /**
     * True when this recording will mux an audio track: audio was
     * requested AND an Opus encoder was created (see
     * [AudioEncoderPolicy]). False means video-only — either audio was
     * not requested, or no Opus encoder exists / the muxer rejected the
     * Opus track. Never true for AAC: there is no AAC path.
     */
    private var audioTrackExpected = false

    /** True once MediaMuxer has rejected the Opus track (dropped to video-only). */
    private var audioMuxerRejected = false

    /** True when the finished file will carry an Opus audio track. */
    val hasAudioTrack: Boolean get() = audioTrackExpected && !audioMuxerRejected

    // Per-track PTS bases: encoder output timestamps start at the
    // sensor/monotonic clock (a huge base), audio at zero. Both tracks
    // are rebased to their first sample so the muxed container starts
    // at ~0 and reports a true duration.
    private var videoBasePtsUs = -1L
    private var audioBasePtsUs = -1L

    /** Frames written on the slo-mo path (synthesized playback PTS source). */
    private var videoFrameIndex = 0L

    /** Muxed video samples, used to tell an empty stop from a real take. */
    @Volatile var writtenVideoSamples = 0
        private set

    /**
     * Invoked once, on the drain thread, when the first video sample is
     * muxed, then cleared. A timed capture starts its clock from it so the
     * clip length counts encoded frames instead of camera/encoder setup
     * latency — a 100 ms window would otherwise contain none.
     */
    @Volatile var onFirstVideoSample: (() -> Unit)? = null

    @Volatile private var draining = false
    private var drainThread: Thread? = null
    private var audioThread: Thread? = null

    private var videoCodecStarted = false

    /** Encoded frames are being discarded during preview (see [startPreviewDrain]). */
    @Volatile private var previewDraining = false
    private var previewDrainThread: Thread? = null

    /** Replays the preview drain's one-time output format onto the recording muxer. */
    private val previewHandoff = PreviewDrainHandoff<MediaFormat>()

    val isMuxerStarted: Boolean get() = muxerStarted

    /**
     * Configures the video codec and exposes its input surface before any
     * camera session is opened. Idempotent; returns null on failure.
     */
    fun prepareEncoderSurface(): Surface? {
        preparedEncoderSurface?.let { return it }
        return try {
            if (videoCodec == null) configureVideoCodec()
            val surface = if (persistentInputSurface != null) {
                videoCodec!!.setInputSurface(persistentInputSurface)
                persistentInputSurface
            } else {
                videoCodec!!.createInputSurface()
            }
            encoderHandoff.markSurfaceExposed()
            lifecycle.markSurfacePrepared()
            preparedEncoderSurface = surface
            surface
        } catch (e: IllegalStateException) {
            Log.error("Camera2Recorder", "prepareEncoderSurface failed", e)
            null
        }
    }

    fun preparedEncoderSurface(): Surface? = preparedEncoderSurface

    private fun configureVideoCodec() {
        val videoFormat = MediaFormat.createVideoFormat(config.videoMime, config.width, config.height)
            .apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                )
                setInteger(MediaFormat.KEY_BIT_RATE, initialBitrateBps())
                // The encoder is told the rate frames actually arrive
                // (capture rate for slo-mo): at the playback rate it
                // frame-drops the high-speed stream down to a fraction
                // of the captured frames (device-proven). Playback
                // timing is carried by the muxed PTS, not this field.
                setInteger(MediaFormat.KEY_FRAME_RATE, maxOf(config.fps, config.captureFps))
                if (config.captureFps != config.fps) {
                    setInteger(MediaFormat.KEY_CAPTURE_RATE, config.captureFps)
                }
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, config.iFrameIntervalSec)
            }
        videoCodec = MediaCodec.createEncoderByType(config.videoMime).apply {
            configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        encoderHandoff.markCodecConfigured()
    }

    /**
     * Creates the muxer and (when enabled) the Opus audio codec. Video
     * codec must already be configured.
     *
     * Opus is the only audio encoding (see [AudioEncoderPolicy]): when
     * no Opus encoder exists, or creating/configuring it fails, no audio
     * codec is created at all and the recording proceeds video-only with
     * a logged reason — never an AAC fallback.
     */
    fun setupMuxerAndAudio(
        outputFile: File,
        orientationDegrees: Int = config.orientationDegrees,
    ) {
        if (videoCodec == null) configureVideoCodec()
        audioTrackExpected = false
        audioMuxerRejected = false
        if (config.audioEnabled) {
            val mime = AudioEncoderPolicy.resolveAudioMime(
                opusEncoderAvailable = CodecSupport.isOpusAudioEncoderAvailable,
            )
            if (mime == null) {
                Log.error(
                    "Camera2Recorder",
                    "No Opus audio encoder on this device; recording video-only (AAC is not an option)",
                )
            } else {
                try {
                    val audioFormat = MediaFormat.createAudioFormat(
                        mime, config.audioSampleRate, 1,
                    ).apply {
                        setInteger(MediaFormat.KEY_BIT_RATE, config.audioBitrateBps)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AUDIO_MAX_INPUT_BYTES)
                    }
                    audioCodec = MediaCodec.createEncoderByType(mime).apply {
                        configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        start()
                    }
                    audioTrackExpected = true
                } catch (e: Exception) {
                    // Opus encoder unusable on this device: record
                    // video-only rather than fall back to AAC.
                    Log.error(
                        "Camera2Recorder",
                        "Opus audio encoder unavailable; recording video-only",
                        e,
                    )
                    try { audioCodec?.release() } catch (_: Exception) {}
                    audioCodec = null
                }
            }
        }
        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        // Encoder frames stay sensor-oriented; the hint is the only
        // rotation a dumb player will ever apply, so it must be set
        // before the muxer starts (and before any track is added).
        muxer?.setOrientationHint(
            dev.astatin3.ma.camera.domain.CaptureRotation.normalize(orientationDegrees)
        )
    }

    @Synchronized
    fun startVideoCodec() {
        if (videoCodecStarted) return
        val codec = videoCodec ?: return
        codec.start()
        videoCodecStarted = true
    }

    fun markSessionStreaming() {
        encoderHandoff.markSessionStreaming()
    }

    /**
     * Starts draining encoded video frames during slo-mo preview. Starts the
     * codec once and releases every output buffer without muxing, remembering
     * the one-time `INFO_OUTPUT_FORMAT_CHANGED` format so [startDrain] can
     * attach the video track when recording begins. Idempotent; stopped by
     * [startDrain] and [release].
     */
    @Synchronized
    @Suppress("TooGenericExceptionCaught")
    fun startPreviewDrain() {
        if (previewDrainThread != null) return
        startVideoCodec()
        previewDraining = true
        previewDrainThread = Thread({
            val bufferInfo = MediaCodec.BufferInfo()
            var running = true
            while (running && previewDraining) {
                try {
                    drainPreviewOutput(videoCodec, bufferInfo)
                } catch (e: Exception) {
                    // The preview drain must never throw out of its thread.
                    Log.error("Camera2Recorder", "preview drain failed", e)
                    running = false
                }
                if (running) {
                    try {
                        Thread.sleep(DRAIN_POLL_MS)
                    } catch (_: InterruptedException) {
                        running = false
                    }
                }
            }
        }, "Camera2RecorderPreviewDrain").apply { start() }
    }

    /** Releases preview-drain outputs; never throws out of the drain thread. */
    private fun drainPreviewOutput(codec: MediaCodec?, info: MediaCodec.BufferInfo) {
        codec ?: return
        while (true) {
            val index = try {
                codec.dequeueOutputBuffer(info, 0)
            } catch (_: IllegalStateException) {
                return
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    previewHandoff.remember(codec.outputFormat)
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                index >= 0 -> codec.releaseOutputBuffer(index, false)
                else -> return
            }
        }
    }

    @Synchronized
    private fun stopPreviewDrain() {
        previewDraining = false
        val thread = previewDrainThread ?: return
        try {
            thread.join(DRAIN_JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        previewDrainThread = null
    }

    fun startDrain() {
        stopPreviewDrain()
        attachRememberedVideoTrack()
        draining = true
        lifecycle.markDraining()
        drainThread = Thread({
            val bufferInfo = MediaCodec.BufferInfo()
            while (draining || muxerStarted) {
                drainCodec(videoCodec, isVideo = true, bufferInfo)
                drainCodec(audioCodec, isVideo = false, bufferInfo)
                if (!draining) break
                Thread.sleep(DRAIN_POLL_MS)
            }
        }, "Camera2RecorderDrain").apply { start() }
    }

    /**
     * Adds the video track from the format the preview drain remembered.
     * `INFO_OUTPUT_FORMAT_CHANGED` fires once per codec, so once preview
     * consumed it the recording drain's loop never sees it again.
     */
    private fun attachRememberedVideoTrack() {
        val m = muxer ?: return
        if (videoTrackIndex >= 0) return
        val format = previewHandoff.claimForMuxer() ?: return
        videoTrackIndex = m.addTrack(format)
        if (
            !muxerStarted && MuxerStartPolicy.shouldStart(
                hasVideoTrack = videoTrackIndex >= 0,
                hasAudioTrack = audioTrackIndex >= 0,
                audioEnabled = audioTrackExpected,
            )
        ) {
            m.start()
            muxerStarted = true
        }
    }

    private fun drainCodec(codec: MediaCodec?, isVideo: Boolean, info: MediaCodec.BufferInfo) {
        codec ?: return
        while (true) {
            val index = try {
                codec.dequeueOutputBuffer(info, 0)
            } catch (_: IllegalStateException) {
                return
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = codec.outputFormat
                    val m = muxer ?: return
                    if (isVideo) {
                        videoTrackIndex = m.addTrack(format)
                    } else if (!audioMuxerRejected) {
                        try {
                            audioTrackIndex = m.addTrack(format)
                        } catch (e: RuntimeException) {
                            // MediaMuxer cannot mux Opus into MP4 on
                            // this device/API level: drop the audio
                            // track and keep the video (never AAC).
                            Log.error(
                                "Camera2Recorder",
                                "MediaMuxer rejected the Opus track; recording video-only",
                                e,
                            )
                            audioMuxerRejected = true
                            audioTrackExpected = false
                        }
                    }
                    if (
                        !muxerStarted && MuxerStartPolicy.shouldStart(
                            hasVideoTrack = videoTrackIndex >= 0,
                            hasAudioTrack = audioTrackIndex >= 0,
                            audioEnabled = audioTrackExpected,
                        )
                    ) {
                        m.start()
                        muxerStarted = true
                    }
                }
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                index >= 0 -> {
                    val trackIndex = if (isVideo) videoTrackIndex else audioTrackIndex
                    if (muxerStarted && info.size > 0 && trackIndex >= 0) {
                        val buffer: ByteBuffer = codec.getOutputBuffer(index) ?: continue
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        // Rebase PTS to the track's first sample (see
                        // videoBasePtsUs): write with an adjusted copy,
                        // never the codec's raw monotonic timestamp.
                        val base = if (isVideo) {
                            if (videoBasePtsUs < 0) videoBasePtsUs = info.presentationTimeUs
                            videoBasePtsUs
                        } else {
                            if (audioBasePtsUs < 0) audioBasePtsUs = info.presentationTimeUs
                            audioBasePtsUs
                        }
                        val adjusted = MediaCodec.BufferInfo().apply {
                            set(
                                info.offset, info.size,
                                when {
                                    // Slo-mo: encoder PTS are unusable
                                    // (stale surface backlog, sensor
                                    // clock); synthesize playback timing
                                    // — each captured frame plays for
                                    // 1/playbackFps (see SloMoTimestampStretch).
                                    isVideo && config.captureFps > config.fps ->
                                        dev.astatin3.ma.camera.platform.camera2.SloMoTimestampStretch
                                            .playbackPtsUs(videoFrameIndex++, config.fps)
                                    isVideo -> maxOf(0L, info.presentationTimeUs - base)
                                    else -> maxOf(0L, info.presentationTimeUs - base)
                                },
                                info.flags,
                            )
                        }
                        muxer?.writeSampleData(trackIndex, buffer, adjusted)
                        if (isVideo) {
                            if (writtenVideoSamples == 0) {
                                onFirstVideoSample.also { onFirstVideoSample = null }?.invoke()
                            }
                            writtenVideoSamples++
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> return
            }
        }
    }

    /** AudioRecord (mono) -> Opus encoder input buffers, with codec timestamps. No-op without audio. */
    fun startAudio() {
        // No Opus encoder (or audio not requested): nothing to feed.
        if (!config.audioEnabled || !audioTrackExpected) return
        val minBuffer = AudioRecord.getMinBufferSize(
            config.audioSampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            Log.error("Camera2Recorder", "AudioRecord min buffer unavailable: $minBuffer")
            return
        }
        @SuppressLint("MissingPermission")
        val record = AudioRecord(
            // Internal source is always CAMCORDER for video; the user's
            // choice is the physical device below, never this source type.
            MediaRecorder.AudioSource.CAMCORDER,
            config.audioSampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, AUDIO_MAX_INPUT_BYTES),
        )
        audioRecord = record
        // Prefer the chosen physical mic (no explicit choice clears any
        // preference so the system routes). A disconnected/rejected device never fails the
        // recording: the seam swallows it and recording continues on the
        // system-routed input. If the device disconnects mid-recording,
        // Android reroutes the live AudioRecord itself; the read loop
        // below just keeps running.
        val applied = dev.astatin3.ma.camera.platform.camera2.PreferredAudioDeviceApplication.apply(
            selection = config.audioInputDevice,
            devices = runCatching { audioInputDevices() }.getOrDefault(emptyList()),
            idOf = { it.id },
            typeOf = { it.type },
            setPreferred = { device -> record.setPreferredDevice(device) },
            nameOf = { it.productName?.toString() },
            addressOf = { it.address },
        )
        if (!applied.selection.isAuto && !applied.applied) {
            Log.status(
                "Camera2Recorder",
                "Preferred audio input unavailable; recording on the system-routed input",
            )
        }
        record.startRecording()
        // Honest readback: the setter accepting a device does not prove the
        // route followed it, so compare the now-routed input against the
        // physical device that was picked (dev breadcrumb + a status line
        // when an explicit pick did not stick; recording continues either way).
        val routed = runCatching { record.routedDevice }.getOrNull()
        Log.dev(
            "Camera2Recorder",
            "audio route: wanted=${applied.selection} applied=${applied.applied} " +
                "routed=${routed?.let { "id=${it.id} type=${it.type} name=${it.productName} address=${it.address}" }}",
        )
        if (!applied.selection.isAuto && routed != null) {
            val stuck = dev.astatin3.ma.camera.platform.camera2.AudioInputDevicePolicy.isRoutedTo(
                applied.selection,
                runCatching { audioInputDevices() }.getOrDefault(emptyList())
                    .map { it.toRaw() },
                routed.toRaw(),
            )
            if (!stuck) {
                Log.status(
                    "Camera2Recorder",
                    "Preferred audio input did not route; recording on the system-routed input",
                )
            }
        }
        audioThread = Thread({
            val chunk = ByteArray(AUDIO_CHUNK_BYTES)
            var presentationUs = 0L
            val codec = audioCodec ?: return@Thread
            while (draining) {
                val read = record.read(chunk, 0, chunk.size)
                if (read <= 0) continue
                val inputIndex = try {
                    codec.dequeueInputBuffer(AUDIO_DEQUEUE_TIMEOUT_US)
                } catch (_: IllegalStateException) {
                    break
                }
                if (inputIndex < 0) continue
                val input = codec.getInputBuffer(inputIndex) ?: continue
                input.clear()
                input.put(chunk, 0, minOf(read, input.remaining()))
                val flags = if (!draining) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                codec.queueInputBuffer(inputIndex, 0, minOf(read, AUDIO_CHUNK_BYTES), presentationUs, flags)
                presentationUs += read.toLong() * 1_000_000L / (config.audioSampleRate * AUDIO_BYTES_PER_SAMPLE)
            }
        }, "Camera2RecorderAudio").apply { start() }
    }

    fun signalVideoEos() {
        try {
            videoCodec?.signalEndOfInputStream()
            encoderHandoff.markEosSignalled()
            lifecycle.markEosSignalled()
        } catch (_: IllegalStateException) {
        }
        draining = false
    }

    fun stopAudio() {
        try {
            audioRecord?.stop()
        } catch (_: IllegalStateException) {
        }
    }

    fun joinDrainAndAudio(timeoutMs: Long = DRAIN_JOIN_TIMEOUT_MS) {
        drainThread?.join(timeoutMs)
        audioThread?.join(timeoutMs)
    }

    fun finishMuxer() {
        if (muxerStarted) {
            try {
                muxer?.stop()
            } catch (_: IllegalStateException) {
            }
        }
        lifecycle.markFinalized()
    }

    fun setVideoBitrate(bitrateBps: Int) {
        videoCodec?.setParameters(Bundle().apply {
            putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrateBps)
        })
    }

    @Synchronized
    fun release() {
        stopPreviewDrain()
        draining = false
        try { audioRecord?.release() } catch (_: Exception) {}
        try { audioCodec?.stop() } catch (_: Exception) {}
        try { audioCodec?.release() } catch (_: Exception) {}
        try { videoCodec?.stop() } catch (_: Exception) {}
        try { videoCodec?.release() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        if (persistentInputSurface == null) {
            try { preparedEncoderSurface?.release() } catch (_: Exception) {}
        }
        preparedEncoderSurface = null
        encoderHandoff.markReleased()
        lifecycle.markReleased()
        audioRecord = null
        audioCodec = null
        videoCodec = null
        muxer = null
        muxerStarted = false
        videoTrackIndex = -1
        audioTrackIndex = -1
        audioTrackExpected = false
        audioMuxerRejected = false
        videoBasePtsUs = -1L
        audioBasePtsUs = -1L
        videoFrameIndex = 0L
        videoCodecStarted = false
        previewHandoff.reset()
        drainThread = null
        audioThread = null
    }

    companion object {
        private const val AUDIO_MAX_INPUT_BYTES = 16_384
        private const val AUDIO_CHUNK_BYTES = 4_096
        private const val AUDIO_BYTES_PER_SAMPLE = 2
        private const val AUDIO_DEQUEUE_TIMEOUT_US = 10_000L
        private const val DRAIN_POLL_MS = 5L
        const val DRAIN_JOIN_TIMEOUT_MS = 2_000L
    }
}

/**
 * Handoff state from the preview drain to the recording muxer.
 *
 * `MediaCodec` reports its output format exactly once
 * (`INFO_OUTPUT_FORMAT_CHANGED`). When preview drain consumes that event
 * there is no muxer yet, so the format is remembered and claimed once by
 * [Camera2RecordingCore.startDrain] to add the video track; without the
 * replay the muxer would never get a track, and claiming twice would add
 * duplicate tracks. Generic so the handoff is unit-testable without
 * Android codec types.
 */
internal class PreviewDrainHandoff<T : Any> {
    private var remembered: T? = null
    private var claimed = false

    @Synchronized
    fun remember(format: T) {
        if (!claimed) remembered = format
    }

    @Synchronized
    fun claimForMuxer(): T? {
        if (claimed) return null
        val format = remembered ?: return null
        claimed = true
        return format
    }

    @Synchronized
    fun reset() {
        remembered = null
        claimed = false
    }
}
