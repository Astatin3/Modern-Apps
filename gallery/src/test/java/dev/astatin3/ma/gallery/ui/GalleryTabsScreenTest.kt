package dev.astatin3.ma.gallery.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Compose coverage for the gallery tab shell. */
@RunWith(RobolectricTestRunner::class)
class GalleryTabsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setShell() {
        composeRule.setContent {
            DynamicTheme { GalleryTabsScreen() }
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
