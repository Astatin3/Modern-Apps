package dev.astatin3.ma.gallery.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ConfirmDialog
import dev.astatin3.ma.gallery.R
import com.vayunmathur.library.ui.R as UiR

/** Remove-from-folder confirmation for the item named [name]. */
@Composable
fun RemoveItemDialog(
    name: String,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.dialog_remove_item),
        message = stringResource(R.string.dialog_remove_item_message, name),
        confirmLabel = stringResource(UiR.string.remove),
        dismissLabel = stringResource(UiR.string.cancel),
        onConfirm = onRemove,
        onDismiss = onDismiss,
        destructive = true,
    )
}
