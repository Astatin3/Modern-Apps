package dev.astatin3.ma.gallery

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import com.vayunmathur.library.ui.MaActivity
import dev.astatin3.ma.gallery.intents.ViewMediaIntent
import dev.astatin3.ma.gallery.intents.ViewMediaRequest

/** Sole launcher entry: hosts the gallery's tab shell and incoming VIEW requests. */
class MainActivity : MaActivity() {
    private val viewRequest = mutableStateOf<ViewMediaRequest?>(null)

    override fun onCreateBeforeContent() {
        viewRequest.value = ViewMediaIntent.from(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewRequest.value = ViewMediaIntent.from(intent)
    }

    @Composable
    override fun Content() {
        Navigation(viewRequest.value)
    }
}
