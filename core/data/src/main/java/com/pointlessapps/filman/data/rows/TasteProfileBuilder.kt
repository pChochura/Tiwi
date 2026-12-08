package com.pointlessapps.filman.data.rows

import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Samples a few titles the user cares about (favorites, watched, in progress) and loads each with
 * ONE request (append_to_response). The sample changes with the seed, so profile rows vary per launch.
 */
object TasteProfileBuilder {
    private const val MAX_ENTRIES = 8
    private const val CONCURRENCY = 6

    fun collectSeedRefs(favorites: List<MovieItem>, progress: List<ProgressItem>): List<MediaRef> {
        val refs = LinkedHashMap<String, MediaRef>()
        favorites.forEach { fav ->
            MediaRef.parse(fav.url, fav.isTvShow)?.parentRef?.let { refs.putIfAbsent(it.canonicalKey, it) }
        }
        progress.forEach { p ->
            val pct = p.progressPercentage
            val completed = p is ProgressItem.Watched || p is ProgressItem.NextEpisode || pct >= 0.95f
            if (!completed && pct < 0.25f) return@forEach
            val isTv = p.season != null || p.parentUrl?.startsWith("show_") == true
            MediaRef.parse(p.parentUrl ?: p.url, isTv)?.parentRef
                ?.let { refs.putIfAbsent(it.canonicalKey, it) }
        }
        return refs.values.toList()
    }

    suspend fun build(
        favorites: List<MovieItem>,
        progress: List<ProgressItem>,
        seed: Long,
        max: Int = MAX_ENTRIES,
        load: suspend (MediaRef) -> ProfileEntry?,
    ): TasteProfile {
        val refs = collectSeedRefs(favorites, progress)
        if (refs.isEmpty()) return TasteProfile()
        val sample = refs.shuffled(createRng(seed, "taste-profile")).take(max)
        val gate = Semaphore(CONCURRENCY)
        val loaded = coroutineScope {
            sample.map { ref -> async { gate.withPermit { runCatching { load(ref) }.getOrNull() } } }
                .awaitAll()
        }
        return TasteProfile(loaded.filterNotNull())
    }
}
