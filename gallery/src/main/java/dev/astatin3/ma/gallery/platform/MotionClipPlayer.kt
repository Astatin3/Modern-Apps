package dev.astatin3.ma.gallery.platform

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW

/**
 * Plays a motion clip over its still: muted autoplay each time its page settles,
 * a long press replays it with audio.
 *
 * The surface only exists while the player is actually playing, so the still
 * shows through before the first frame and after the clip ends. The player is
 * released in [DisposableEffect] when the page leaves composition.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun MotionClipPlayer(
    uri: Uri,
    isSettledPage: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val audioAttributes =
        remember {
            AudioAttributes
                .Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()
        }
    val player =
        remember(uri) {
            ExoPlayer
                .Builder(context)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .build()
                .apply {
                    setMediaItem(MediaItem.fromUri(uri))
                    volume = 0f
                    repeatMode = Player.REPEAT_MODE_OFF
                    prepare()
                }
        }
    var isPlaying by remember(uri) { mutableStateOf(false) }

    LaunchedEffect(player, isSettledPage) {
        if (isSettledPage) {
            player.seekTo(0)
            player.volume = 0f
            player.play()
        } else {
            player.pause()
        }
    }

    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }
            }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    Box(
        modifier.longPressReplay(player),
    ) {
        if (isPlaying) {
            PlayerSurface(
                player = player,
                modifier = Modifier.fillMaxSize(),
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            )
        }
    }
}

/**
 * Long press replays with audio only while the finger is down: the clip
 * restarts at full volume for the hold and both stop when the gesture ends.
 */
private fun Modifier.longPressReplay(player: ExoPlayer): Modifier =
    pointerInput(player) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (awaitLongPressOrCancellation(down.id) != null) {
                player.volume = 1f
                player.seekTo(0)
                player.play()
                do {
                    val event = awaitPointerEvent()
                } while (event.changes.any { it.pressed })
                player.volume = 0f
            }
        }
    }
