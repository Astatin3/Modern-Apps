package dev.astatin3.ma.gallery.platform

import android.content.ContentUris
import android.provider.MediaStore
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * MediaStore item URIs must use the row's typed collection: the platform
 * delete prompt rejects `content://media/external/file/<id>` for images and
 * videos ("All requested items must be Media items").
 */
@RunWith(RobolectricTestRunner::class)
class ItemUrisTest {
    private fun item(id: String, kind: Kind) =
        GalleryItem(
            id = id,
            folderPath = "DCIM/Camera",
            name = "IMG_1.jpg",
            kind = kind,
            sizeBytes = 1_000,
            dateTakenMs = 0,
            durationMs = null,
            coverMs = null,
            frameCount = null,
        )

    @Test
    fun stillUsesImagesCollection() {
        assertEquals(
            "content://media/external/images/media/42",
            ItemUris.contentUri(item("42", Kind.STILL))?.toString(),
        )
    }

    @Test
    fun videoUsesVideoCollection() {
        assertEquals(
            "content://media/external/video/media/42",
            ItemUris.contentUri(item("42", Kind.VIDEO))?.toString(),
        )
    }

    @Test
    fun motionClipIsVideoRow() {
        assertEquals(
            "content://media/external/video/media/42",
            ItemUris.contentUri(item("42", Kind.MOTION))?.toString(),
        )
    }

    @Test
    fun safDocumentKeepsOwnUri() {
        val doc = "content://com.android.externalstorage.documents/tree/primary%3ADCIM/document/primary%3ADCIM%2Fa.jpg"
        assertEquals(doc, ItemUris.contentUri(item(doc, Kind.STILL))?.toString())
    }

    @Test
    fun burstIdHasNoSingleUri() {
        assertNull(ItemUris.contentUri(item("burst:DCIM/Camera/burst1", Kind.BURST)))
    }

    @Test
    fun burstFrameUsesTypedCollection() {
        val image = ItemUris.collectionForMediaType(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE)
        val video = ItemUris.collectionForMediaType(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
        assertEquals(
            "content://media/external/images/media/7",
            ContentUris.withAppendedId(image, 7L).toString(),
        )
        assertEquals(
            "content://media/external/video/media/7",
            ContentUris.withAppendedId(video, 7L).toString(),
        )
    }
}
