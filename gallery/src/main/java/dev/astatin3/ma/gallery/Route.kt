package dev.astatin3.ma.gallery

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** The gallery shell. Tabs are internal state, not separate routes. */
    @Serializable
    data object Gallery : Route
}
