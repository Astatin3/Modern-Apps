package dev.astatin3.ma.gallery.data

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/** Room access for user folders, their entries, and per-item cover choices. */
@Dao
interface GalleryDao {
    @Query("SELECT * FROM UserFolderEntity ORDER BY createdAtMs, id")
    fun userFoldersFlow(): Flow<List<UserFolderEntity>>

    @Query("SELECT * FROM UserFolderEntity ORDER BY createdAtMs, id")
    suspend fun userFolders(): List<UserFolderEntity>

    @Query("SELECT * FROM UserFolderEntity WHERE id = :id")
    suspend fun userFolder(id: String): UserFolderEntity?

    @Upsert
    suspend fun upsertUserFolder(folder: UserFolderEntity)

    @Query("DELETE FROM UserFolderEntity WHERE id = :id")
    suspend fun deleteUserFolder(id: String)

    @Query("SELECT * FROM UserFolderEntryEntity ORDER BY addedAtMs, documentId")
    fun allEntriesFlow(): Flow<List<UserFolderEntryEntity>>

    @Query("SELECT * FROM UserFolderEntryEntity WHERE folderId = :folderId ORDER BY addedAtMs, documentId")
    fun entriesFlow(folderId: String): Flow<List<UserFolderEntryEntity>>

    @Query("DELETE FROM UserFolderEntryEntity WHERE folderId = :folderId")
    suspend fun deleteEntriesForFolder(folderId: String)

    @Query("SELECT * FROM UserFolderEntryEntity WHERE folderId = :folderId ORDER BY addedAtMs, documentId")
    suspend fun entries(folderId: String): List<UserFolderEntryEntity>

    @Upsert
    suspend fun upsertEntry(entry: UserFolderEntryEntity)

    /** One transaction for a whole selection, so it is one invalidation. */
    @Upsert
    suspend fun upsertEntries(entries: List<UserFolderEntryEntity>)

    @Query("DELETE FROM UserFolderEntryEntity WHERE folderId = :folderId AND documentId = :documentId")
    suspend fun deleteEntry(
        folderId: String,
        documentId: String,
    )

    @Query("SELECT * FROM ItemCoverEntity")
    fun coversFlow(): Flow<List<ItemCoverEntity>>

    @Query("SELECT * FROM ItemCoverEntity")
    suspend fun covers(): List<ItemCoverEntity>

    @Query("SELECT * FROM ItemCoverEntity WHERE documentId = :documentId")
    suspend fun cover(documentId: String): ItemCoverEntity?

    @Upsert
    suspend fun upsertCover(cover: ItemCoverEntity)

    @Query("DELETE FROM ItemCoverEntity WHERE documentId = :documentId")
    suspend fun deleteCover(documentId: String)
}
