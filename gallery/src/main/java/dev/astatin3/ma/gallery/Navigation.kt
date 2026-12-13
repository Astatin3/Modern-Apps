package dev.astatin3.ma.gallery

import androidx.compose.runtime.Composable
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import dev.astatin3.ma.gallery.ui.GalleryTabsScreen

@Composable
fun Navigation() {
    val backStack = rememberNavBackStack<Route>(Route.Gallery)
    MainNavigation(backStack) {
        entry<Route.Gallery>(metadata = ListPage()) {
            GalleryTabsScreen()
        }
    }
}
