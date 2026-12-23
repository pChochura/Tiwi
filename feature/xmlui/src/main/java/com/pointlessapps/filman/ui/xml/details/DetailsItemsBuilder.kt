package com.pointlessapps.filman.ui.xml.details

import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.local.ProgressManager.Companion.MARK_AS_WATCHED_PROGRESS_THRESHOLD
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ReleaseInfo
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
import com.pointlessapps.filman.ui.xml.common.SpotlightSlide
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.episodeCard
import com.pointlessapps.filman.ui.xml.common.movieCard

/** Ids of the question cards of the details page; the host maps their buttons to events. */
internal const val DETAILS_RATE_PROMPT_ID = "details_did_you_like"
internal const val DETAILS_SURPRISE_PROMPT_ID = "details_surprise"

private const val SPOTLIGHT_SLIDES = 6
private const val MIN_SPOTLIGHT_SLIDES = 3
private const val MIN_DIRECTOR_ROW = 4
private const val SURPRISE_BACKDROPS = 4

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
    val castAndCrew: (count: Int) -> String,
    val roleDirector: String,
    val roleWriter: String,
    val roleCast: String,
    val becauseWatched: String,
    val knownFor: (name: String) -> String,
    val sameDirector: (name: String) -> String,
    val collectionTitle: (title: String) -> String,
    val titlesCount: (count: Int) -> String,
    val didYouLikeTitle: String,
    val likeIt: String,
    val dontRecommend: String,
    val surpriseTitle: String,
    val surpriseDescription: String,
    val surpriseButton: String,
    val nextRandom: String,
    val releaseBadge: (ReleaseInfo) -> String? = { null },
)

/** Space between the hero and a collection banner that directly follows it. */
private const val HERO_TO_BANNER_GAP_DP = 32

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
    focusNextRandom: Boolean = false,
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
                releaseBadge = details.releaseInfo?.let(texts.releaseBadge),
                countries = details.metaInfo?.countries.orEmpty(),
                categories = details.categories.map { it.name.titlecase() },
                description = base.description,
                descriptionExpanded = descriptionExpanded,
                watchText = watchButtonText(buttonState, texts),
                watchEnabled = true,
                nextRandomText = state.surpriseSource?.let { if (state.isSurpriseBusy) texts.loading else texts.nextRandom },
                focusNextRandom = focusNextRandom,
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

    // A title shows up in one row only: later rows skip what an earlier one already lists.
    val shown = HashSet<String>()
    details?.baseItem?.url?.let { shown += it.canonicalUrl() }
    fun List<MovieItem>.unseen() = filter { shown.add(it.url.canonicalUrl()) }

    val collection = details?.collectionMovies.orEmpty()
    if (collection.size > 1 && details != null) {
        val base = details.baseItem
        val bannerTitle = texts.collectionTitle(base.titlePl)
        // The banner opens the collection screen; its titles are not repeated in the rows below.
        items += ScreenItem.CollectionBanner(
            card = CardUi(
                key = "details_collection_banner",
                focusKey = "details_collection_banner",
                title = bannerTitle,
                imageUrl = base.posterUrl,
                aspect = 2f / 3f,
                source = CardSource.COLLECTION,
                payload = base,
            ),
            title = bannerTitle,
            subtitle = texts.titlesCount(collection.size),
            backdropUrl = base.backgroundUrl,
            posterUrls = collection.map { it.posterUrl }.filter { it.isNotBlank() }.take(3),
            topGapDp = if (items.lastOrNull() is ScreenItem.Hero) HERO_TO_BANNER_GAP_DP else 0,
        )
        collection.forEach { shown += it.url.canonicalUrl() }
    }

    // "More like this": a slideshow when the recommendations have backdrops, else a poster row.
    val recommendations = state.tmdbRecommendations.filter { it.url.canonicalUrl() !in shown }
    val slides = recommendations.filter { !it.backgroundUrl.isNullOrBlank() }.take(SPOTLIGHT_SLIDES)
    if (slides.size >= MIN_SPOTLIGHT_SLIDES) {
        val prefix = moviesRowPrefix(texts.recommended)
        items += ScreenItem.Header("movies_row_section_header_${texts.recommended}", texts.recommended)
        items += ScreenItem.Spotlight(
            key = "details_spotlight",
            slides = slides.mapIndexed { index, movie ->
                SpotlightSlide(
                    card = movieCard(movie, index, CardSource.DETAILS_MOVIE_ROW, prefix, progressMap[movie.url]),
                    backdropUrl = movie.backgroundUrl,
                    year = movie.year?.toString(),
                    imdbRating = movie.imdbRating?.normalizedScore,
                    tiwiRating = (movie.tiwiRating ?: movie.filmanRating)?.normalizedScore,
                    description = movie.description,
                )
            },
        )
        slides.forEach { shown += it.url.canonicalUrl() }
    } else if (recommendations.isNotEmpty()) {
        moviesRow(items, texts.recommended, recommendations, progressMap)
        recommendations.forEach { shown += it.url.canonicalUrl() }
    }

    details?.actors?.takeIf { it.isNotEmpty() }?.let { castAndCrewRow(items, texts, it, state.shared.followedPersonIds) }

    state.knownForName?.let { name ->
        state.knownFor.unseen().takeIf { it.isNotEmpty() }?.let { moviesRow(items, texts.knownFor(name), it, progressMap) }
    }
    state.directorName?.let { name ->
        state.fromDirector.unseen().takeIf { it.size >= MIN_DIRECTOR_ROW }?.let {
            moviesRow(items, texts.sameDirector(name), it, progressMap)
        }
    }

    val similar = details?.similarMovies.orEmpty().filter { it.url.canonicalUrl() !in shown }
    if (similar.isNotEmpty()) {
        val finished = (details?.baseItem?.url?.let { progressMap[it] } ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
        moviesRow(items, if (finished) texts.becauseWatched else texts.similar, similar, progressMap)
        similar.forEach { shown += it.url.canonicalUrl() }
    }

    val base = details?.baseItem
    state.ratePrompt?.movie?.let { asked ->
        val image = asked.backgroundUrl?.takeIf { it.isNotBlank() } ?: asked.posterUrl
        items += ScreenItem.Prompt(
            id = DETAILS_RATE_PROMPT_ID,
            title = texts.didYouLikeTitle,
            subtitle = listOfNotNull(asked.titlePl.takeIf { it.isNotBlank() }, asked.year?.let { "($it)" }).joinToString(" "),
            description = null,
            imageUrl = image,
            backgroundUrls = listOf(image),
            centered = false,
            primaryLabel = texts.likeIt,
            primaryIconRes = UiR.drawable.ic_favorite,
            secondaryLabel = texts.dontRecommend,
            secondaryIconRes = UiR.drawable.ic_block,
            isBusy = false,
        )
    }

    if (base != null && !state.isSurpriseDismissed) {
        items += ScreenItem.Prompt(
            id = DETAILS_SURPRISE_PROMPT_ID,
            title = texts.surpriseTitle,
            subtitle = null,
            description = texts.surpriseDescription,
            imageUrl = null,
            // The same four backdrops every time the page is built, so the card never changes under the user.
            backgroundUrls = (state.tmdbRecommendations + details.similarMovies)
                .mapNotNull { it.backgroundUrl?.takeIf(String::isNotBlank) }
                .distinct()
                .take(SURPRISE_BACKDROPS),
            centered = true,
            primaryLabel = texts.surpriseButton,
            primaryIconRes = UiR.drawable.ic_casino,
            secondaryLabel = null,
            secondaryIconRes = null,
            isBusy = state.isSurpriseBusy,
        )
    }

    val themes = details?.tags.orEmpty().mapNotNull { tag ->
        tag.url.toIntOrNull()?.let { id ->
            FilterOption(id = id.toString(), label = localizeKeywordName(id, tag.name))
        }
    }
    if (themes.isNotEmpty()) {
        items += ScreenItem.Header("theme_cards_title", texts.themes)
        items += ScreenItem.ChipRow(
            key = "theme_chips",
            chips = themes.map { theme ->
                CardUi(
                    key = theme.id,
                    focusKey = "$THEME_CARD_FOCUS_PREFIX${theme.id}",
                    title = theme.label,
                    imageUrl = null,
                    aspect = 1f,
                    source = CardSource.THEME,
                    payload = theme,
                )
            },
        )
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

/**
 * One row: directors, then writers, then the cast. Its first card of each group has a pill with
 * the group, and the line under a name is the person's role or, for actors, their character.
 */
private fun castAndCrewRow(
    items: MutableList<ScreenItem>,
    texts: DetailsTexts,
    actors: List<ActorInfo>,
    followedIds: Set<String>,
) {
    val directors = actors.filter { it.role == ActorRole.DIRECTOR }
    val writers = actors.filter { it.role == ActorRole.WRITER }
    val cast = actors.filter { it.role != ActorRole.DIRECTOR && it.role != ActorRole.WRITER }
    val ordered = directors + writers + cast
    if (ordered.isEmpty()) return
    val firstOfGroup = listOfNotNull(directors.firstOrNull(), writers.firstOrNull(), cast.firstOrNull())
    items += ScreenItem.ActorsRow(
        key = "cast_and_crew",
        title = texts.castAndCrew(ordered.size),
        cards = ordered.mapIndexed { index, actor ->
            val group = when (actor.role) {
                ActorRole.DIRECTOR -> texts.roleDirector
                ActorRole.WRITER -> texts.roleWriter
                else -> texts.roleCast
            }
            CardUi(
                key = "${actor.url}_${actor.role}_$index",
                focusKey = "${CREW.prefix}cast_and_crew${actor.url}_${actor.role}",
                title = actor.name,
                imageUrl = actor.avatarUrl,
                aspect = 2f / 3f,
                source = CardSource.ACTOR,
                payload = actor,
                subtitle = when (actor.role) {
                    ActorRole.DIRECTOR -> texts.roleDirector
                    ActorRole.WRITER -> texts.roleWriter
                    else -> actor.character
                },
                badge = group.takeIf { actor in firstOfGroup },
                isFollowed = actor.url in followedIds,
            )
        },
    )
}
