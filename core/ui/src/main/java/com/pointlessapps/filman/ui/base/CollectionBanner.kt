package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** A movie collection ("franchise") the user has a link to, for the collection banner. */
data class CollectionPick(
    /** The movie the banner is about; its details page shows the whole collection. */
    val movie: MovieItem,
    val posterUrls: List<String>,
    val backdropUrl: String?,
    /** Number of titles in the collection. */
    val count: Int,
)

/**
 * Finds one collection for the banner: the first favorite or finished movie whose TMDB collection
 * has at least [MIN_PARTS] titles. Looks only once per app session; the lookup (one details request
 * per candidate, at most [MAX_LOOKUPS]) runs when the library first has something to look at.
 */
class CollectionBannerController(
    coroutineScope: CoroutineScope,
    private val repository: TiwiRepository,
    private val favoritesManager: FavoritesManager?,
    private val progressManager: ProgressManager?,
) {
    /** The same pick for every screen of the session. */
    val pick: StateFlow<CollectionPick?> = shared.asStateFlow()

    init {
        if (!searched.get()) {
            coroutineScope.launch {
                val candidates = combine(
                    favoritesManager?.favoritesFlow ?: flowOf(emptyList()),
                    progressManager?.progressItemsFlow ?: flowOf(emptyList()),
                ) { favorites, progress -> candidatesOf(favorites, progress) }
                    .first { it.isNotEmpty() }
                if (!searched.compareAndSet(false, true)) return@launch
                shared.value = find(candidates)
            }
        }
    }

    private suspend fun find(candidates: List<MovieItem>): CollectionPick? {
        for (movie in candidates.take(MAX_LOOKUPS)) {
            val details = try {
                repository.getMediaDetails(movie.url, isTvShow = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: continue
            val parts = details.collectionMovies.filter { it.posterUrl.isNotBlank() }
            if (parts.size < MIN_PARTS) continue
            return CollectionPick(
                movie = details.baseItem.takeIf { it.url.isNotBlank() } ?: movie,
                posterUrls = parts.take(MIN_PARTS).map { it.posterUrl },
                backdropUrl = details.baseItem.backgroundUrl ?: parts.firstNotNullOfOrNull { it.backgroundUrl },
                count = parts.size,
            )
        }
        return null
    }

    private fun candidatesOf(favorites: List<MovieItem>, progress: List<ProgressItem>): List<MovieItem> {
        val finished = progress
            .filter { it is ProgressItem.Watched && (it.parentUrl == null || it.parentUrl == it.url) }
            .map { MovieItem(url = it.url, titlePl = it.titlePl, posterUrl = it.posterUrl) }
        return (favorites.filter { !it.isTvShow } + finished).distinctBy { it.url.canonicalUrl() }
    }

    private companion object {
        const val MIN_PARTS = 3
        const val MAX_LOOKUPS = 6

        val shared = MutableStateFlow<CollectionPick?>(null)
        val searched = AtomicBoolean(false)
    }
}
