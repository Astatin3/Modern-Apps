package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFavoriteBorder
import com.vayunmathur.library.ui.IconInfo
import com.vayunmathur.library.ui.IconKeyboardArrowLeft
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import kotlin.time.Instant

/**
 * The iOS-style full-bleed chrome drawn over a viewer page: back, date/time and
 * an overflow menu on top; share, favorite, info and delete along the bottom.
 *
 * It is an overlay inside the scaffold's content on purpose — the viewer has no
 * app bar, so a top/bottom bar would shrink the image. Gradients keep the white
 * controls readable over both bright and dark photos.
 *
 * [canScrub] hides the frame-scrubber entry for items with no burst to scrub.
 * [onEdit] is null for kinds the editor cannot open; a non-null callback adds
 * the Edit entry to the overflow menu.
 */
@Composable
internal fun ViewerChrome(
    item: GalleryItem,
    isFavorite: Boolean,
    canScrub: Boolean,
    onEdit: (() -> Unit)?,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onToggleFavorite: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onScrub: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val is24Hour = rememberIs24Hour()
    Column(modifier.fillMaxSize()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent),
                        ),
                    ).padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                IconKeyboardArrowLeft(tint = Color.White)
            }
            Text(
                text =
                    DateString.dateTime(
                        Instant.fromEpochMilliseconds(item.dateTakenMs),
                        is24Hour,
                    ),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    IconMoreVert(tint = Color.White)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (onEdit != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_edit)) },
                            leadingIcon = { IconEdit() },
                            onClick = {
                                menuOpen = false
                                onEdit()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_info)) },
                        onClick = {
                            menuOpen = false
                            onInfo()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_share)) },
                        onClick = {
                            menuOpen = false
                            onShare()
                        },
                    )
                    if (canScrub) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_save_frame)) },
                            onClick = {
                                menuOpen = false
                                onScrub()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_delete)) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                        ),
                    ).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onShare) {
                IconShare(tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onToggleFavorite) {
                if (isFavorite) {
                    IconFavorite(tint = Color.White)
                } else {
                    IconFavoriteBorder(tint = Color.White)
                }
            }
            IconButton(onClick = onInfo) {
                IconInfo(tint = Color.White)
            }
            IconButton(onClick = onDelete) {
                IconDelete(tint = Color.White)
            }
        }
    }
}
