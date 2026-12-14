package dev.astatin3.ma.gallery.ui.dialogs

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.rememberIs24Hour
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import kotlin.time.Instant
import com.vayunmathur.library.ui.R as UiR

/**
 * Read-only metadata for one item: name, folder, kind, capture time, size and
 * the duration/frame count when the kind has one.
 */
@Composable
fun ItemInfoDialog(
    item: GalleryItem,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val is24Hour = rememberIs24Hour()
    val kindLabel =
        when (item.kind) {
            Kind.STILL -> stringResource(R.string.kind_still)
            Kind.VIDEO -> stringResource(R.string.kind_video)
            Kind.MOTION -> stringResource(R.string.kind_motion)
            Kind.BURST -> stringResource(R.string.kind_burst)
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.info_title)) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.ok)) }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoRow(stringResource(R.string.info_name), item.name)
                InfoRow(stringResource(R.string.info_folder), item.folderPath)
                InfoRow(stringResource(R.string.info_kind), kindLabel)
                InfoRow(
                    stringResource(R.string.info_date),
                    DateString.dateTime(
                        Instant.fromEpochMilliseconds(item.dateTakenMs),
                        is24Hour,
                    ),
                )
                InfoRow(
                    stringResource(R.string.info_size),
                    Formatter.formatShortFileSize(context, item.sizeBytes),
                )
                if (item.kind == Kind.VIDEO || item.kind == Kind.MOTION) {
                    item.durationMs?.let { duration ->
                        InfoRow(stringResource(R.string.info_duration), formatDuration(duration))
                    }
                }
                if (item.kind == Kind.BURST) {
                    item.frameCount?.let { frames ->
                        InfoRow(stringResource(R.string.info_frames), frames.toString())
                    }
                }
            }
        },
    )
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
) {
    Row {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.4f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.6f),
        )
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}
