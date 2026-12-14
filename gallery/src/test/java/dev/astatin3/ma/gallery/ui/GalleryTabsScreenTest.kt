package dev.astatin3.ma.gallery.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.library.ui.DynamicTheme
import dev.astatin3.ma.gallery.data.GallerySnapshot
import dev.astatin3.ma.gallery.domain.Grouping
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test

/** Compose coverage for the gallery tab shell. */
@RunWith(RobolectricTestRunner::class)
class GalleryTabsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun setShell() {
        composeRule.setContent {
            DynamicTheme {
                GalleryTabsScreen(
                    snapshot = GallerySnapshot(folders = emptyList(), items = emptyList()),
                    grouping = Grouping.ALL,
                    todayMs = 0L,
                    zoneOffsetSeconds = 0,
                    onGroupingChange = {},
                    onOpenItem = {},
                    onOpenFolder = {},
                    onOpenUserFolder = {},
                    onCreateFolder = {},
                    onRenameUserFolder = {},
                    onDeleteUserFolder = {},
                    sourceFolders = emptyList(),
                    onAddSourceFolder = {},
                    onRemoveSourceFolder = {},
                )
            }
        }
    }

    @Test
    fun libraryIsTheDefaultTab() {
        setShell()

        composeRule.onNodeWithText("No photos yet").assertIsDisplayed()
    }

    @Test
    fun foldersTabShowsItsEmptyState() {
        setShell()

        composeRule.onNodeWithText("Folders").performClick()

        composeRule.onNodeWithText("No folders").assertIsDisplayed()
    }
}
