package dev.astatin3.ma.gallery

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** The gallery shell. Tabs are internal state, not separate routes. */
    @Serializable
    data object Gallery : Route

    /** Filesystem folder detail; carries the folder path. */
    @Serializable
    data class FolderDetail(
        val path: String,
    ) : Route

    /** Manual user folder detail; carries the folder id. */
    @Serializable
    data class UserFolderDetail(
        val id: String,
    ) : Route

    /** Item picker that adds photos to a manual user folder. */
    @Serializable
    data class PickItems(
        val folderId: String,
    ) : Route

    /** New-folder dialog. */
    @Serializable
    data object CreateFolder : Route

    /** Rename editor for the user folder [id]. */
    @Serializable
    data class RenameFolder(
        val id: String,
    ) : Route

    /** Delete confirmation for the user folder [id]. */
    @Serializable
    data class DeleteFolder(
        val id: String,
    ) : Route

    /** Remove-item confirmation for [itemId] in the user folder [folderId]. */
    @Serializable
    data class RemoveItem(
        val folderId: String,
        val itemId: String,
    ) : Route
}
