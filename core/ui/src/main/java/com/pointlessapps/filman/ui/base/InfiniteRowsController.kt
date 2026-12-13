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
import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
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

    /** Analytics facts per generated row, by row id: recipe kind and 1-based position in the feed. */
    private val rowInfo = mutableMapOf<String, Pair<String, Int>>()
    private val scopeName = rowScope.name.lowercase()

    private val mixedMedia get() = rowScope == RowScope.HOME || rowScope == RowScope.KIDS

    /** (Re)starts the generator. [alreadyShown] are the titles on screen, so rows do not repeat them. */
    fun start(alreadyShown: List<MovieItem>) {
        startJob?.cancel()
        val token = ++generation
        generator = null
        rowInfo.clear()
        updateShared { it.copy(generatedRows = emptyList(), generatorDone = false, isGeneratingRow = false) }

        startJob = coroutineScope.launch {
            val ctx = try {
                buildContext()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e(TAG, "Building the row context failed", e)
                trackFailure("context", e)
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
                repeat(INITIAL_ROWS) { loadNext(token, trigger = TRIGGER_INITIAL) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e(TAG, "Loading the initial rows failed", e)
                trackFailure("initial", e)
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
                loadNext(token, trigger = TRIGGER_SCROLL)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e(TAG, "Loading the next row failed", e)
                trackFailure("scroll", e)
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
                trackFailure("row_page", e)
                return@launch
            }
            val (kind, index) = rowInfo[rowId] ?: ("" to 0)
            Analytics.instance.track(
                AnalyticsEvent.ROW_PAGE_LOADED,
                mapOf(
                    "scope" to scopeName,
                    "kind" to kind,
                    "row_index" to index,
                    "page" to row.page + 1,
                    "items" to next.movies.size,
                    "has_more" to next.hasMore,
                ),
            )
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

    private suspend fun loadNext(token: Int, trigger: String) {
        val gen = generator ?: return
        mutex.withLock {
            if (token != generation) return
            val shownRows = sharedState().generatedRows.size
            if (shownRows >= MAX_GENERATED_ROWS) {
                trackExhausted(reason = "cap", rows = shownRows)
                updateShared { it.copy(generatorDone = true) }
                return
            }
            updateShared { it.copy(isGeneratingRow = true) }
            val startedAt = System.currentTimeMillis()
            val row = try {
                gen.next()
            } finally {
                if (token == generation) updateShared { it.copy(isGeneratingRow = false) }
            }
            if (token != generation) return
            if (row == null) {
                trackExhausted(reason = "no_recipes", rows = shownRows)
                updateShared { it.copy(generatorDone = true) }
            } else {
                val index = rowInfo.size + 1
                rowInfo[row.rowId] = row.kind to index
                Analytics.instance.track(
                    AnalyticsEvent.ROW_GENERATED,
                    mapOf(
                        "scope" to scopeName,
                        "kind" to row.kind,
                        "media_type" to row.mediaType.name.lowercase(),
                        "row_index" to index,
                        "trigger" to trigger,
                        "items" to row.movies.size,
                        "attempts" to row.attempts,
                        "ms" to System.currentTimeMillis() - startedAt,
                        "has_more" to row.hasMore,
                    ),
                )
                updateShared { it.copy(generatedRows = it.generatedRows + row.toSection()) }
            }
        }
    }

    /**
     * Analytics data for a title opened from a generated row: scope, row kind, row position and the
     * title's position in the row. Null when [url] is not in a generated row.
     */
    fun describeItem(url: String): Map<String, Any?>? {
        val rows = sharedState().generatedRows
        rows.forEach { section ->
            val position = section.movies.indexOfFirst { it.movieItem.url == url }
            if (position >= 0) {
                val (kind, index) = rowInfo[section.rowId] ?: return@forEach
                return mapOf(
                    "source" to "generated_row",
                    "scope" to scopeName,
                    "kind" to kind,
                    "row_index" to index,
                    "position" to position + 1,
                )
            }
        }
        return null
    }

    private fun trackExhausted(reason: String, rows: Int) {
        Analytics.instance.track(
            AnalyticsEvent.ROWS_EXHAUSTED,
            mapOf("scope" to scopeName, "reason" to reason, "rows" to rows),
        )
    }

    private fun trackFailure(stage: String, e: Exception) {
        Analytics.instance.track(
            AnalyticsEvent.ROW_GENERATION_FAILED,
            mapOf("scope" to scopeName, "stage" to stage, "type" to e::class.java.simpleName),
        )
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
        const val TRIGGER_INITIAL = "initial"
        const val TRIGGER_SCROLL = "scroll"
    }
}
