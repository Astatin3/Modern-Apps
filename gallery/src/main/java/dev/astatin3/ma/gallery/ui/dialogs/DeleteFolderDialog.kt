package dev.astatin3.ma.gallery.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import dev.astatin3.ma.gallery.R
import com.vayunmathur.library.ui.R as UiR

/** Delete confirmation for the user folder named [name]. */
@Composable
fun DeleteFolderDialog(
    name: String,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.dialog_delete_folder),
        message = stringResource(R.string.dialog_delete_folder_message, name),
        confirmLabel = stringResource(UiR.string.delete),
        dismissLabel = stringResource(UiR.string.cancel),
        onConfirm = onDelete,
        onDismiss = onDismiss,
        destructive = true,
    )
}
