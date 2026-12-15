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

    /**
     * Full-screen pager over [scope], opening at [startId].
     *
     * [scope] is `"all"` for the library, `"folder:<path>"` for a discovered
     * folder, or `"user:<folderId>"` for a manual user folder — the listing the
     * pager walks.
     */
    @Serializable
    data class Viewer(
        val scope: String,
        val startId: String,
    ) : Route

    /**
     * Non-destructive photo editor for the still [itemId].
     *
     * Pushed from the viewer; the editor only reads the item, so the source
     * file stays untouched while edits are previewed.
     */
    @Serializable
    data class Editor(
        val itemId: String,
    ) : Route

    /**
     * Lossless video editor for the clip [itemId]: rotate and trim, saved as a
     * new MP4.
     *
     * Pushed from the viewer; the source file is only read, and the output is a
     * separate item under `DCIM/Gallery edits/`.
     */
    @Serializable
    data class VideoEditor(
        val itemId: String,
    ) : Route

    /** Metadata dialog for the item [id]. */
    @Serializable
    data class ItemInfo(
        val id: String,
    ) : Route

    /** Delete confirmation for the item [id]. */
    @Serializable
    data class DeleteItem(
        val id: String,
    ) : Route
}
