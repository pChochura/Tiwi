package com.pointlessapps.filman.ui.details

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.EpisodeItem
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.Season
import com.pointlessapps.filman.ui.components.sections.TabRowSectionItem

val MovieDetailsState.tabs: List<TabRowSectionItem>
    get() =
        buildList {
            if (mediaDetails?.baseItem?.seasons != null) {
                add(
                    TabRowSectionItem(
                        title = R.string.details_episodes,
                        id = TabRowItemId.Episodes.id,
                    ),
                )
            }

            if (tmdbRecommendations.isNotEmpty()) {
                add(
                    TabRowSectionItem(
                        title = R.string.details_recommended,
                        id = TabRowItemId.Recommended.id,
                    ),
                )
            }

            if ((mediaDetails?.collectionMovies?.size ?: 0) > 1) {
                add(
                    TabRowSectionItem(
                        title = R.string.details_collection,
                        id = TabRowItemId.Collection.id,
                    ),
                )
            }

            if (mediaDetails?.similarMovies?.isNotEmpty() == true) {
                add(
                    TabRowSectionItem(
                        title = R.string.details_similar,
                        id = TabRowItemId.Similar.id,
                    ),
                )
            }

            if (mediaDetails?.actors?.isNotEmpty() == true) {
                add(
                    TabRowSectionItem(
                        title = R.string.details_about,
                        id = TabRowItemId.Details.id,
                    ),
                )
            }
        }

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

        if (mostRecent != null) {
            val mostRecentNormalized = mostRecent.url.normalizeUrl()
            val currentIndex =
                flatEpisodes.indexOfFirst {
                    it.third.normalizeUrl() == mostRecentNormalized
                }

            if (mostRecent is ProgressItem.Watched) {
                flatEpisodes.getOrNull(currentIndex + 1)?.let {
                    return WatchButtonState.WatchNextEpisode(
                        season = it.first.toString(),
                        episode = it.second.toString(),
                        url = it.third,
                    )
                }
            } else {
                flatEpisodes.getOrNull(currentIndex)?.let {
                    return WatchButtonState.ContinueEpisode(
                        season = it.first.toString(),
                        episode = it.second.toString(),
                        url = it.third,
                    )
                }
            }
        }

        val firstEpisode = flatEpisodes.firstOrNull()?.third ?: baseItem.url
        return WatchButtonState.Default(firstEpisode)
    }
