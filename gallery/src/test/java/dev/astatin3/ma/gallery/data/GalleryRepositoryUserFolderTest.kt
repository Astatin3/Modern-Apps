package dev.astatin3.ma.gallery.data

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The manual-folder operations against a real in-memory database: create,
 * rename, add, remove, and delete round-trip through the repository.
 *
 * The SQLCipher production database cannot open under Robolectric, so the
 * shared database cache is primed with an in-memory instance first.
 */
@RunWith(RobolectricTestRunner::class)
class GalleryRepositoryUserFolderTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    init {
        synchronized(com.vayunmathur.library.util.databases) {
            com.vayunmathur.library.util.databases[GalleryDatabase::class]
                ?: Room
                    .inMemoryDatabaseBuilder(ctx, GalleryDatabase::class.java)
                    .setDriver(BundledSQLiteDriver())
                    .allowMainThreadQueries()
                    .build()
                    .also { com.vayunmathur.library.util.databases[GalleryDatabase::class] = it }
        }
    }

    @Test
    fun `create rename add remove and delete round trip`() =
        runTest {
            val repository = GalleryRepository.get(ctx)
            var folderId: String? = null
            try {
                folderId = repository.createFolder("  Trip  ")
                val created = repository.userFolders.first().first { it.id == folderId }
                assertEquals("Trip", created.name)

                repository.addToFolder(folderId, listOf("doc-a", "doc-b", "doc-a"))
                assertEquals(
                    listOf("doc-a", "doc-b"),
                    repository
                        .entries(folderId)
                        .first()
                        .map { it.documentId }
                        .sorted(),
                )

                repository.removeFromFolder(folderId, "doc-a")
                assertEquals(
                    listOf("doc-b"),
                    repository.entries(folderId).first().map { it.documentId },
                )

                repository.renameFolder(folderId, "Holiday")
                assertEquals(
                    "Holiday",
                    repository.userFolders
                        .first()
                        .first { it.id == folderId }
                        .name,
                )

                repository.deleteFolder(folderId)
                assertTrue(repository.userFolders.first().none { it.id == folderId })
                assertTrue(repository.entries(folderId).first().isEmpty())
            } finally {
                folderId?.let { runCatching { repository.deleteFolder(it) } }
            }
        }
}
