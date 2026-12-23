package com.pointlessapps.filman.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
@Immutable
data class DetailedMedia(
    val baseItem: MovieItem,
    val embeds: List<EmbedLink> = emptyList(),
    val categories: List<CategoryInfo> = emptyList(),
    val tags: List<TagInfo> = emptyList(),
    val metaInfo: MediaMetadata? = null,
    val actors: List<ActorInfo> = emptyList(),
    val similarMovies: List<MovieItem> = emptyList(),
    val collectionMovies: List<MovieItem> = emptyList(),
    val recommendations: List<MovieItem> = emptyList(),
    val recommendationsTotalPages: Int = 1,
    val trailerUrl: String? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val releaseInfo: ReleaseInfo? = null,
) {
    val seasonsNumber: Int?
        get() = baseItem.seasons?.size
}
