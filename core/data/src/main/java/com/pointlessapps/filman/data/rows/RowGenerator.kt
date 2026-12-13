package com.pointlessapps.filman.data.rows

import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.TmdbFeed
import kotlin.random.Random

data class GeneratedRow(
    val rowId: String,
    val titleKey: String,
    val titleArgs: List<String>,
    val mediaType: MediaType,
    val movies: List<MovieItem>,
    val feed: TmdbFeed?,
    val page: Int,
    val hasMore: Boolean,
    /** Recipe kind (e.g. `genre`, `because_you_watched`), for analytics. */
    val kind: String = "",
    /** Recipes tried for this row, including the ones dropped for too few titles. */
    val attempts: Int = 1,
)

/**
 * Endless, deterministic stream of discovery rows.
 *
 *  - Each attempt derives its own RNG from (seed, scope, attempt index), so the same seed replays
 *    the same sequence.
 *  - A recipe signature is never used twice, and a title shown in one row is never shown in another.
 *  - Rows with fewer than [minItems] usable titles are dropped and the next recipe is tried.
 *
 * Not thread-safe: call [next] from one coroutine at a time.
 */
class RowGenerator(
    private val scope: RowScope,
    private val seed: Long,
    private val context: RowContext,
    private val fetchPage: suspend (TmdbFeed, Int) -> PageResult,
    private val filterItems: (List<MovieItem>) -> List<MovieItem> = { it },
    private val minItems: Int = DEFAULT_MIN_ITEMS,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
) {
    private val used = mutableSetOf<String>()
    private val shown = mutableSetOf<String>()
    private var attempt = 0
    private var previousKind: String? = null

    var isExhausted: Boolean = false
        private set

    fun markShown(items: Collection<MovieItem>) {
        items.forEach { shown.add(it.url.canonicalUrl()) }
    }

    private fun List<MovieItem>.unclaimed() = filter { it.url.canonicalUrl() !in shown }

    private suspend fun build(recipe: RowRecipe): Triple<List<MovieItem>, Boolean, Int> {
        recipe.staticItems?.let { items ->
            val unique = items.distinctBy { it.url.canonicalUrl() }
            return Triple(filterItems(unique).unclaimed(), false, 1)
        }
        val feed = recipe.feed ?: return Triple(emptyList(), false, 1)
        var page = recipe.page
        var result = fetchPage(feed, page)
        if (result.movies.isEmpty() && page > 1) {
            page = 1
            result = fetchPage(feed, page)
        }
        return Triple(filterItems(result.movies).unclaimed(), result.hasMore, result.page)
    }

    suspend fun next(): GeneratedRow? {
        if (isExhausted) return null
        val firstAttempt = attempt
        repeat(maxAttempts) {
            val rng: Random = createRng(seed, scope, attempt)
            attempt += 1
            val recipe = RowRecipes.makeRecipe(context, rng, previousKind) ?: return@repeat
            if (!used.add(recipe.signature)) return@repeat

            val (items, hasMore, page) = try {
                build(recipe)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return@repeat
            }
            if (items.size < minItems) return@repeat

            previousKind = recipe.kind
            val movies = items.shuffled(rng).take(MAX_ROW_ITEMS)
            markShown(movies)
            return GeneratedRow(
                rowId = "gen_${recipe.signature}",
                titleKey = recipe.titleKey,
                titleArgs = recipe.titleArgs,
                mediaType = recipe.mediaType,
                movies = movies,
                feed = recipe.feed,
                page = page,
                hasMore = hasMore,
                kind = recipe.kind,
                attempts = attempt - firstAttempt,
            )
        }
        isExhausted = true
        return null
    }

    private companion object {
        const val DEFAULT_MIN_ITEMS = 6
        const val DEFAULT_MAX_ATTEMPTS = 8
        const val MAX_ROW_ITEMS = 20
    }
}
