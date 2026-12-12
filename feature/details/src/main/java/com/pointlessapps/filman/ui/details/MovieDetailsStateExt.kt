package com.pointlessapps.filman.ui.details

import com.pointlessapps.filman.data.model.EpisodeItem
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.Season

fun MovieDetailsState.getSeasonEpisodes(
    season: Season,
    seasonIndex: Int,
) = season.episodes.mapIndexed { index, episode ->
    val episodeNormalized = episode.url.normalizeUrl()

    val progress =
        progressMap.entries
            .firstOrNull {
                it.key.normalizeUrl() == episodeNormalized
            }?.value

    val seasons = mediaDetails?.baseItem?.seasons.orEmpty()
    val nextEp =
        season.episodes.getOrNull(index + 1)
            ?: seasons.getOrNull(seasonIndex + 1)?.episodes?.firstOrNull()

    val epRef = MediaRef.parse(episode.url, isTvShowHint = true)
    val epNumber = epRef?.episode ?: (index + 1)
    val seasonNum = epRef?.season ?: (seasonIndex + 1)

    EpisodeItem(
        titlePl = episode.title,
        titleEn = null,
        url = episode.url,
        posterUrl = mediaDetails?.baseItem?.posterUrl.orEmpty(),
        progress = progress ?: 0f,
        season = seasonNum,
        episode = epNumber,
        nextEpisodeUrl = nextEp?.url,
    )
}

private fun String?.normalizeUrl(): String? {
    if (this == null) return null
    return MediaRef.parse(this)?.canonicalKey ?: this
}

val MovieDetailsState.watchButtonState: WatchButtonState
    get() {
        val baseItem = mediaDetails?.baseItem ?: return WatchButtonState.Default("")
        val isSeries = baseItem.seasons != null

        val mostRecent =
            progressList.firstOrNull { progress ->
                progress.parentUrl == baseItem.url
            }

        if (!isSeries) {
            if (mediaDetails.embeds.isEmpty()) {
                if (isExtractingLinks) return WatchButtonState.Loading
                return WatchButtonState.Unavailable
            }

            return when (mostRecent) {
                is ProgressItem.InProgress -> WatchButtonState.Continue(baseItem.url)
                is ProgressItem.Watched -> WatchButtonState.WatchAgain(baseItem.url)
                else -> WatchButtonState.Default(baseItem.url)
            }
        }

        val flatEpisodes =
            baseItem.seasons?.flatMapIndexed { sIndex, season ->
                season.episodes.mapIndexed { eIndex, episode ->
                    Triple(sIndex + 1, eIndex + 1, episode.url)
                }
            } ?: emptyList()

        if (flatEpisodes.isEmpty()) {
            return WatchButtonState.Unavailable
        }

        return pickSeriesWatchButtonState(flatEpisodes, progressList, baseItem.url)
    }

/**
 * The progress list keeps the furthest-ahead episode first, so the entry touched last is found by
 * timestamp. Ties (e.g. a "mark previous as watched" batch) go to the highest season/episode.
 */
internal fun pickCurrentProgress(
    progressList: List<ProgressItem>,
    showUrl: String,
): ProgressItem? {
    val parent = showUrl.normalizeUrl()
    return progressList
        .filter { it.parentUrl.normalizeUrl() == parent }
        .maxWithOrNull(
            compareBy<ProgressItem> { it.timestamp }
                .thenBy { it.season ?: 0 }
                .thenBy { it.episode ?: 0 },
        )
}

/** [flatEpisodes] holds (season, episode, url) of every episode in playing order. */
internal fun pickSeriesWatchButtonState(
    flatEpisodes: List<Triple<Int, Int, String>>,
    progressList: List<ProgressItem>,
    showUrl: String,
): WatchButtonState {
    val first = flatEpisodes.firstOrNull() ?: return WatchButtonState.Unavailable
    val default = WatchButtonState.Default(first.third)

    val current = pickCurrentProgress(progressList, showUrl) ?: return default
    val currentUrl = current.url.normalizeUrl()
    val index = flatEpisodes.indexOfFirst { it.third.normalizeUrl() == currentUrl }
    if (index == -1) return default

    if (current is ProgressItem.Watched) {
        val next = flatEpisodes.getOrNull(index + 1)
            ?: return WatchButtonState.WatchAgain(first.third)
        return WatchButtonState.WatchNextEpisode(
            season = next.first.toString(),
            episode = next.second.toString(),
            url = next.third,
        )
    }

    val episode = flatEpisodes[index]
    return WatchButtonState.ContinueEpisode(
        season = episode.first.toString(),
        episode = episode.second.toString(),
        url = episode.third,
    )
}
