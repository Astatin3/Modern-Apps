package dev.astatin3.ma.gallery.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.rememberMessenger
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.data.EditExporter
import dev.astatin3.ma.gallery.domain.EditAdjustments
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.platform.FrameExtract
import dev.astatin3.ma.gallery.platform.ItemUris
import dev.astatin3.ma.gallery.platform.MotionClip
import dev.astatin3.ma.gallery.platform.MotionPhotoProbe
import dev.astatin3.ma.gallery.platform.PhotoEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** Longest preview edge; full-resolution work only happens when saving. */
private const val PREVIEW_MAX_EDGE = 1024

/** Side margin that keeps crop handles out of the system back-gesture strip. */
private val EDGE_INSET = 32.dp

/** Microseconds per millisecond, for the motion photo's XMP timestamp. */
private const val MICROS_PER_MILLI = 1000L

/**
 * Non-destructive editor for one still [item]: rotate, flip, free-aspect crop
 * and brightness/contrast/saturation, saved as a JPEG copy.
 *
 * The preview is a downscaled decode of the source. Rotation, flip and colour
 * are re-rendered off the main thread by [PhotoEditor] whenever they change;
 * the crop is a source-rectangle draw, so dragging it never re-encodes the
 * bitmap. Saving decodes the full-resolution original, applies [adjustments]
 * and hands the result to [EditExporter]; the source is never modified.
 *
 * A classic XMP motion photo (a still whose probe finds a clip) also keeps the
 * clip: the Key frame control picks a frame from the clip as the still, and
 * saving appends the original clip to the edited JPEG with a fresh XMP packet,
 * so the result stays a motion photo. Plain stills save exactly as before.
 *
 * [painterOverride] is the preview-only seam, matching the viewer's: Layoutlib
 * cannot decode MediaStore ids, so previews pass a deterministic painter and
 * the editor skips loading, transforming and saving.
 */
@Composable
fun EditorScreen(
    item: GalleryItem,
    onClose: () -> Unit,
    onSaved: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    painterOverride: Painter? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    var adjustments by remember(item.id) { mutableStateOf(EditAdjustments()) }
    var adjusting by remember { mutableStateOf(false) }
    var cropMode by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    // Classic XMP motion photos are Kind.STILL until the probe succeeds. The
    // probe's clip lives in the shared cache, so the viewer's earlier probe
    // usually populated the file already.
    var clip by remember(item.id) { mutableStateOf<MotionClip?>(null) }
    LaunchedEffect(item.id, painterOverride) {
        clip = null
        if (painterOverride != null || item.kind != Kind.STILL || item.id.toLongOrNull() == null) {
            return@LaunchedEffect
        }
        val uri = ItemUris.contentUri(item) ?: return@LaunchedEffect
        clip = MotionPhotoProbe.probe(context, uri, item.sizeBytes)
    }
    // The picked key frame becomes the editor's image; its time is kept for
    // the saved motion photo's presentation timestamp.
    var keyFrameMs by remember(item.id) { mutableStateOf<Long?>(null) }
    var keyFrame by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(keyFrameMs, clip) {
        val motion = clip ?: return@LaunchedEffect
        val position = keyFrameMs ?: return@LaunchedEffect
        keyFrame = FrameExtract.frameAt(context, Uri.fromFile(motion.cacheFile), position)
    }
    var frameSheetOpen by remember { mutableStateOf(false) }

    var previewSource by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id, painterOverride) {
        previewSource = if (painterOverride != null) null else decodeImage(context, item, PREVIEW_MAX_EDGE)
    }
    var preview by remember(item.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(
        previewSource,
        keyFrame,
        adjustments.rotationQuarterTurns,
        adjustments.flipHorizontal,
        adjustments.flipVertical,
        adjustments.brightness,
        adjustments.contrast,
        adjustments.saturation,
    ) {
        val source = keyFrame ?: previewSource ?: return@LaunchedEffect
        // The crop is drawn from a source rectangle below, so the rendered
        // preview always keeps the full transformed image.
        val geometry = adjustments.copy(cropLeft = 0f, cropTop = 0f, cropRight = 1f, cropBottom = 1f)
        preview = PhotoEditor.edit(source, geometry).asImageBitmap()
    }

    val saveLabel = stringResource(R.string.editor_save)
    val saveFailedMessage = stringResource(R.string.editor_save_failed)
    // Picking a key frame alone changes the saved still, so it is never an
    // identity edit even when every adjustment is untouched.
    val canSave = !saving && (!adjustments.isIdentity || keyFrameMs != null)
    val onSave: () -> Unit = {
        val edit = adjustments
        if (canSave) {
            saving = true
            scope.launch {
                val saved =
                    saveEdit(
                        context = context,
                        item = item,
                        adjustments = edit,
                        clip = clip,
                        keyFrame = keyFrame,
                        keyFrameMs = keyFrameMs,
                    )
                saving = false
                if (saved == null) {
                    messenger.show(saveFailedMessage)
                } else {
                    onSaved(saved)
                }
            }
        }
    }

    AppScaffold(
        title = stringResource(R.string.editor_title),
        modifier = modifier,
        onClose = onClose,
        actions = {
            IconButton(onClick = onSave, enabled = canSave) {
                IconSave(modifier = Modifier.clearAndSetSemantics { contentDescription = saveLabel })
            }
        },
        bottomBar = {
            EditorControls(
                adjustments = adjustments,
                adjusting = adjusting,
                cropMode = cropMode,
                onAdjustments = { adjustments = it },
                onRotate = { delta ->
                    adjustments =
                        adjustments
                            .copy(rotationQuarterTurns = adjustments.rotationQuarterTurns + delta)
                            .normalized()
                },
                onFlip = { adjustments = adjustments.copy(flipHorizontal = !adjustments.flipHorizontal) },
                onToggleAdjust = { adjusting = !adjusting },
                onToggleCrop = { cropMode = !cropMode },
                onKeyFrame = if (clip != null) ({ frameSheetOpen = true }) else null,
            )
        },
        containerColor = Color.Black,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    // The crop starts on the image edges and its handles are
                    // the only crop gesture; keep them out of the system
                    // back-gesture strip at the screen edges.
                    .padding(horizontal = EDGE_INSET)
                    .onSizeChanged { containerSize = it },
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = preview
                if (painterOverride != null) {
                    Image(
                        painter = painterOverride,
                        contentDescription = item.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                } else if (bitmap != null) {
                    EditorPreview(
                        bitmap = bitmap,
                        crop = adjustments,
                        fullImage = cropMode,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (cropMode && bitmap != null) {
                    EditorCropOverlay(
                        imageRect =
                            fitRect(
                                Size(containerSize.width.toFloat(), containerSize.height.toFloat()),
                                bitmap.width,
                                bitmap.height,
                            ),
                        crop = adjustments,
                        onCropChange = { adjustments = it },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            val motion = clip
            if (frameSheetOpen && motion != null) {
                EditorFrameSheet(
                    clip = motion,
                    selectedMs = keyFrameMs,
                    onSelect = { ms ->
                        keyFrameMs = ms
                        frameSheetOpen = false
                    },
                    onDismiss = { frameSheetOpen = false },
                )
            }
        }
    }
}

/**
 * Paints [bitmap] fitted and centred, cropped by [crop] unless [fullImage] is
 * set (crop mode shows the whole frame under the overlay).
 */
@Composable
private fun EditorPreview(
    bitmap: ImageBitmap,
    crop: EditAdjustments,
    fullImage: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val source =
            if (fullImage) {
                IntRect(0, 0, bitmap.width, bitmap.height)
            } else {
                cropSourceRect(bitmap.width, bitmap.height, crop)
            }
        val destination = fitRect(size, source.width, source.height)
        drawImage(
            image = bitmap,
            srcOffset = IntOffset(source.left, source.top),
            srcSize = IntSize(source.width, source.height),
            dstOffset = IntOffset(destination.left.roundToInt(), destination.top.roundToInt()),
            dstSize = IntSize(destination.width.roundToInt(), destination.height.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
    }
}

/** Decodes [item] with EXIF orientation applied; [maxEdge] <= 0 means full size. */
private suspend fun decodeImage(
    context: Context,
    item: GalleryItem,
    maxEdge: Int,
): Bitmap? =
    withContext(Dispatchers.IO) {
        val uri = ItemUris.contentUri(item) ?: return@withContext null
        runCatching {
            ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(context.contentResolver, uri),
            ) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                if (maxEdge > 0) {
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > maxEdge) {
                        val scale = maxEdge.toFloat() / longest
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            }
        }.getOrNull()
    }

/**
 * Full-resolution edit and export; recycles only the bitmaps it decoded or
 * created. A motion photo's original clip is appended to the edited still; the
 * still is the picked key frame (or the source still when none was picked) and
 * the presentation timestamp follows the same choice.
 */
private suspend fun saveEdit(
    context: Context,
    item: GalleryItem,
    adjustments: EditAdjustments,
    clip: MotionClip?,
    keyFrame: Bitmap?,
    keyFrameMs: Long?,
): Uri? =
    withContext(Dispatchers.IO) {
        val frame =
            if (clip != null && keyFrameMs != null) {
                keyFrame ?: FrameExtract.frameAt(context, Uri.fromFile(clip.cacheFile), keyFrameMs)
            } else {
                null
            }
        // Chosen a key frame but it cannot be decoded: fail rather than save
        // the original still under a timestamp that claims otherwise.
        if (clip != null && keyFrameMs != null && frame == null) return@withContext null
        val decoded = if (frame == null) decodeImage(context, item, maxEdge = 0) else null
        val source = frame ?: decoded ?: return@withContext null
        val edited = PhotoEditor.edit(source, adjustments)
        val saved =
            if (clip != null) {
                val jpeg = edited.toJpeg()
                val clipBytes = clip.cacheFile.readBytes()
                if (jpeg == null) {
                    null
                } else {
                    EditExporter.saveMotion(
                        context = context,
                        stillJpeg = jpeg,
                        clip = clipBytes,
                        presentationTimestampUs =
                            keyFrameMs?.let { it * MICROS_PER_MILLI } ?: clip.presentationTimestampUs ?: -1L,
                        item = item,
                    )
                }
            } else {
                EditExporter.save(context, edited, item)
            }
        edited.recycle()
        decoded?.recycle()
        if (frame != null && frame !== keyFrame) frame.recycle()
        saved
    }

/** Encodes [this] as a JPEG at [EditExporter.JPEG_QUALITY], or null when encoding fails. */
private fun Bitmap.toJpeg(): ByteArray? =
    ByteArrayOutputStream().use { out ->
        if (compress(Bitmap.CompressFormat.JPEG, EditExporter.JPEG_QUALITY, out)) out.toByteArray() else null
    }
