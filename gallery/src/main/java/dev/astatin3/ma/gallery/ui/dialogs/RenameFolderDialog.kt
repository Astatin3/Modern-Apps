package dev.astatin3.ma.gallery.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.TextInputDialog
import dev.astatin3.ma.gallery.R
import com.vayunmathur.library.ui.R as UiR

/** Rename editor for a user folder, starting from [initialName]. */
@Composable
fun RenameFolderDialog(
    initialName: String,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.dialog_rename_folder),
        confirmLabel = stringResource(UiR.string.rename),
        dismissLabel = stringResource(UiR.string.cancel),
        label = stringResource(R.string.folder_name),
        initialValue = initialName,
        confirmEnabled = { it.isNotBlank() },
        onConfirm = { onRename(it.trim()) },
        onDismiss = onDismiss,
    )
}
