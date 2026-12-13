package dev.astatin3.ma.gallery.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Store listing images for `:gallery`. See `common-conventions-preview-metadata`.
 *
 * Each preview needs @PreviewTest as well as @Preview and must be a class member, or
 * the screenshot engine does not collect it.
 */
class GalleryMetadataPreviews {

    @PreviewTest
    @Preview(name = "1-gallery", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Gallery() {
        DynamicTheme(darkTheme = true) {
            GalleryTabsScreen()
        }
    }
}
