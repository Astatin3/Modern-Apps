package dev.astatin3.ma.gallery.data

import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import com.vayunmathur.library.util.DatabaseMigrations

/** Room database file name for the gallery index. */
const val DB_NAME = "gallery-db"

/** A user-added library folder (a SAF tree). */
@Entity
data class UserFolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAtMs: Long,
)

/** Membership of a document in a user folder. */
@Entity(primaryKeys = ["folderId", "documentId"])
data class UserFolderEntryEntity(
    val folderId: String,
    val documentId: String,
    val addedAtMs: Long,
)

/** The user's chosen cover for one item, when the folder is not writable. */
@Entity
data class ItemCoverEntity(
    @PrimaryKey val documentId: String,
    val coverMs: Long?,
    val coverIndex: Int?,
)

/** Room database holding the gallery index tables. */
@Database(
    entities = [UserFolderEntity::class, UserFolderEntryEntity::class, ItemCoverEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class GalleryDatabase : RoomDatabase() {
    abstract fun galleryDao(): GalleryDao

    /** Supplies the migrations for [GalleryDatabase]. */
    companion object : DatabaseMigrations {
        override val migrations: List<Migration> = emptyList()
    }
}
