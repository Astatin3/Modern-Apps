package dev.astatin3.ma.gallery.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.TextInputDialog
import dev.astatin3.ma.gallery.R
import com.vayunmathur.library.ui.R as UiR

/** New-folder name prompt. [onCreate] receives the trimmed, non-blank name. */
@Composable
fun CreateFolderDialog(
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(R.string.dialog_new_folder),
        confirmLabel = stringResource(UiR.string.create),
        dismissLabel = stringResource(UiR.string.cancel),
        label = stringResource(R.string.folder_name),
        confirmEnabled = { it.isNotBlank() },
        onConfirm = { onCreate(it.trim()) },
        onDismiss = onDismiss,
    )
}
