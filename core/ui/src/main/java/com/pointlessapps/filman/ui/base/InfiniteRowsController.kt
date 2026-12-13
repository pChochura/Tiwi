package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.rows.GeneratedRow
import com.pointlessapps.filman.data.rows.RowContext
import com.pointlessapps.filman.data.rows.RowGenerator
import com.pointlessapps.filman.data.rows.RowScope
import com.pointlessapps.filman.data.rows.SessionSeed
import com.pointlessapps.filman.data.rows.TasteProfile
import com.pointlessapps.filman.data.rows.TasteProfileBuilder
import com.pointlessapps.filman.data.rows.buildSeenSet
import com.pointlessapps.filman.data.rows.excludeSeen
import com.pointlessapps.filman.data.telemetry.Diag
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Appends generated discovery rows while the user scrolls. The screen asks for the next row when
 * its last row comes into view ([requestNext]); rows come from a [RowGenerator] seeded per app launch.
 */
class InfiniteRowsController(
    private val coroutineScope: CoroutineScope,
    private val repository: TiwiRepository,
    private val rowScope: RowScope,
    private val sharedState: () -> SharedState,
    private val updateShared: ((SharedState) -> SharedState) -> Unit,
    private val favorites: () -> List<MovieItem>,
    private val watchlist: () -> List<MovieItem>,
    private val progress: () -> List<ProgressItem>,
) {
    private var generator: RowGenerator? = null
    private var startJob: Job? = null
    private var generation = 0
    private val mutex = Mutex()

    private val mixedMedia get() = rowScope == RowScope.HOME || rowScope == RowScope.KIDS

    /** (Re)starts the generator. [alreadyShown] are the titles on screen, so rows do not repeat them. */
    fun start(alreadyShown: List<MovieItem>) {
        startJob?.cancel()
        val token = ++generation
        generator = null
        updateShared { it.copy(generatedRows = emptyList(), generatorDone = false, isGeneratingRow = false) }

        startJob = coroutineScope.launch {
            val ctx = try {
                buildContext()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e(TAG, "Building the row context failed", e)
                updateShared { it.copy(generatorDone = true) }
                return@launch
            }
            if (token != generation) return@launch
            val newGenerator = RowGenerator(
                scope = rowScope,
                seed = SessionSeed.value,
                context = ctx,
                fetchPage = { feed, page -> repository.getFeedPage(feed, page) },
                filterItems = { items ->
                    items.excludeSeen(buildSeenSet(favorites(), watchlist(), progress()))
                },
            )
            newGenerator.markShown(alreadyShown)
            generator = newGenerator
            try {
                repeat(INITIAL_ROWS) { loadNext(token) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e(TAG, "Loading the initial rows failed", e)
                updateShared { it.copy(generatorDone = true) }
            }
        }
    }

    fun requestNext() {
        val token = generation
        if (generator == null || mutex.isLocked) return
        val state = sharedState()
        if (state.generatorDone || state.generatedRows.size >= MAX_GENERATED_ROWS) return
        coroutineScope.launch {
            try {
                loadNext(token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e(TAG, "Loading the next row failed", e)
                updateShared { it.copy(generatorDone = true) }
            }
        }
    }

    fun loadMoreInRow(rowId: String) {
        val row = sharedState().generatedRows.firstOrNull { it.rowId == rowId } ?: return
        val feed = row.feed ?: return
        if (!row.hasMore) return
        coroutineScope.launch {
            val next = try {
                repository.getFeedPage(feed, row.page + 1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e(TAG, "Loading more movies in a row failed", e)
                return@launch
            }
            updateShared { shared ->
                shared.copy(
                    generatedRows = shared.generatedRows.map { r ->
                        if (r.rowId != rowId) {
                            r
                        } else {
                            r.copy(
                                movies = (r.movies + next.movies.map(MoviesGridItem::Single))
                                    .distinctBy { it.movieItem.url },
                                page = row.page + 1,
                                hasMore = next.hasMore,
                            )
                        }
                    },
                )
            }
        }
    }

    private suspend fun loadNext(token: Int) {
        val gen = generator ?: return
        mutex.withLock {
            if (token != generation) return
            if (sharedState().generatedRows.size >= MAX_GENERATED_ROWS) {
                updateShared { it.copy(generatorDone = true) }
                return
            }
            updateShared { it.copy(isGeneratingRow = true) }
            val row = try {
                gen.next()
            } finally {
                if (token == generation) updateShared { it.copy(isGeneratingRow = false) }
            }
            if (token != generation) return
            if (row == null) {
                updateShared { it.copy(generatorDone = true) }
            } else {
                updateShared { it.copy(generatedRows = it.generatedRows + row.toSection()) }
            }
        }
    }

    private suspend fun buildContext(): RowContext {
        val movieGenres = repository.getMovieCategories().toNameMap()
        val tvGenres = repository.getTvCategories().toNameMap()
        val profile = if (rowScope == RowScope.KIDS) {
            TasteProfile()
        } else {
            runCatchingReporting("InfiniteRowsController", "Taste profile build failed") {
                TasteProfileBuilder.build(
                    favorites = favorites(),
                    progress = progress(),
                    seed = SessionSeed.value,
                ) { ref -> repository.getProfileEntry(ref) }
            }.getOrDefault(TasteProfile())
        }
        return RowContext(rowScope, movieGenres, tvGenres, profile)
    }

    private fun List<com.pointlessapps.filman.data.model.FilterOption>.toNameMap() =
        mapNotNull { option -> option.id.toIntOrNull()?.let { it to option.label } }.toMap()

    private fun GeneratedRow.toSection() = MoviesSection(
        title = RowTitles.resFor(titleKey),
        movies = movies.map(MoviesGridItem::Single),
        feed = feed,
        page = page,
        hasMore = hasMore,
        rowId = rowId,
        titleArgs = titleArgs,
        titleSuffix = if (mixedMedia) {
            if (mediaType == MediaType.TV) R.string.common_tab_series else R.string.common_tab_movies
        } else {
            null
        },
    )

    private companion object {
        const val TAG = "InfiniteRows"
        const val INITIAL_ROWS = 2
        const val MAX_GENERATED_ROWS = 40
    }
}
