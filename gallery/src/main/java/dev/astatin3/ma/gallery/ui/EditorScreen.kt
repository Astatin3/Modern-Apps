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
import dev.astatin3.ma.gallery.platform.ItemUris
import dev.astatin3.ma.gallery.platform.PhotoEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Longest preview edge; full-resolution work only happens when saving. */
private const val PREVIEW_MAX_EDGE = 1024

/** Side margin that keeps crop handles out of the system back-gesture strip. */
private val EDGE_INSET = 32.dp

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

    var previewSource by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id, painterOverride) {
        previewSource = if (painterOverride != null) null else decodeImage(context, item, PREVIEW_MAX_EDGE)
    }
    var preview by remember(item.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(
        previewSource,
        adjustments.rotationQuarterTurns,
        adjustments.flipHorizontal,
        adjustments.flipVertical,
        adjustments.brightness,
        adjustments.contrast,
        adjustments.saturation,
    ) {
        val source = previewSource ?: return@LaunchedEffect
        // The crop is drawn from a source rectangle below, so the rendered
        // preview always keeps the full transformed image.
        val geometry = adjustments.copy(cropLeft = 0f, cropTop = 0f, cropRight = 1f, cropBottom = 1f)
        preview = PhotoEditor.edit(source, geometry).asImageBitmap()
    }

    val saveLabel = stringResource(R.string.editor_save)
    val saveFailedMessage = stringResource(R.string.editor_save_failed)
    val canSave = !saving && !adjustments.isIdentity
    val onSave: () -> Unit = {
        val edit = adjustments
        if (canSave) {
            saving = true
            scope.launch {
                val saved = saveEdit(context, item, edit)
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
            )
        },
        containerColor = Color.Black,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color.Black)
                // The crop starts on the image edges and its handles are the
                // only crop gesture; keep them out of the system back-gesture
                // strip at the screen edges.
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

/** Full-resolution edit and export; recycles only the bitmaps it decoded/created. */
private suspend fun saveEdit(
    context: Context,
    item: GalleryItem,
    adjustments: EditAdjustments,
): Uri? =
    withContext(Dispatchers.IO) {
        val source = decodeImage(context, item, maxEdge = 0) ?: return@withContext null
        val edited = PhotoEditor.edit(source, adjustments)
        val saved = EditExporter.save(context, edited, item)
        edited.recycle()
        source.recycle()
        saved
    }
