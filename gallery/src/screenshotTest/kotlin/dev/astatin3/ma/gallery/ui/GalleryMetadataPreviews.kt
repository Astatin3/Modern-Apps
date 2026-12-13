package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import dev.astatin3.ma.gallery.data.Folder
import dev.astatin3.ma.gallery.data.GallerySnapshot
import dev.astatin3.ma.gallery.data.UserFolder
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Grouping
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.ui.dialogs.CreateFolderDialog
import dev.astatin3.ma.gallery.ui.dialogs.DeleteFolderDialog
import dev.astatin3.ma.gallery.ui.dialogs.RemoveItemDialog
import dev.astatin3.ma.gallery.ui.dialogs.RenameFolderDialog
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private fun at(
    day: Int,
    hour: Int,
): Long = OffsetDateTime.of(2026, 12, day, hour, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

private val FIXTURE_TODAY = at(14, 0)

private fun fixtureItem(
    id: String,
    folderPath: String,
    name: String,
    kind: Kind,
    at: Long,
    durationMs: Long? = null,
    coverMs: Long? = null,
    frameCount: Int? = null,
) = GalleryItem(
    id = id,
    folderPath = folderPath,
    name = name,
    kind = kind,
    sizeBytes = 1_048_576,
    dateTakenMs = at,
    durationMs = durationMs,
    coverMs = coverMs,
    frameCount = frameCount,
)

private const val CAMERA = "DCIM/Camera"
private const val SCREENSHOTS = "DCIM/Screenshots"

private val fixtureItems =
    listOf(
        fixtureItem("fixture-1", CAMERA, "Beach sunset.jpg", Kind.STILL, at(13, 18)),
        fixtureItem("fixture-2", CAMERA, "Harbour lights.mp4", Kind.VIDEO, at(13, 17), durationMs = 125_000),
        fixtureItem("fixture-3", CAMERA, "City walk.jpg", Kind.STILL, at(13, 16)),
        fixtureItem("fixture-4", CAMERA, "Family lunch.jpg", Kind.STILL, at(13, 13)),
        fixtureItem("fixture-5", CAMERA, "Pier at dusk.jpg", Kind.MOTION, at(13, 12), coverMs = 300),
        fixtureItem("fixture-6", CAMERA, "Market stall.jpg", Kind.STILL, at(13, 11)),
        fixtureItem("fixture-7", CAMERA, "Mountain trail.jpg", Kind.STILL, at(12, 9)),
        fixtureItem("fixture-8", CAMERA, "Lake reflection.jpg", Kind.STILL, at(12, 10)),
        fixtureItem("fixture-9", CAMERA, "Night sky.jpg", Kind.STILL, at(12, 22)),
        fixtureItem("fixture-10", CAMERA, "Concert clip.mp4", Kind.VIDEO, at(12, 21), durationMs = 45_000),
        fixtureItem("fixture-11", CAMERA, "Old town.jpg", Kind.STILL, at(12, 15)),
        fixtureItem("fixture-12", CAMERA, "Garden burst.jpg", Kind.BURST, at(12, 8), coverMs = 0, frameCount = 8),
        fixtureItem("fixture-13", SCREENSHOTS, "Settings screen.png", Kind.STILL, at(10, 14)),
        fixtureItem("fixture-14", SCREENSHOTS, "Receipt.png", Kind.STILL, at(10, 11)),
        fixtureItem("fixture-15", CAMERA, "Birthday.jpg", Kind.STILL, at(9, 19)),
        fixtureItem("fixture-16", CAMERA, "Park bench.jpg", Kind.STILL, at(9, 16)),
    )

private fun inFolder(path: String) = fixtureItems.filter { it.folderPath == path }

private val fixtureSnapshot =
    GallerySnapshot(
        folders =
            listOf(
                Folder(
                    path = CAMERA,
                    name = "Camera",
                    count = inFolder(CAMERA).size,
                    coverIds = inFolder(CAMERA).take(4).map { it.id },
                ),
                Folder(
                    path = SCREENSHOTS,
                    name = "Screenshots",
                    count = inFolder(SCREENSHOTS).size,
                    coverIds = inFolder(SCREENSHOTS).take(4).map { it.id },
                ),
            ),
        items = fixtureItems,
        userFolders =
            listOf(
                UserFolder(
                    id = "user-trip",
                    name = "Trip",
                    count = 4,
                    coverIds = listOf("fixture-1", "fixture-5", "fixture-7", "fixture-8"),
                ),
                UserFolder(
                    id = "user-family",
                    name = "Family",
                    count = 3,
                    coverIds = listOf("fixture-4", "fixture-15", "fixture-16"),
                ),
            ),
    )

private val groupedPalette =
    listOf(
        Color(0xFF1F3A5F) to Color(0xFF5DADE2),
        Color(0xFF4A235A) to Color(0xFFAF7AC5),
        Color(0xFF1D4E3A) to Color(0xFF7DCEA0),
        Color(0xFF5B2C1B) to Color(0xFFE59866),
        Color(0xFF3E2723) to Color(0xFFBCAAA4),
        Color(0xFF263238) to Color(0xFF90A4AE),
    )

/**
 * A deterministic stand-in for a real cover.
 *
 * Layoutlib cannot decode a MediaStore id, so every preview paints a stable
 * gradient instead of leaving the grid blank.
 */
@Composable
private fun FixtureThumbnail(
    item: GalleryItem,
    modifier: Modifier,
) {
    val pair = groupedPalette[(item.id.hashCode() and Int.MAX_VALUE) % groupedPalette.size]
    Box(modifier.background(Brush.linearGradient(listOf(pair.first, pair.second))))
}

/**
 * Store listing images for `:gallery`. See `common-conventions-preview-metadata`.
 *
 * Each preview needs @PreviewTest as well as @Preview and must be a class member, or
 * the screenshot engine does not collect it. Fixtures are literal and clock-free.
 */
class GalleryMetadataPreviews {
    @PreviewTest
    @Preview(name = "1-gallery", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Gallery() {
        DynamicTheme(darkTheme = true) {
            GalleryTabsScreen(
                snapshot = fixtureSnapshot,
                grouping = Grouping.ALL,
                todayMs = FIXTURE_TODAY,
                zoneOffsetSeconds = 0,
                onGroupingChange = {},
                onOpenItem = {},
                onOpenFolder = {},
                onOpenUserFolder = {},
                onCreateFolder = {},
                onRenameUserFolder = {},
                onDeleteUserFolder = {},
                thumbnail = { item, tile -> FixtureThumbnail(item, tile) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-folder-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2FolderDetail() {
        DynamicTheme(darkTheme = true) {
            FolderDetailScreen(
                title = "Camera",
                folderItems = inFolder(CAMERA),
                onBack = {},
                onOpenItem = {},
                todayMs = FIXTURE_TODAY,
                zoneOffsetSeconds = 0,
                thumbnail = { item, tile -> FixtureThumbnail(item, tile) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-user-folder-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3UserFolderDetail() {
        DynamicTheme(darkTheme = true) {
            FolderDetailScreen(
                title = "Trip",
                folderItems = fixtureItems.filter { it.id in fixtureSnapshot.userFolders.first().coverIds },
                onBack = {},
                onOpenItem = {},
                todayMs = FIXTURE_TODAY,
                zoneOffsetSeconds = 0,
                onAddPhotos = {},
                onRemoveItem = {},
                thumbnail = { item, tile -> FixtureThumbnail(item, tile) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-pick-items", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4PickItems() {
        DynamicTheme(darkTheme = true) {
            PickItemsScreen(
                pickerItems = fixtureItems,
                onAdd = {},
                onBack = {},
                initialSelected = setOf("fixture-1", "fixture-5", "fixture-8"),
                thumbnail = { item, tile -> FixtureThumbnail(item, tile) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-create-folder", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5CreateFolder() {
        DynamicTheme(darkTheme = true) {
            CreateFolderDialog(onCreate = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "6-rename-folder", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6RenameFolder() {
        DynamicTheme(darkTheme = true) {
            RenameFolderDialog(initialName = "Trip", onRename = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "7-delete-folder", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7DeleteFolder() {
        DynamicTheme(darkTheme = true) {
            DeleteFolderDialog(name = "Trip", onDelete = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "8-remove-item", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8RemoveItem() {
        DynamicTheme(darkTheme = true) {
            RemoveItemDialog(name = "Beach sunset.jpg", onRemove = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "9-folders", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9Folders() {
        DynamicTheme(darkTheme = true) {
            GalleryTabsScreen(
                snapshot = fixtureSnapshot,
                grouping = Grouping.ALL,
                todayMs = FIXTURE_TODAY,
                zoneOffsetSeconds = 0,
                onGroupingChange = {},
                onOpenItem = {},
                onOpenFolder = {},
                onOpenUserFolder = {},
                onCreateFolder = {},
                onRenameUserFolder = {},
                onDeleteUserFolder = {},
                initialTab = GalleryTab.FOLDERS,
                thumbnail = { item, tile -> FixtureThumbnail(item, tile) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-search", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Search() {
        DynamicTheme(darkTheme = true) {
            GalleryTabsScreen(
                snapshot = fixtureSnapshot,
                grouping = Grouping.ALL,
                todayMs = FIXTURE_TODAY,
                zoneOffsetSeconds = 0,
                onGroupingChange = {},
                onOpenItem = {},
                onOpenFolder = {},
                onOpenUserFolder = {},
                onCreateFolder = {},
                onRenameUserFolder = {},
                onDeleteUserFolder = {},
                initialTab = GalleryTab.SEARCH,
                initialQuery = "2026-12-13",
                thumbnail = { item, tile -> FixtureThumbnail(item, tile) },
            )
        }
    }
}
