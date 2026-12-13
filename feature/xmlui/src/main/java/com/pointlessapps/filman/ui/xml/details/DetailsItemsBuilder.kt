package com.pointlessapps.filman.ui.xml.details

import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.CREW
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.Companion.moviesRowPrefix
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.EPISODES
import com.pointlessapps.filman.ui.core.titlecase
import com.pointlessapps.filman.ui.details.MovieDetailsState
import com.pointlessapps.filman.ui.details.WatchButtonState
import com.pointlessapps.filman.ui.details.getSeasonEpisodes
import com.pointlessapps.filman.ui.details.localizeKeywordName
import com.pointlessapps.filman.ui.details.watchButtonState
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.HeroUi
import com.pointlessapps.filman.ui.xml.common.RowKind
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.episodeCard
import com.pointlessapps.filman.ui.xml.common.movieCard

/** Focus restoration prefix of the theme cards in the details screen. */
private const val THEME_CARD_FOCUS_PREFIX = "theme_card_"

/** Strings resolved by the host so the builder stays free of Android resources. */
internal data class DetailsTexts(
    val watchNow: String,
    val unavailable: String,
    val loading: String,
    val watchAgain: String,
    val continueWatching: String,
    val watchNextEpisode: (season: String, episode: String) -> String,
    val continueEpisode: (season: String, episode: String) -> String,
    val season: (number: Int) -> String,
    val collection: String,
    val recommended: String,
    val similar: String,
    val themes: String,
    val directorAndWriters: String,
    val cast: String,
)

internal fun watchButtonText(state: WatchButtonState, texts: DetailsTexts): String = when (state) {
    is WatchButtonState.Default -> texts.watchNow
    is WatchButtonState.Unavailable -> texts.unavailable
    is WatchButtonState.Loading -> texts.loading
    is WatchButtonState.WatchAgain -> texts.watchAgain
    is WatchButtonState.Continue -> texts.continueWatching
    is WatchButtonState.WatchNextEpisode -> texts.watchNextEpisode(state.season, state.episode)
    is WatchButtonState.ContinueEpisode -> texts.continueEpisode(state.season, state.episode)
}

/** Same sections and order as `MovieDetailsContent`'s `LazyVerticalGrid` body. */
internal fun buildDetailsItems(
    state: MovieDetailsState,
    texts: DetailsTexts,
    descriptionExpanded: Boolean,
): List<ScreenItem> {
    if (state.errorMessage != null) return listOf(ScreenItem.Error)

    val items = mutableListOf<ScreenItem>()
    val details = state.mediaDetails
    val progressMap = state.shared.progressMap
    val buttonState = state.watchButtonState

    if (details != null) {
        val base = details.baseItem
        items += ScreenItem.Hero(
            HeroUi(
                url = base.url,
                title = base.titlePl,
                backdropUrl = base.backgroundUrl,
                imdbRating = base.imdbRating?.normalizedScore,
                tiwiRating = (base.tiwiRating ?: base.filmanRating)?.normalizedScore,
                seasonsNumber = details.seasonsNumber,
                duration = details.metaInfo?.duration?.toString(),
                year = details.metaInfo?.year,
                countries = details.metaInfo?.countries.orEmpty(),
                categories = details.categories.map { it.name.titlecase() },
                description = base.description,
                descriptionExpanded = descriptionExpanded,
                watchText = watchButtonText(buttonState, texts),
                watchEnabled = buttonState !is WatchButtonState.Unavailable &&
                    buttonState !is WatchButtonState.Loading,
            ),
        )
    }

    details?.baseItem?.seasons.orEmpty().forEachIndexed { index, season ->
        val episodes = state.getSeasonEpisodes(season, index)
        if (episodes.isEmpty()) return@forEachIndexed
        val title = texts.season(index + 1)
        items += ScreenItem.Header("episodes_row_section_header_$title", title)
        items += ScreenItem.Row(
            key = "episodes_row_section_$title",
            kind = RowKind.LANDSCAPE,
            cards = episodes.map { episodeCard(it, "${EPISODES.prefix}$title") },
        )
    }

    val collection = details?.collectionMovies.orEmpty()
    if (collection.size > 1) moviesRow(items, texts.collection, collection, progressMap)

    details?.actors?.takeIf { it.isNotEmpty() }?.let { actors ->
        actorsRow(items, texts.directorAndWriters, actors.filter {
            it.role == ActorRole.DIRECTOR || it.role == ActorRole.WRITER
        })
        actorsRow(items, texts.cast, actors.filter {
            it.role != ActorRole.DIRECTOR && it.role != ActorRole.WRITER
        })
    }

    if (state.tmdbRecommendations.isNotEmpty()) {
        moviesRow(items, texts.recommended, state.tmdbRecommendations, progressMap)
    }

    val similar = details?.similarMovies.orEmpty()
    if (similar.isNotEmpty()) moviesRow(items, texts.similar, similar, progressMap)

    val themes = details?.tags.orEmpty().mapNotNull { tag ->
        tag.url.toIntOrNull()?.let { id ->
            FilterOption(id = id.toString(), label = localizeKeywordName(id, tag.name))
        }
    }
    if (themes.isNotEmpty()) {
        items += ScreenItem.Header("theme_cards_title", texts.themes)
        themes.forEachIndexed { index, theme ->
            items += ScreenItem.ThemeCard(
                card = CardUi(
                    key = theme.id,
                    focusKey = "$THEME_CARD_FOCUS_PREFIX${theme.id}",
                    title = theme.label,
                    imageUrl = null,
                    aspect = 1.5f,
                    source = CardSource.THEME,
                    payload = theme,
                ),
                index = index,
            )
        }
    }

    return items
}

private fun moviesRow(
    items: MutableList<ScreenItem>,
    title: String,
    movies: List<MovieItem>,
    progressMap: Map<String, Float>,
) {
    val prefix = moviesRowPrefix(title)
    items += ScreenItem.Header("movies_row_section_header_$title", title)
    items += ScreenItem.Row(
        key = "movies_row_section_$title",
        kind = RowKind.POSTER,
        cards = movies.mapIndexed { index, item ->
            movieCard(item, index, CardSource.DETAILS_MOVIE_ROW, prefix, progressMap[item.url])
        },
    )
}

private fun actorsRow(items: MutableList<ScreenItem>, title: String, actors: List<ActorInfo>) {
    if (actors.isEmpty()) return
    items += ScreenItem.ActorsRow(
        key = "actors_$title",
        title = title,
        cards = actors.mapIndexed { index, actor ->
            CardUi(
                key = "${actor.url}_$index",
                focusKey = "${CREW.prefix}$title${actor.url}",
                title = actor.name,
                imageUrl = actor.avatarUrl,
                aspect = 1f,
                source = CardSource.ACTOR,
                payload = actor,
            )
        },
    )
}

