package com.pointlessapps.filman.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
@Immutable
data class TvShowSourceSettings(
    val serverName: String? = null,
    val version: String? = null,
    val quality: String? = null,
    val sourceWebsite: String? = null,
    val subtitlesEnabled: Boolean = false,
    val subtitleLanguage: String? = null,
    val subtitleLabel: String? = null,
    val preferredSubtitleGroup: String? = null,
    val preferredRipSource: String? = null,
    /** Shift picked by hand. Automatic results belong to one episode and subtitle, so they are never saved. */
    val manualSubtitleOffsetMs: Int = 0,
    val playbackSpeed: Float? = null,
    val aspectRatioMode: Int? = null,
    val lastKnownEpisodeCount: Int? = null,
    val audioLanguage: String? = null,
    /** Last mode picked in the player's quick mode row ([WatchMode.value]); null = follow the content rule. */
    val watchMode: String? = null,
)

fun MovieItem.getMediaKey(): String? {
    val explicitSeriesRef = MediaRef.parse(seriesUrl, isTvShowHint = true)
    if (explicitSeriesRef != null) {
        return explicitSeriesRef.parentRef.canonicalKey
    }
    val itemRef = MediaRef.parse(
        url,
        isTvShowHint = isTvShow || seasonNumber != null || episodeNumber != null || !seasons.isNullOrEmpty() || nextEpisodeUrl != null || prevEpisodeUrl != null,
    )
    return itemRef?.parentRef?.canonicalKey
}

fun MovieItem.getTvShowKey(): String? {
    val explicitSeriesRef = MediaRef.parse(seriesUrl, isTvShowHint = true)
    if (explicitSeriesRef != null) {
        return explicitSeriesRef.parentRef.canonicalKey
    }
    val itemRef = MediaRef.parse(
        url,
        isTvShowHint = isTvShow || seasonNumber != null || episodeNumber != null || !seasons.isNullOrEmpty() || nextEpisodeUrl != null || prevEpisodeUrl != null,
    )
    if (itemRef != null && itemRef.isTvShow) {
        return itemRef.parentRef.canonicalKey
    }
    return null
}

fun String?.normalizeTvShowKey(): String? {
    if (this == null) return null
    return MediaRef.parse(this, isTvShowHint = true)?.parentRef?.canonicalKey
}
