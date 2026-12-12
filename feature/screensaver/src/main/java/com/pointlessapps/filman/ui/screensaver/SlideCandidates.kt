package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import kotlin.random.Random

/** Selection of the titles the screensaver may show. Pure, so it can be tested without Android. */
internal object SlideCandidates {

    /** Canonical key shared by a title, its episodes and its seasons. */
    fun keyOf(item: MovieItem): String = DislikedManager.keyOf(item.url, item.isTvShow)

    fun keyOf(url: String): String = DislikedManager.keyOf(url)

    /**
     * Keys of titles that were fully watched. A single watched episode does not count, only a
     * movie or a show that was marked as watched as a whole.
     */
    fun watchedKeys(progress: List<ProgressItem>): Set<String> {
        val keys = HashSet<String>()
        for (item in progress) {
            if (item !is ProgressItem.Watched || item.season != null) continue
            keys += keyOf(item.url)
            item.parentUrl?.let { keys += keyOf(it) }
        }
        return keys
    }

    fun keysOf(items: List<MovieItem>): Set<String> = items.mapTo(HashSet(), ::keyOf)

    fun hasImage(item: MovieItem): Boolean =
        item.backgroundUrl?.isNotBlank() == true || item.posterUrl.isNotBlank()

    /** Drops unusable, excluded and duplicate titles and returns the rest in random order. */
    fun build(
        candidates: List<MovieItem>,
        excludedKeys: Set<String>,
        random: Random,
    ): List<MovieItem> = candidates
        .filter(::hasImage)
        .filter { keyOf(it) !in excludedKeys }
        .distinctBy(::keyOf)
        .shuffled(random)
}
