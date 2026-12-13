package dev.astatin3.ma.gallery

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity

/** Sole launcher entry: hosts the gallery's tab shell. */
class MainActivity : MaActivity() {
    @Composable
    override fun Content() {
        Navigation()
    }
}
