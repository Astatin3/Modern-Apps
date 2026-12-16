package dev.astatin3.ma.camera.platform

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.vayunmathur.library.log.Log
import android.hardware.camera2.CameraManager
import android.util.Size
import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.platform.camera2.CharacteristicsFacade
import dev.astatin3.ma.camera.platform.camera2.HighSpeedPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Minimum fps that counts as true high-frame-rate; gallery thumbnail size. */
private const val HFR_MIN_FPS = 60
private const val THUMBNAIL_SIDE_PX = 96

/**
 * Probe whether the BACK lens supports true high-speed video. Runs once at startup.
 * Does not affect other modes' quality.
 */
internal suspend fun CameraViewModel.probeSloMoSupport(): Boolean {
    // Camera2 probe: the BACK lens offers a constrained high-speed
    // operating point (planner selection over the characteristics
    // snapshot). Runs off the startup path; the first preview frame
    // never waits on it.
    return withContext(Dispatchers.Default) {
        try {
            ensureLensesEnumerated()
            val manager = app.getSystemService(CameraManager::class.java)
                ?: return@withContext false
            val lensId = CharacteristicsFacade.resolveCamera2Id(manager, LensFacing.BACK)
                ?: return@withContext false
            val facade = CharacteristicsFacade.tryFromCameraManager(manager, lensId)
                ?: return@withContext false
            val selection = HighSpeedPlanner.select(facade.snapshot)
            selection != null && selection.captureFps >= HFR_MIN_FPS
        } catch (e: IllegalStateException) {
            Log.status("SloMo", "Slo-Mo probe failed", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status("SloMo", "Slo-Mo probe failed", e)
            false
        }
    }
}

/** The last-capture tile: the bitmap and the URI it was actually loaded from. */
internal class LoadedThumbnail(val uri: Uri, val bitmap: Bitmap)

/**
 * Loads the last-capture tile for [uri], falling back to the newest MediaStore
 * image or video under DCIM when the persisted capture no longer resolves
 * (deleted, revoked), so a vanished capture never leaves a blank tile.
 */
internal suspend fun CameraViewModel.loadLastCaptureThumbnail(uri: Uri?): LoadedThumbnail? =
    withContext(Dispatchers.IO) {
        if (uri != null) {
            decodeThumbnail(uri)?.let { return@withContext LoadedThumbnail(uri, it) }
        }
        val newest = newestGalleryUri() ?: return@withContext null
        decodeThumbnail(newest)?.let { LoadedThumbnail(newest, it) }
    }

/**
 * One URI's thumbnail: the platform's cached thumbnail first, then a sampled
 * stream decode for URIs it cannot thumbnail (SAF documents). Never buffers a
 * whole file in memory.
 */
private fun CameraViewModel.decodeThumbnail(uri: Uri): Bitmap? {
    try {
        app.contentResolver.loadThumbnail(uri, Size(THUMBNAIL_SIDE_PX, THUMBNAIL_SIDE_PX), null)
            ?.let { return it }
    } catch (e: java.io.IOException) {
        Log.status("CameraViewModel", "loadThumbnail failed; trying stream decode", e)
    } catch (e: SecurityException) {
        Log.status("CameraViewModel", "loadThumbnail failed", e)
    }
    return decodeThumbnailStream(uri)
}

/** Sampled decode straight from the provider stream, bounded to [THUMBNAIL_SIDE_PX]. */
private fun CameraViewModel.decodeThumbnailStream(uri: Uri): Bitmap? =
    try {
        val resolver = app.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, THUMBNAIL_SIDE_PX)
            }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    } catch (e: java.io.IOException) {
        Log.status("CameraViewModel", "Failed to load gallery thumbnail", e)
        null
    } catch (e: SecurityException) {
        Log.status("CameraViewModel", "Failed to load gallery thumbnail", e)
        null
    }

/** Newest MediaStore image or video under DCIM, the gallery's main root. */
private fun CameraViewModel.newestGalleryUri(): Uri? =
    runCatching {
        val selection =
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?) AND " +
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args =
            arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                "${Environment.DIRECTORY_DCIM}/%",
            )
        val sort =
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC, ${MediaStore.MediaColumns._ID} DESC"
        app.contentResolver
            .query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE),
                selection,
                args,
                sort,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val collection =
                    if (cursor.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                ContentUris.withAppendedId(collection, cursor.getLong(0))
            }
    }.getOrNull()

/**
 * Sample-sized bitmap decoded from in-memory JPEG [bytes], or null when the
 * container is not decodable here (the provider path then handles it). Bounds
 * are parsed without allocating pixels, so a large still stays cheap.
 */
internal fun thumbnailFromJpegBytes(bytes: ByteArray): Bitmap? =
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, THUMBNAIL_SIDE_PX)
            }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    } catch (e: IllegalArgumentException) {
        Log.status("CameraViewModel", "Failed to decode capture thumbnail", e)
        null
    }

/** [bitmap] scaled down into the tile box (never upscaled). */
internal fun thumbnailFromBitmap(bitmap: Bitmap): Bitmap {
    val maxSide = maxOf(bitmap.width, bitmap.height)
    if (maxSide <= THUMBNAIL_SIDE_PX) return bitmap
    val scale = THUMBNAIL_SIDE_PX.toFloat() / maxSide
    return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * scale).roundToInt().coerceAtLeast(1),
        (bitmap.height * scale).roundToInt().coerceAtLeast(1),
        true,
    )
}

private fun sampleSizeFor(width: Int, height: Int, maxSide: Int): Int {
    if (width <= 0 || height <= 0) return 1
    var sample = 1
    while ((width / sample) > maxSide * 2 || (height / sample) > maxSide * 2) sample *= 2
    return sample
}
