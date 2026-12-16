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
import dev.astatin3.ma.gallery.platform.MotionClipTag
import dev.astatin3.ma.gallery.platform.MotionPhotoProbe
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
 * A classic XMP motion photo (a still whose probe finds a clip) shows a Key
 * frame control that picks a frame from the clip as the edit's source. The clip
 * is never written to the output: saving always produces a plain JPEG.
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

    // Classic XMP motion photos are Kind.STILL until the probe succeeds; the
    // probe's clip lives in the shared cache, so the viewer's earlier probe
    // usually populated the file already. A clip-file motion photo (issue 0033)
    // is already Kind.MOTION and its own file is the clip.
    var clip by remember(item.id) { mutableStateOf<MotionClip?>(null) }
    LaunchedEffect(item.id, painterOverride) {
        clip = null
        if (painterOverride != null) return@LaunchedEffect
        val uri = ItemUris.contentUri(item) ?: return@LaunchedEffect
        clip =
            when {
                item.kind == Kind.MOTION -> MotionClipTag.clip(context, uri)
                item.kind == Kind.STILL && item.id.toLongOrNull() != null ->
                    MotionPhotoProbe.probe(context, uri, item.sizeBytes)
                else -> null
            }
    }
    // A motion item has no still of its own: its first frame is the source the
    // editor starts from, so the tools always have an image to work on.
    val motionItem = item.kind == Kind.MOTION
    // The picked key frame becomes the editor's image; its time is kept for
    // the saved motion photo's presentation timestamp. A motion clip starts on
    // the key frame the camera picked at capture (its resolved cover), so the
    // editor opens on the same frame the grid and viewer show.
    var keyFrameMs by remember(item.id) {
        mutableStateOf(if (item.kind == Kind.MOTION) item.coverMs else null)
    }
    var keyFrame by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    // A frame decoded from the clip costs a few hundred milliseconds on this
    // class of device, so the editor first paints the key frame the camera
    // embedded as a JPEG in the clip, then swaps in the preview decode when it
    // lands.
    LaunchedEffect(item.id, motionItem) {
        if (!motionItem || keyFrame != null) return@LaunchedEffect
        val uri = ItemUris.contentUri(item) ?: return@LaunchedEffect
        val poster = MotionClipTag.posterFrame(context, uri)
        if (poster != null && keyFrame == null) keyFrame = poster
    }
    LaunchedEffect(keyFrameMs, clip, motionItem) {
        val motion = clip ?: return@LaunchedEffect
        val position = keyFrameMs ?: if (motionItem) 0L else return@LaunchedEffect
        // Preview resolution: a full-resolution decode of a 4K clip takes
        // long enough to stall the editor, and the save path decodes the full
        // frame again on its own.
        keyFrame = FrameExtract.scaledFrameAt(context, motion.uri, position, PREVIEW_MAX_EDGE)
    }
    var frameSheetOpen by remember { mutableStateOf(false) }

    var previewSource by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id, painterOverride, motionItem) {
        previewSource =
            if (painterOverride != null || motionItem) {
                null
            } else {
                decodeImage(context, item, PREVIEW_MAX_EDGE)
            }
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
    val canSave = !saving && (!adjustments.isIdentity || keyFrameMs != null || motionItem)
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
                    initialFrame = keyFrame,
                    onSelect = { ms -> keyFrameMs = ms },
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
 * created. The still is the picked key frame (or the source still when none was
 * picked); the motion clip is only read, never appended, so every save is a
 * plain JPEG like any other photo edit.
 */
private suspend fun saveEdit(
    context: Context,
    item: GalleryItem,
    adjustments: EditAdjustments,
    clip: MotionClip?,
    keyFrameMs: Long?,
): Uri? =
    withContext(Dispatchers.IO) {
        // A motion item is saved from its key frame (its first frame until the
        // user picks another); a classic motion still keeps its own still when
        // no frame was picked. The frame is decoded here at full resolution
        // rather than reusing the editor's preview bitmap, which is downscaled.
        val position = keyFrameMs ?: if (item.kind == Kind.MOTION) 0L else null
        val frame =
            if (clip != null && position != null) {
                FrameExtract.frameAt(context, clip.uri, position)
            } else {
                null
            }
        // Chosen a key frame but it cannot be decoded: fail rather than
        // silently save the original still instead.
        if (clip != null && position != null && frame == null) return@withContext null
        val decoded = if (frame == null) decodeImage(context, item, maxEdge = 0) else null
        val source = frame ?: decoded ?: return@withContext null
        val edited = PhotoEditor.edit(source, adjustments)
        val saved = EditExporter.save(context, edited, item)
        edited.recycle()
        decoded?.recycle()
        frame?.recycle()
        saved
    }
