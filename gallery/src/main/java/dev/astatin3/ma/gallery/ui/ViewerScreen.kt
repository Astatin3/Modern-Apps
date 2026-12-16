package dev.astatin3.ma.gallery.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.rememberMessenger
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.data.FrameExporter
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.platform.BurstFrames
import dev.astatin3.ma.gallery.platform.ItemUris
import dev.astatin3.ma.gallery.platform.MotionClip
import dev.astatin3.ma.gallery.platform.MotionPhotoProbe
import kotlinx.coroutines.launch

/**
 * Full-screen pager viewer over [items], opening at [startId].
 *
 * [items] arrives newest first; pages run oldest to newest left to right, so the
 * newest media sits at the right edge and older items are reached by paging
 * left. Chrome is drawn inside the black content because the design is full-bleed:
 * [AppScaffold] supplies insets but no bars. Classic XMP motion photos are
 * probed per settled page for the LIVE label; their clip is never played.
 * Video pages resolve their content URI so [ViewerPage] can paint the cover
 * poster and play the file. Burst frames resolve on IO, and [painterOverride]
 * is the preview-only painter seam.
 *
 * Cover writes are delegated to [onSetCover] because they touch shareable
 * state (sidecar or Room) owned by the navigation layer; saving a burst frame
 * and sharing stay local to the viewer.
 */
@Composable
fun ViewerScreen(
    items: List<GalleryItem>,
    startId: String,
    favorites: Set<String>,
    onBack: () -> Unit,
    onToggleFavorite: (String, Boolean) -> Unit,
    onInfo: (String) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String) -> Unit,
    onSetCover: (GalleryItem, Long) -> Unit,
    modifier: Modifier = Modifier,
    isReady: Boolean = true,
    painterOverride: Painter? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    // HorizontalPager lays page 0 at the left edge. Reversing the newest-first
    // input puts the newest media on the last (rightmost) page, so swiping
    // right from it walks through older items.
    val pages = remember(items) { items.asReversed() }
    val startIndex = remember(pages, startId) { pages.indexOfFirst { it.id == startId } }
    val pagerState =
        rememberPagerState(
            initialPage = startIndex.coerceAtLeast(0),
            pageCount = { pages.size },
        )
    var appliedStart by remember(startId) { mutableStateOf(false) }
    LaunchedEffect(pages, startIndex) {
        if (!appliedStart && startIndex >= 0 && pages.isNotEmpty()) {
            pagerState.scrollToPage(startIndex)
            appliedStart = true
        }
    }
    LaunchedEffect(isReady, pages.isEmpty()) {
        if (isReady && pages.isEmpty()) onBack()
    }
    if (pages.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }

    val current = pages.getOrNull(pagerState.currentPage)
    var clip by remember(current?.id) { mutableStateOf<MotionClip?>(null) }
    LaunchedEffect(current?.id, painterOverride) {
        clip = null
        val item = current ?: return@LaunchedEffect
        if (painterOverride != null || item.kind != Kind.STILL || item.id.toLongOrNull() == null) {
            return@LaunchedEffect
        }
        val uri = ItemUris.contentUri(item) ?: return@LaunchedEffect
        clip = MotionPhotoProbe.probe(context, uri, item.sizeBytes)
    }
    var burstFrames by remember(current?.id) { mutableStateOf(emptyList<Uri>()) }
    var burstCover by remember(current?.id) { mutableIntStateOf(0) }
    LaunchedEffect(current?.id, painterOverride) {
        burstFrames = emptyList()
        burstCover = 0
        val item = current ?: return@LaunchedEffect
        if (painterOverride != null || item.kind != Kind.BURST) return@LaunchedEffect
        burstFrames = BurstFrames.frames(context, item)
        burstCover = BurstFrames.coverIndex(item.coverMs?.toInt(), null, item.frameCount ?: 0)
    }
    var scrubberOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pagerState.settledPage) { scrubberOpen = false }

    val isMotion = current?.kind == Kind.MOTION || clip != null
    val videoUri =
        when {
            current == null || painterOverride != null -> null
            current.kind == Kind.VIDEO -> ItemUris.contentUri(current)
            else -> null
        }

    AppScaffold(topBar = {}, containerColor = Color.Black, modifier = modifier) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { page -> pages.getOrNull(page)?.id ?: page },
            ) { page ->
                val pageItem = pages.getOrNull(page) ?: return@HorizontalPager
                val onCurrentPage = pageItem.id == current?.id
                ViewerPage(
                    item = pageItem,
                    stillModel =
                        when {
                            onCurrentPage && pageItem.kind == Kind.BURST ->
                                burstFrames.getOrNull(burstCover)
                            // A motion clip has no still of its own: paint its
                            // key frame, never the video URI.
                            pageItem.kind == Kind.MOTION -> rememberStillFrameModel(pageItem)
                            else -> ItemUris.contentUri(pageItem)
                        },
                    isMotion = onCurrentPage && isMotion,
                    videoUri = if (onCurrentPage) videoUri else null,
                    isSettledPage = pagerState.settledPage == page,
                    painterOverride = painterOverride,
                )
            }
            if (current != null) {
                ViewerChrome(
                    item = current,
                    isFavorite = current.id in favorites,
                    canScrub = current.kind == Kind.BURST,
                    // The editor opens for stills; motion photos are stills.
                    // Video and bursts own no single editable still.
                    // A motion clip edits from its key frame, like any photo;
                    // a video opens the lossless rotate/trim editor.
                    onEdit = ({ onEdit(current.id) }),
                    onBack = onBack,
                    onShare = {
                        shareItem(context, messenger, current, burstFrames, burstCover)
                    },
                    onToggleFavorite = {
                        onToggleFavorite(current.id, current.id !in favorites)
                    },
                    onInfo = { onInfo(current.id) },
                    onDelete = { onDelete(current.id) },
                    onScrub = { scrubberOpen = true },
                )
            }
            if (scrubberOpen && current != null) {
                MotionScrubberSheet(
                    item = current,
                    clip = clip,
                    burstFrames = burstFrames,
                    currentCoverMs = current.coverMs,
                    onSetCover = { value -> onSetCover(current, value) },
                    onSaveFrame = { value ->
                        scope.launch {
                            val saved = saveFrame(context, current, value, burstFrames)
                            messenger.show(
                                context.getString(
                                    if (saved != null) R.string.frame_saved else R.string.frame_save_failed,
                                ),
                            )
                        }
                    },
                    onDismiss = { scrubberOpen = false },
                )
            }
        }
    }
}

private fun shareItem(
    context: android.content.Context,
    messenger: com.vayunmathur.library.ui.Messenger,
    item: GalleryItem,
    burstFrames: List<Uri>,
    burstCover: Int,
) {
    val uri =
        if (item.kind == Kind.BURST) burstFrames.getOrNull(burstCover) else ItemUris.contentUri(item)
    if (uri == null) {
        messenger.show(context.getString(R.string.share_failed))
        return
    }
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = ItemUris.mimeType(context, item)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(item.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    ExternalIntents.launch(context, Intent.createChooser(send, context.getString(R.string.action_share)))
}

private suspend fun saveFrame(
    context: android.content.Context,
    item: GalleryItem,
    selection: Long,
    burstFrames: List<Uri>,
): Uri? {
    if (burstFrames.isEmpty()) return null
    val base = item.name.substringBeforeLast('.', item.name).ifEmpty { "frame" }
    val index = selection.toInt().coerceIn(0, burstFrames.lastIndex)
    return FrameExporter.copyFrame(context, burstFrames[index], "${base}_$index")
}
