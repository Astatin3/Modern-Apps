package dev.astatin3.ma.gallery.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import dev.astatin3.ma.gallery.R
import com.vayunmathur.library.ui.R as UiR

/**
 * Destructive confirmation for deleting [name].
 *
 * [removeFromFolder] switches the wording when the item is only being dropped
 * from a manual folder; the file itself stays on disk in that case.
 */
@Composable
fun DeleteItemDialog(
    name: String,
    removeFromFolder: Boolean,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title =
            stringResource(
                if (removeFromFolder) R.string.dialog_remove_item else R.string.dialog_delete_item,
            ),
        message =
            stringResource(
                if (removeFromFolder) {
                    R.string.dialog_remove_item_message
                } else {
                    R.string.dialog_delete_item_message
                },
                name,
            ),
        confirmLabel =
            stringResource(
                if (removeFromFolder) UiR.string.remove else UiR.string.delete,
            ),
        dismissLabel = stringResource(UiR.string.cancel),
        onConfirm = onDelete,
        onDismiss = onDismiss,
        destructive = true,
    )
}
