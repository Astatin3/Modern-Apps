package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import dev.astatin3.ma.gallery.domain.EditAdjustments
import kotlin.math.min
import kotlin.math.roundToInt

/** Corner a crop drag is moving. */
private enum class CropCorner { TopLeft, TopRight, BottomLeft, BottomRight }

/**
 * Draggable crop rectangle over [imageRect] (container pixels).
 *
 * The area outside the rectangle is dimmed and the four corners carry handles
 * with a free aspect ratio; dragging inside the rectangle moves it. A drag is
 * clamped to the image and to the model's minimum crop extent by
 * [EditAdjustments.normalized]. The overlay only owns
 * the gesture and the paint — the crop value stays with the caller.
 */
@Composable
internal fun EditorCropOverlay(
    imageRect: Rect,
    crop: EditAdjustments,
    onCropChange: (EditAdjustments) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (imageRect.width <= 0f || imageRect.height <= 0f) return
    // 48dp touch target: the crop starts on the image edges, which collide with
    // the system back-gesture zone, so the grab area must reach well inside.
    val handleRadius = with(LocalDensity.current) { 48.dp.toPx() }
    val latestCrop by rememberUpdatedState(crop)
    val latestOnCropChange by rememberUpdatedState(onCropChange)
    Canvas(
        modifier.pointerInput(imageRect, handleRadius) {
            // The corner is chosen from the *down* position: detectDragGestures
            // reports the position after touch slop, which is already tens of
            // pixels away from a handle the user aimed at.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                val rect = cropRect(imageRect, latestCrop)
                val corner = nearestCorner(down.position, rect, handleRadius)
                if (corner == null && !rect.contains(down.position)) return@awaitEachGesture
                drag(down.id) { change ->
                    // Read the delta before consuming: positionChange() is
                    // reported as zero once the change is consumed.
                    val delta = change.positionChange()
                    change.consume()
                    val dx = delta.x / imageRect.width
                    val dy = delta.y / imageRect.height
                    latestOnCropChange(
                        if (corner != null) latestCrop.dragged(corner, dx, dy) else latestCrop.moved(dx, dy),
                    )
                }
            }
        },
    ) {
        val rect = cropRect(imageRect, latestCrop)
        val scrim = Color.Black.copy(alpha = 0.55f)
        drawRect(scrim, imageRect.topLeft, Size(imageRect.width, (rect.top - imageRect.top).coerceAtLeast(0f)))
        drawRect(
            scrim,
            Offset(imageRect.left, rect.bottom),
            Size(imageRect.width, (imageRect.bottom - rect.bottom).coerceAtLeast(0f)),
        )
        drawRect(
            scrim,
            Offset(imageRect.left, rect.top),
            Size((rect.left - imageRect.left).coerceAtLeast(0f), rect.height),
        )
        drawRect(
            scrim,
            Offset(rect.right, rect.top),
            Size((imageRect.right - rect.right).coerceAtLeast(0f), rect.height),
        )
        drawRect(Color.White, rect.topLeft, rect.size, style = Stroke(width = 1.dp.toPx()))
        val dot = 9.dp.toPx()
        drawCircle(Color.White, dot, rect.topLeft)
        drawCircle(Color.White, dot, Offset(rect.right, rect.top))
        drawCircle(Color.White, dot, Offset(rect.left, rect.bottom))
        drawCircle(Color.White, dot, Offset(rect.right, rect.bottom))
    }
}

/** The image's laid-out rectangle for a `ContentScale.Fit` paint of [width]x[height]. */
internal fun fitRect(
    container: Size,
    width: Int,
    height: Int,
): Rect {
    if (container.width <= 0f || container.height <= 0f || width <= 0 || height <= 0) return Rect.Zero
    val scale = min(container.width / width, container.height / height)
    val fitted = Size(width * scale, height * scale)
    return Rect(
        Offset((container.width - fitted.width) / 2f, (container.height - fitted.height) / 2f),
        fitted,
    )
}

/** [crop] in container pixels, inside [imageRect]. */
private fun cropRect(
    imageRect: Rect,
    crop: EditAdjustments,
): Rect =
    Rect(
        left = imageRect.left + crop.cropLeft * imageRect.width,
        top = imageRect.top + crop.cropTop * imageRect.height,
        right = imageRect.left + crop.cropRight * imageRect.width,
        bottom = imageRect.top + crop.cropBottom * imageRect.height,
    )

/**
 * The integer source rectangle [crop] selects inside a [width]x[height] bitmap.
 *
 * Uses the same rounding and clamping as `PhotoEditor`'s crop, so the preview
 * shows exactly the pixels the exporter will write.
 */
internal fun cropSourceRect(
    width: Int,
    height: Int,
    crop: EditAdjustments,
): IntRect {
    val left = (crop.cropLeft * width).roundToInt().coerceIn(0, width - 1)
    val top = (crop.cropTop * height).roundToInt().coerceIn(0, height - 1)
    val right = (crop.cropRight * width).roundToInt().coerceIn(left + 1, width)
    val bottom = (crop.cropBottom * height).roundToInt().coerceIn(top + 1, height)
    return IntRect(left, top, right, bottom)
}

private fun nearestCorner(
    position: Offset,
    rect: Rect,
    radius: Float,
): CropCorner? {
    val corners =
        listOf(
            CropCorner.TopLeft to rect.topLeft,
            CropCorner.TopRight to Offset(rect.right, rect.top),
            CropCorner.BottomLeft to Offset(rect.left, rect.bottom),
            CropCorner.BottomRight to Offset(rect.right, rect.bottom),
        )
    val nearest = corners.minBy { (_, corner) -> (corner - position).getDistance() }
    return nearest.first.takeIf { (nearest.second - position).getDistance() <= radius }
}

/** Moves one corner by a normalized drag delta, then repairs the rectangle. */
private fun EditAdjustments.dragged(
    corner: CropCorner,
    dx: Float,
    dy: Float,
): EditAdjustments =
    when (corner) {
        CropCorner.TopLeft -> copy(cropLeft = cropLeft + dx, cropTop = cropTop + dy)
        CropCorner.TopRight -> copy(cropRight = cropRight + dx, cropTop = cropTop + dy)
        CropCorner.BottomLeft -> copy(cropLeft = cropLeft + dx, cropBottom = cropBottom + dy)
        CropCorner.BottomRight -> copy(cropRight = cropRight + dx, cropBottom = cropBottom + dy)
    }.normalized()
