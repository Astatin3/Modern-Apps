package dev.astatin3.ma.gallery.platform

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.delay

/**
 * Plays a video page over its poster, with tap-to-toggle playback and a seek bar.
 *
 * The poster is painted by the caller underneath this overlay, so nothing here
 * is drawn until the user starts playback: the `TextureView` surface stays
 * transparent before its first frame. Once started it remains, so a paused
 * video keeps its frame instead of falling back to the poster. The surface
 * attaches at page size and then shrinks to the decoded display aspect ratio
 * as soon as the player reports it, so the picture is letterboxed instead of
 * stretched. The page-sized attach matters: the decoder cannot produce a frame
 * (or a size) until a surface exists, so gating the surface on a known size
 * would deadlock both.
 *
 * Playback never starts on its own: a tap starts it, pauses it, or (after the
 * end) restarts it from the beginning. It pauses when the page is no longer
 * settled, when the lifecycle reaches `ON_STOP`, and is released when the page
 * leaves composition. The seek bar and play affordance show only while paused;
 * while playing the page is left alone so the frame is unobstructed. Seeking is
 * committed on drag release, not on every pixel of the drag.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoClipPlayer(
    uri: Uri,
    isSettledPage: Boolean,
    modifier: Modifier = Modifier,
    onPlayingChange: (Boolean) -> Unit = {},
) {
    val playback = rememberVideoPlayback(uri, isSettledPage, onPlayingChange)
    val player = playback.player
    var sliderValue by remember(uri) { mutableFloatStateOf(0f) }
    var isScrubbing by remember(uri) { mutableStateOf(false) }
    Box(modifier) {
        if (playback.hasStarted) {
            val aspect = playback.displayAspectRatio
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlayerSurface(
                    player = player,
                    modifier =
                        if (aspect > 0f) {
                            Modifier.aspectRatio(aspect)
                        } else {
                            Modifier.fillMaxSize()
                        },
                    surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                )
            }
        }
        // The tap layer sits above the surface but below the paused controls.
        Box(Modifier.fillMaxSize().togglePlayback(player))
        if (!playback.isPlaying) {
            IconPlayCircle(
                modifier = Modifier.align(Alignment.Center).size(72.dp),
                tint = Color.White,
            )
            VideoSeekBar(
                positionMs = if (isScrubbing) sliderValue.toLong() else playback.positionMs,
                durationMs = playback.durationMs,
                sliderValue = sliderValue,
                isScrubbing = isScrubbing,
                onValueChange = { value ->
                    isScrubbing = true
                    sliderValue = value
                },
                onValueChangeFinished = {
                    player.seekTo(sliderValue.toLong())
                    playback.positionMs = sliderValue.toLong()
                    isScrubbing = false
                },
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 8.dp, end = 8.dp, bottom = 64.dp),
            )
        }
    }
}

/**
 * The player and its live playback state, owned for as long as [uri] is shown.
 * Everything that keeps the player in step with the page lives here.
 */
private class VideoPlayback(
    val player: ExoPlayer,
) {
    var isPlaying by mutableStateOf(false)
    var hasStarted by mutableStateOf(false)
    var durationMs by mutableLongStateOf(0L)
    var positionMs by mutableLongStateOf(0L)
    var displayAspectRatio by mutableFloatStateOf(0f)
}

@OptIn(UnstableApi::class)
@Composable
private fun rememberVideoPlayback(
    uri: Uri,
    isSettledPage: Boolean,
    onPlayingChange: (Boolean) -> Unit,
): VideoPlayback {
    val context = LocalContext.current
    val player = rememberVideoPlayer(context, uri)
    val playback = remember(player) { VideoPlayback(player) }
    val latestOnPlayingChange by rememberUpdatedState(onPlayingChange)
    DisposableEffect(player) {
        val listener = player.playbackListener(playback) { latestOnPlayingChange(it) }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, isSettledPage) {
        if (!isSettledPage) player.pause()
    }
    PauseOnStop(player)
    LaunchedEffect(player, playback.isPlaying) {
        while (playback.isPlaying) {
            playback.positionMs = player.currentPosition
            delay(POSITION_POLL_MS)
        }
        playback.positionMs = player.currentPosition
    }
    return playback
}

@OptIn(UnstableApi::class)
@Composable
private fun rememberVideoPlayer(
    context: Context,
    uri: Uri,
): ExoPlayer {
    val audioAttributes =
        remember {
            AudioAttributes
                .Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()
        }
    return remember(uri) {
        ExoPlayer
            .Builder(context)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
            }
    }
}

/** Mirrors the player's playing/ready state into [playback]. */
private fun ExoPlayer.playbackListener(
    playback: VideoPlayback,
    onPlayingChange: (Boolean) -> Unit,
): Player.Listener =
    object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            playback.isPlaying = playing
            if (playing) playback.hasStarted = true
            onPlayingChange(playing)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            val aspect = videoSize.displayAspectRatio()
            if (aspect > 0f) playback.displayAspectRatio = aspect
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                playback.durationMs = this@playbackListener.duration.coerceAtLeast(0L)
                playback.positionMs = this@playbackListener.currentPosition
                val aspect = this@playbackListener.videoSize.displayAspectRatio()
                if (aspect > 0f) playback.displayAspectRatio = aspect
            }
        }
    }

/** Backgrounding the app stops playback; returning never restarts it. */
@Composable
private fun PauseOnStop(player: ExoPlayer) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) player.pause()
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** A tap toggles playback, restarting a finished video from the beginning. */
private fun Modifier.togglePlayback(player: ExoPlayer): Modifier =
    pointerInput(player) {
        detectTapGestures {
            if (player.isPlaying) {
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.play()
            }
        }
    }

/** Elapsed, scrubber and total for a paused video; the range is fixed at prepare. */
@Composable
private fun VideoSeekBar(
    positionMs: Long,
    durationMs: Long,
    sliderValue: Float,
    isScrubbing: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val max = durationMs.coerceAtLeast(1L).toFloat()
    val value = if (isScrubbing) sliderValue else positionMs.toFloat()
    Row(
        modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatPosition(positionMs),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
        Slider(
            value = value.coerceIn(0f, max),
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            enabled = durationMs > 0,
            valueRange = 0f..max,
            onValueChangeFinished = onValueChangeFinished,
        )
        Text(
            text = formatPosition(durationMs),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** `m:ss` for a playback position; sub-second values still read `0:00`. */
private fun formatPosition(positionMs: Long): String {
    val totalSeconds = (positionMs / 1000).coerceAtLeast(0)
    val seconds = totalSeconds % 60
    val minutes = totalSeconds / 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

/**
 * Display aspect ratio, corrected for anamorphic pixels. media3 already applies
 * rotation and swaps the reported axes for 90/270, so no rotation math here.
 * Returns 0 until the size is known.
 */
private fun VideoSize.displayAspectRatio(): Float {
    val pixelRatio = if (pixelWidthHeightRatio > 0f) pixelWidthHeightRatio else 1f
    val w = width * pixelRatio
    val h = height.toFloat()
    return if (w > 0f && h > 0f) w / h else 0f
}

/** How often the elapsed label catches up with the player while playing. */
private const val POSITION_POLL_MS = 200L
