package dev.astatin3.ma.gallery.ui

import androidx.compose.ui.test.junit4.createComposeRule
import com.vayunmathur.library.ui.DynamicTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Regression coverage for the viewer's empty snapshot window.
 *
 * A `content://` `ACTION_VIEW` opens the viewer before the async MediaStore
 * snapshot lands, so `items` is empty for the first frames. The pager must not
 * compose against that list (its item key used to index into it), and the
 * ready-empty auto-back must still fire.
 */
@RunWith(RobolectricTestRunner::class)
class ViewerScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emptyItemsDoNotComposePagerAndCallBack() {
        var backed = false
        composeRule.setContent {
            DynamicTheme {
                ViewerScreen(
                    items = emptyList(),
                    startId = "42",
                    favorites = emptySet(),
                    onBack = { backed = true },
                    onToggleFavorite = { _, _ -> },
                    onInfo = {},
                    onDelete = {},
                    onEdit = {},
                    onSetCover = { _, _ -> },
                    isReady = true,
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(backed)
    }
}
