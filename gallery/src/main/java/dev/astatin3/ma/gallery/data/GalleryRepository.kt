package dev.astatin3.ma.gallery.data

import android.content.Context
import com.vayunmathur.library.room.RoomRepository
import kotlinx.coroutines.flow.Flow

/**
 * The single owner of [GalleryDatabase].
 *
 * Consumers read the persisted index through these Flow/suspend methods only;
 * the database itself is built once behind [RoomRepository] and never opened
 * elsewhere.
 */
class GalleryRepository private constructor(
    context: Context,
) : RoomRepository<GalleryDatabase>(context, GalleryDatabase::class, DB_NAME) {
    /** User-added library folders, oldest first. */
    val userFolders: Flow<List<UserFolderEntity>> get() = db.galleryDao().userFoldersFlow()

    /** Persisted cover choices keyed by document id. */
    val itemCovers: Flow<List<ItemCoverEntity>> get() = db.galleryDao().coversFlow()

    /** All cover choices, for one-shot snapshot enrichment. */
    suspend fun covers(): List<ItemCoverEntity> = db.galleryDao().covers()

    /** Adds or replaces a user folder. */
    suspend fun addUserFolder(folder: UserFolderEntity) = db.galleryDao().upsertUserFolder(folder)

    /** Removes a user folder and its entries. */
    suspend fun removeUserFolder(id: String) {
        db.galleryDao().deleteUserFolder(id)
    }

    /** Entries belonging to [folderId]. */
    fun entries(folderId: String): Flow<List<UserFolderEntryEntity>> = db.galleryDao().entriesFlow(folderId)

    /** Adds or replaces a document membership. */
    suspend fun addEntry(entry: UserFolderEntryEntity) = db.galleryDao().upsertEntry(entry)

    /** Removes a document membership. */
    suspend fun removeEntry(
        folderId: String,
        documentId: String,
    ) = db.galleryDao().deleteEntry(folderId, documentId)

    /** The persisted cover choice for [documentId], if any. */
    suspend fun cover(documentId: String): ItemCoverEntity? = db.galleryDao().cover(documentId)

    /** Stores or replaces a cover choice. */
    suspend fun setCover(cover: ItemCoverEntity) = db.galleryDao().upsertCover(cover)

    /** Clears the cover choice for [documentId]. */
    suspend fun clearCover(documentId: String) = db.galleryDao().deleteCover(documentId)

    /** Process-wide accessor for the single repository. */
    companion object {
        @Volatile
        private var instance: GalleryRepository? = null

        /** Process-wide repository. */
        fun get(context: Context): GalleryRepository =
            instance ?: synchronized(this) {
                instance ?: GalleryRepository(context.applicationContext).also { instance = it }
            }
    }
}
