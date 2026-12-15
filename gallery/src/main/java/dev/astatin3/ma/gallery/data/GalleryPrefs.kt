package dev.astatin3.ma.gallery.data

import android.content.Context
import com.vayunmathur.library.util.DataStoreUtils
import dev.astatin3.ma.gallery.domain.Grouping
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * The app's single preferences owner.
 *
 * Stores the persisted SAF tree grants, the grid density, the timeline
 * grouping, favorites and the auto sharpest key-frame switch. Corrupt
 * preference storage reads as the documented defaults: no granted trees, a
 * four-column grid, [Grouping.ALL] and auto key-frame picking off.
 */
class GalleryPrefs private constructor(
    private val prefs: DataStoreUtils,
) {
    /** SAF tree URIs the user has granted, as persisted strings. */
    val treeUris: Flow<Set<String>> =
        prefs.stringSetFlow(KEY_TREE_URIS).catch { emit(emptySet()) }

    /** Columns in the library grid; defaults to [DEFAULT_GRID_DENSITY]. */
    val gridDensity: Flow<Int> =
        prefs
            .longFlow(KEY_GRID_DENSITY, DEFAULT_GRID_DENSITY.toLong())
            .map { it.toInt().coerceIn(MIN_GRID_DENSITY, MAX_GRID_DENSITY) }
            .catch { emit(DEFAULT_GRID_DENSITY) }

    /** Timeline grouping; defaults to [Grouping.ALL] (day sections). */
    val grouping: Flow<Grouping> =
        prefs
            .stringFlow(KEY_GROUPING)
            .map { groupingOf(it) }
            .catch { emit(Grouping.ALL) }

    /**
     * Whether opening the editor on a motion clip preselects its sharpest
     * frame; defaults to false, the manual key-frame picker is always there.
     */
    val autoSharpestKeyFrame: Flow<Boolean> =
        prefs
            .longFlow(KEY_AUTO_SHARPEST, if (DEFAULT_AUTO_SHARPEST) 1L else 0L)
            .map { it != 0L }
            .catch { emit(DEFAULT_AUTO_SHARPEST) }

    /** Document ids the user marked as favorites. */
    val favorites: Flow<Set<String>> =
        prefs.stringSetFlow(KEY_FAVORITES).catch { emit(emptySet()) }

    /** Current SAF tree grant set, awaiting DataStore hydration. */
    suspend fun treeUris(): Set<String> =
        runCatching { prefs.getStringSetAwait(KEY_TREE_URIS) }.getOrDefault(emptySet())

    /** Records [uri] as a granted tree; the caller has already persisted the permission. */
    suspend fun addTreeUri(uri: String) {
        prefs.addStringToSetIfAbsent(KEY_TREE_URIS, uri)
    }

    /** Drops [uri] from the granted set. */
    suspend fun removeTreeUri(uri: String) {
        prefs.removeStringFromSetAwait(KEY_TREE_URIS, uri)
    }

    /** Persists the library grid density, clamped to a usable range. */
    suspend fun setGridDensity(columns: Int) {
        prefs.setLong(KEY_GRID_DENSITY, columns.coerceIn(MIN_GRID_DENSITY, MAX_GRID_DENSITY).toLong())
    }

    /** Persists the timeline grouping. */
    suspend fun setGrouping(grouping: Grouping) {
        prefs.setString(KEY_GROUPING, grouping.name)
    }

    /** Persists the auto sharpest key-frame preference. */
    suspend fun setAutoSharpestKeyFrame(enabled: Boolean) {
        prefs.setLong(KEY_AUTO_SHARPEST, if (enabled) 1L else 0L)
    }

    /** Adds or removes [id] from the favorite set. */
    suspend fun setFavorite(
        id: String,
        favorite: Boolean,
    ) {
        if (favorite) {
            prefs.addStringToSetIfAbsent(KEY_FAVORITES, id)
        } else {
            prefs.removeStringFromSetAwait(KEY_FAVORITES, id)
        }
    }

    /** Singleton access and the storage keys behind the typed properties. */
    companion object {
        private const val KEY_TREE_URIS = "gallery_tree_uris"
        private const val KEY_GRID_DENSITY = "gallery_grid_density"
        private const val KEY_GROUPING = "gallery_grouping"
        private const val KEY_FAVORITES = "gallery_favorites"
        private const val KEY_AUTO_SHARPEST = "gallery_auto_sharpest_key_frame"
        private const val DEFAULT_AUTO_SHARPEST = false

        private const val DEFAULT_GRID_DENSITY = 4
        private const val MIN_GRID_DENSITY = 1
        private const val MAX_GRID_DENSITY = 8

        @Volatile
        private var instance: GalleryPrefs? = null

        /** Process-wide preferences owner. */
        fun get(context: Context): GalleryPrefs =
            instance ?: synchronized(this) {
                instance ?: GalleryPrefs(DataStoreUtils.getInstance(context.applicationContext)).also {
                    instance = it
                }
            }

        private fun groupingOf(value: String): Grouping =
            Grouping.entries.firstOrNull { it.name == value } ?: Grouping.ALL
    }
}
