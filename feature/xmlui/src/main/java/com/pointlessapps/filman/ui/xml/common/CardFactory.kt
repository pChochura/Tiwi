package com.pointlessapps.filman.ui.xml.common

import com.pointlessapps.filman.data.local.ProgressManager.Companion.MARK_AS_WATCHED_PROGRESS_THRESHOLD
import com.pointlessapps.filman.data.model.EpisodeItem
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FEATURED

/**
 * Overlay rules of `MediaCard`: finished or at/over the threshold shows "watched", any other
 * positive progress shows the bar.
 */
internal fun overlayFor(progress: Float?, isFinished: Boolean = false): Pair<Overlay, Float> {
    val value = progress ?: 0f
    return when {
        isFinished || value >= MARK_AS_WATCHED_PROGRESS_THRESHOLD -> Overlay.WATCHED to value
        value > 0f -> Overlay.PROGRESS to value
        else -> Overlay.NONE to 0f
    }
}

internal fun movieCard(
    item: MovieItem,
    index: Int,
    source: CardSource,
    sectionPrefix: String,
    progress: Float?,
    aspect: Float = 0.75f,
    badge: String? = null,
    showRating: Boolean = false,
): CardUi {
    val (overlay, value) = overlayFor(progress)
    return CardUi(
        key = "${item.url}_$index",
        focusKey = "$sectionPrefix${item.url}",
        title = item.titlePl,
        imageUrl = item.posterUrl,
        aspect = aspect,
        source = source,
        payload = item,
        overlay = overlay,
        progress = value,
        badge = badge,
        rating = if (showRating) (item.tiwiRating ?: item.filmanRating)?.normalizedScore else null,
        sectionPrefix = sectionPrefix,
    )
}

internal fun progressCard(
    item: ProgressItem,
    index: Int,
    source: CardSource,
    sectionPrefix: String,
    nextEpisodeTitle: (String) -> String,
): CardUi {
    val (overlay, value) = overlayFor(item.progressPercentage)
    return CardUi(
        key = "${item.url}_$index",
        focusKey = "$sectionPrefix${item.url}",
        title = if (item is ProgressItem.NextEpisode) {
            nextEpisodeTitle(item.seriesTitle ?: item.titlePl)
        } else {
            item.displayTitle
        },
        imageUrl = item.posterUrl,
        aspect = 1.5f,
        source = source,
        payload = item,
        overlay = overlay,
        progress = value,
        badge = item.seasonEpisode,
        sectionPrefix = sectionPrefix,
    )
}

internal fun episodeCard(item: EpisodeItem, sectionPrefix: String): CardUi {
    val (overlay, value) = overlayFor(item.progress, item.isFinished)
    return CardUi(
        key = item.url,
        focusKey = "$sectionPrefix${item.url}",
        title = item.titlePl,
        imageUrl = item.posterUrl,
        aspect = 1.5f,
        source = CardSource.EPISODE,
        payload = item,
        overlay = overlay,
        progress = value,
        sectionPrefix = sectionPrefix,
    )
}

internal fun gridCard(
    item: MoviesGridItem,
    key: String,
    sectionPrefix: String,
    progress: Float?,
    tvShowBadge: String,
): CardUi {
    val movie = item.movieItem
    val (overlay, value) = overlayFor(progress)
    return CardUi(
        key = key,
        focusKey = "$sectionPrefix${movie.url}",
        title = movie.titlePl,
        imageUrl = movie.posterUrl,
        aspect = 0.75f,
        source = CardSource.GRID,
        payload = item,
        overlay = overlay,
        progress = value,
        badge = if (movie.isTvShow) tvShowBadge else null,
        rating = (movie.tiwiRating ?: movie.filmanRating)?.normalizedScore,
        sectionPrefix = sectionPrefix,
    )
}

/** Index-free keys; repeated urls get a numeric suffix so keys stay unique (as in the Compose grid). */
internal fun List<MoviesGridItem>.uniqueKeys(title: String?): List<String> {
    val seen = HashMap<String, Int>(size)
    return map {
        val base = "${title}_${it.movieItem.url}"
        val occurrence = seen.merge(base, 1, Int::plus)!!
        if (occurrence == 1) base else "${base}_$occurrence"
    }
}

/** A poster of the featured carousel (Compose `featuredSection`). */
internal fun featuredPoster(item: MovieItem, progress: Float?): FeaturedPoster {
    // Featured posters treat any known progress below the threshold as "in progress", even 0.
    val overlayAndValue = if (progress == null) Overlay.NONE to 0f else overlayFor(progress).let {
        if (it.first == Overlay.NONE) Overlay.PROGRESS to progress else it
    }
    return FeaturedPoster(
        card = CardUi(
            key = item.url,
            focusKey = "${FEATURED.prefix}${item.url}",
            title = item.titlePl,
            imageUrl = item.posterUrl,
            aspect = 0.75f,
            source = CardSource.FEATURED,
            payload = item,
            overlay = overlayAndValue.first,
            progress = overlayAndValue.second,
            rating = (item.tiwiRating ?: item.filmanRating)?.normalizedScore,
            sectionPrefix = FEATURED.prefix,
        ),
        backdropUrl = item.backgroundUrl,
        logoUrl = item.logoUrl,
        title = item.titlePl,
        certification = item.certification?.takeIf { it.isNotBlank() },
        description = item.description,
    )
}
