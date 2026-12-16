package dev.astatin3.ma.gallery.platform

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import com.vayunmathur.library.media.VideoPosterTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream

/**
 * Reads the camera's Motion Photo marker from a video file's trailing poster
 * box ([VideoPosterTag]).
 *
 * A motion take is an ordinary MP4 with no sidecar and no still, so its kind is
 * decided by that box: the camera writes motion takes with the flag set and the
 * gallery presents a flagged clip as a photo (no player, no duration), never as
 * a video. Any read failure means "not a motion photo" so a foreign or
 * truncated file stays a plain video.
 */
object MotionClipTag {
    /**
     * The clip of a clip-file motion photo: the item's own video, described the
     * way the editor's key-frame picker needs it. Null when the retriever
     * cannot read it, so the editor stays on the plain photo path.
     */
    suspend fun clip(
        context: Context,
        uri: Uri,
    ): MotionClip? =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                val descriptor =
                    context.contentResolver.openAssetFileDescriptor(uri, "r")
                        ?: return@withContext null
                val clip =
                    descriptor.use {
                        // An explicit fd/offset/length read: the MediaStore
                        // file URI's duration metadata is not always reported
                        // through the context-based overload.
                        retriever.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                        MotionClip(
                            uri = uri,
                            durationMs =
                                retriever
                                    .metadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                    .takeIf { value -> value > 0 }
                                    ?: mediaStoreDuration(context, uri),
                            width =
                                retriever
                                    .metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                                    .toInt(),
                            height =
                                retriever
                                    .metadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                                    .toInt(),
                        )
                    }
                clip
            } catch (_: RuntimeException) {
                null
            } finally {
                retriever.release()
            }
        }

    private fun MediaMetadataRetriever.metadata(key: Int): Long =
        extractMetadata(key)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

    private fun mediaStoreDuration(
        context: Context,
        uri: Uri,
    ): Long =
        runCatching {
            context.contentResolver
                .query(uri, arrayOf(MediaStore.Video.VideoColumns.DURATION), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getLong(0).coerceAtLeast(0L) else 0L
                } ?: 0L
        }.getOrDefault(0L)

    /**
     * The clip's trailing poster box, or null when the file has none. One read
     * answers both questions the scan needs: whether the clip is a Motion Photo
     * payload and which key frame the camera picked at capture.
     */
    fun poster(
        resolver: ContentResolver,
        uri: Uri,
    ): VideoPosterTag.Poster? =
        runCatching {
            val descriptor = resolver.openFileDescriptor(uri, "r") ?: return@runCatching null
            FileInputStream(descriptor.fileDescriptor).use { stream ->
                stream.channel.use { channel -> VideoPosterTag.read(channel) }
            }
        }.getOrNull()

    /**
     * The poster JPEG as a bitmap: the frame the camera picked at capture.
     * Decoding it takes milliseconds, unlike a frame decoded from the clip (a
     * few hundred milliseconds), so the editor paints it while that runs.
     */
    suspend fun posterFrame(
        context: Context,
        uri: Uri,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            val jpeg = poster(context.contentResolver, uri)?.jpeg ?: return@withContext null
            runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }.getOrNull()
        }
}
