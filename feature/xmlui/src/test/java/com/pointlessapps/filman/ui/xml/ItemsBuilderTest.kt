package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.data.model.ReleaseStatus
import com.pointlessapps.filman.data.follow.FollowedRelease
import com.pointlessapps.filman.data.home.SurpriseSource
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.details.MovieDetailsState
import com.pointlessapps.filman.ui.details.WatchButtonState
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.xml.common.Overlay
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.overlayFor
import com.pointlessapps.filman.ui.xml.details.DetailsTexts
import com.pointlessapps.filman.ui.xml.details.buildDetailsItems
import com.pointlessapps.filman.ui.xml.details.watchButtonText
import com.pointlessapps.filman.ui.xml.home.HomeInput
import com.pointlessapps.filman.ui.xml.home.HomeTexts
import com.pointlessapps.filman.ui.xml.home.buildHomeItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemsBuilderTest {

    private fun movie(id: Int) = MovieItem(url = "movie_$id", titlePl = "M$id", posterUrl = "p$id")

    private val homeTexts = HomeTexts(
        continueWatching = "Continue",
        newEpisodes = "New",
        watchlist = "Later",
        jumpBackIn = "Jump",
        tvShowsBadge = "TV",
        nextEpisode = { "$it - next" },
        sectionTitles = listOf("Trending"),
        generatedTitles = emptyList(),
    )

    private fun homeInput(
        featured: List<MovieItem> = emptyList(),
        progress: List<ProgressItem> = emptyList(),
        sections: List<MoviesSection> = emptyList(),
        hasError: Boolean = false,
        pinned: List<ScreenItem.Prompt> = emptyList(),
        inline: List<Pair<Int, ScreenItem.Prompt>> = emptyList(),
    ) = HomeInput(
        hasError = hasError,
        isShowingStaleData = false,
        featuredItems = featured,
        progressItems = progress,
        newEpisodes = emptyList(),
        watchlist = emptyList(),
        jumpBackInItems = emptyList(),
        moviesSections = sections,
        generatedRows = emptyList(),
        isGeneratingRow = false,
        generatorDone = true,
        progressMap = emptyMap(),
        topPaddingPx = 100,
        pinnedPrompts = pinned,
        inlinePrompts = inline,
    )

    private fun prompt(id: String) = ScreenItem.Prompt(
        id = id,
        title = id,
        subtitle = null,
        description = null,
        imageUrl = null,
        backgroundUrls = emptyList(),
        centered = false,
        primaryLabel = "ok",
        primaryIconRes = null,
        secondaryLabel = null,
        secondaryIconRes = null,
        isBusy = false,
    )

    @Test
    fun `pinned prompts sit right after the hero, before continue watching`() {
        val progress = ProgressItem.InProgress(0.5f, "movie_9", "movie_9", 100L, titlePl = "P")
        val items = buildHomeItems(
            homeInput(featured = listOf(movie(1)), progress = listOf(progress), pinned = listOf(prompt("surprise"))),
            homeTexts,
        )
        assertTrue(items[0] is ScreenItem.Featured)
        assertEquals("prompt_surprise", items[1].key)
        assertEquals("Continue", (items[2] as ScreenItem.Header).title)
    }

    @Test
    fun `inline prompts follow the row with their index`() {
        val section = MoviesSection(title = 1, movies = (1..3).map { MoviesGridItem.Single(movie(it)) }, hasMore = false)
        val items = buildHomeItems(
            homeInput(sections = listOf(section), inline = listOf(0 to prompt("think"), 5 to prompt("never"))),
            homeTexts,
        )
        assertEquals("prompt_think", items.last().key)
        assertTrue(items.none { it.key == "prompt_never" })
    }

    @Test
    fun `error replaces all home content`() {
        assertEquals(listOf(ScreenItem.Error), buildHomeItems(homeInput(hasError = true), homeTexts))
    }

    @Test
    fun `no featured items adds a top spacer`() {
        val items = buildHomeItems(homeInput(), homeTexts)
        assertEquals(ScreenItem.TopSpacer(100), items.first())
    }

    @Test
    fun `featured then continue watching header and landscape row`() {
        val progress = ProgressItem.InProgress(0.5f, "movie_9", "movie_9", 100L, titlePl = "P")
        val items = buildHomeItems(homeInput(featured = listOf(movie(1)), progress = listOf(progress)), homeTexts)
        assertTrue(items[0] is ScreenItem.Featured)
        assertEquals("Continue", (items[1] as ScreenItem.Header).title)
        val row = items[2] as ScreenItem.Row
        assertEquals(Overlay.PROGRESS, row.cards.single().overlay)
        assertEquals("continue_movie_9", row.cards.single().focusKey)
    }

    @Test
    fun `full grid row with more pages drops the last card for the show more tile`() {
        val section = MoviesSection(
            title = 1,
            movies = (1..10).map { MoviesGridItem.Single(movie(it)) },
            hasMore = true,
        )
        val items = buildHomeItems(homeInput(sections = listOf(section)), homeTexts)
        assertEquals(9, items.count { it is ScreenItem.GridCard })
        val showMore = items.last() as ScreenItem.ShowMore
        assertEquals(1, showMore.sectionTitleRes)
        assertEquals("recommended_movie_9", showMore.lastCardFocusKey)
    }

    @Test
    fun `overlay thresholds match MediaCard`() {
        assertEquals(Overlay.NONE, overlayFor(null).first)
        assertEquals(Overlay.NONE, overlayFor(0f).first)
        assertEquals(Overlay.PROGRESS, overlayFor(0.3f).first)
        assertEquals(Overlay.WATCHED, overlayFor(0.99f).first)
        assertEquals(Overlay.WATCHED, overlayFor(0.1f, isFinished = true).first)
    }

    private val detailsTexts = DetailsTexts(
        watchNow = "Watch",
        unavailable = "Unavailable",
        loading = "Loading",
        watchAgain = "Again",
        continueWatching = "Continue",
        watchNextEpisode = { s, e -> "Next S${s}E$e" },
        continueEpisode = { s, e -> "Continue S${s}E$e" },
        season = { "Season $it" },
        collection = "Collection",
        recommended = "Recommended",
        similar = "Similar",
        themes = "Themes",
        castAndCrew = { "Cast & crew $it" },
        roleDirector = "Director",
        roleWriter = "Writer",
        roleCast = "Cast",
        becauseWatched = "Because you watched",
        knownFor = { "Also: $it" },
        sameDirector = { "More from $it" },
        collectionTitle = { "Collection: $it" },
        titlesCount = { "$it titles" },
        didYouLikeTitle = "Did you like it?",
        likeIt = "Like it",
        dontRecommend = "Don't recommend",
        surpriseTitle = "Can't decide?",
        surpriseDescription = "Pick one",
        surpriseButton = "Surprise me",
        nextRandom = "Next random",
    )

    @Test
    fun `only a title picked at random offers the next random one`() {
        val state = MovieDetailsState(mediaDetails = DetailedMedia(baseItem = movie(1)))
        fun hero(state: MovieDetailsState) =
            buildDetailsItems(state, detailsTexts, false).filterIsInstance<ScreenItem.Hero>().single().hero

        assertEquals(null, hero(state).nextRandomText)
        assertEquals("Next random", hero(state.copy(surpriseSource = SurpriseSource())).nextRandomText)
    }

    @Test
    fun `watch button text follows the button state`() {
        assertEquals("Watch", watchButtonText(WatchButtonState.Default("u"), detailsTexts))
        assertEquals("Unavailable", watchButtonText(WatchButtonState.Unavailable, detailsTexts))
        assertEquals("Next S2E3", watchButtonText(WatchButtonState.WatchNextEpisode("2", "3", "u"), detailsTexts))
        assertEquals("Continue S1E4", watchButtonText(WatchButtonState.ContinueEpisode("1", "4", "u"), detailsTexts))
    }

    @Test
    fun `details error shows only the error item`() {
        val state = MovieDetailsState(shared = SharedState(errorMessage = TextValue.DynamicString("x")))
        assertEquals(listOf(ScreenItem.Error), buildDetailsItems(state, detailsTexts, descriptionExpanded = false))
    }

    @Test
    fun `details recommendations become a poster row`() {
        val state = MovieDetailsState(tmdbRecommendations = listOf(movie(1), movie(2)))
        val items = buildDetailsItems(state, detailsTexts, descriptionExpanded = false)
        assertEquals("Recommended", (items[0] as ScreenItem.Header).title)
        assertEquals(2, (items[1] as ScreenItem.Row).cards.size)
    }

    private fun rich(id: Int) = movie(id).copy(backgroundUrl = "b$id")

    private fun detailsState(
        recommendations: List<MovieItem> = emptyList(),
        similar: List<MovieItem> = emptyList(),
        collection: List<MovieItem> = emptyList(),
        tags: List<com.pointlessapps.filman.data.model.TagInfo> = emptyList(),
        progress: Float? = null,
    ) = MovieDetailsState(
        shared = SharedState(progressMap = if (progress != null) mapOf("movie_100" to progress) else emptyMap()),
        mediaDetails = com.pointlessapps.filman.data.model.DetailedMedia(
            baseItem = movie(100),
            similarMovies = similar,
            collectionMovies = collection,
            tags = tags,
        ),
        tmdbRecommendations = recommendations,
    )

    @Test
    fun `recommendations with backdrops become a spotlight, without them a row`() {
        val withBackdrops = buildDetailsItems(detailsState(recommendations = (1..5).map { rich(it) }), detailsTexts, false)
        assertEquals(5, withBackdrops.filterIsInstance<ScreenItem.Spotlight>().single().slides.size)
        val without = buildDetailsItems(detailsState(recommendations = (1..5).map { movie(it) }), detailsTexts, false)
        assertTrue(without.none { it is ScreenItem.Spotlight })
        assertTrue(without.any { it is ScreenItem.Row })
    }

    @Test
    fun `collection is a banner that opens the collection screen, with no row`() {
        val items = buildDetailsItems(detailsState(collection = listOf(movie(99), movie(100), movie(101))), detailsTexts, false)
        val banner = items.filterIsInstance<ScreenItem.CollectionBanner>().single()
        assertEquals("Collection: M100", banner.title)
        assertEquals("3 titles", banner.subtitle)
        assertEquals(com.pointlessapps.filman.ui.xml.common.CardSource.COLLECTION, banner.card.source)
        assertEquals("movie_100", (banner.card.payload as MovieItem).url)
        assertTrue(items.none { it is ScreenItem.Row || it is ScreenItem.Header })
    }

    @Test
    fun `collection titles are not repeated in later rows`() {
        val items = buildDetailsItems(
            detailsState(collection = listOf(movie(99), movie(100)), similar = listOf(movie(99), movie(7))),
            detailsTexts,
            false,
        )
        assertEquals(listOf("M7"), items.filterIsInstance<ScreenItem.Row>().single().cards.map { it.title })
    }

    @Test
    fun `a title is listed in one row only`() {
        val items = buildDetailsItems(
            detailsState(recommendations = (1..4).map { rich(it) }, similar = listOf(movie(2), movie(7), movie(8))),
            detailsTexts,
            false,
        )
        val row = items.filterIsInstance<ScreenItem.Row>().single()
        assertEquals(listOf("M7", "M8"), row.cards.map { it.title })
    }

    @Test
    fun `similar row is retitled once the title is finished`() {
        fun titleOf(progress: Float?) = buildDetailsItems(detailsState(similar = listOf(movie(7)), progress = progress), detailsTexts, false)
            .filterIsInstance<ScreenItem.Header>().single().title
        assertEquals("Similar", titleOf(0.2f))
        assertEquals("Because you watched", titleOf(1f))
    }

    @Test
    fun `question and surprise cards follow the state and themes become pills`() {
        val state = detailsState(
            recommendations = (1..4).map { rich(it) },
            tags = listOf(com.pointlessapps.filman.data.model.TagInfo("Time travel", "1")),
        ).copy(ratePrompt = com.pointlessapps.filman.data.home.HomePrompt(
            com.pointlessapps.filman.data.home.PromptType.DID_YOU_LIKE, "x", movie(100),
        ))
        val items = buildDetailsItems(state, detailsTexts, false)
        val prompts = items.filterIsInstance<ScreenItem.Prompt>()
        assertEquals(listOf("details_did_you_like", "details_surprise"), prompts.map { it.id })
        assertEquals(4, prompts.last().backgroundUrls.size)
        assertEquals(1, items.filterIsInstance<ScreenItem.ChipRow>().single().chips.size)
        val dismissed = buildDetailsItems(state.copy(isSurpriseDismissed = true, ratePrompt = null), detailsTexts, false)
        assertTrue(dismissed.none { it is ScreenItem.Prompt })
    }

    @Test
    fun `cast and crew is one row with group pills and characters`() {
        val actors = listOf(
            com.pointlessapps.filman.data.model.ActorInfo(com.pointlessapps.filman.data.model.ActorRole.ACTOR, "Ann", null, "1", "Neo"),
            com.pointlessapps.filman.data.model.ActorInfo(com.pointlessapps.filman.data.model.ActorRole.ACTOR, "Bob", "photo", "2", null),
            com.pointlessapps.filman.data.model.ActorInfo(com.pointlessapps.filman.data.model.ActorRole.WRITER, "Wes", null, "3"),
            com.pointlessapps.filman.data.model.ActorInfo(com.pointlessapps.filman.data.model.ActorRole.DIRECTOR, "Dan", null, "4"),
        )
        val state = detailsState().let {
            it.copy(mediaDetails = it.mediaDetails?.copy(actors = actors))
        }
        val row = buildDetailsItems(state, detailsTexts, false).filterIsInstance<ScreenItem.ActorsRow>().single()
        assertEquals("Cast & crew 4", row.title)
        assertEquals(listOf("Dan", "Wes", "Ann", "Bob"), row.cards.map { it.title })
        assertEquals(listOf("Director", "Writer", "Cast", null), row.cards.map { it.badge })
        assertEquals(listOf("Director", "Writer", "Neo", null), row.cards.map { it.subtitle })
    }

    @Test
    fun `followed releases sit between new episodes and the watchlist`() {
        val input = homeInput().copy(
            newEpisodes = listOf(movie(1)),
            watchlist = listOf(movie(2)),
            followedReleases = listOf(
                FollowedRelease(movie(3), emptyList(), ReleaseStatus.IN_CINEMAS, "2026-06-01"),
                FollowedRelease(movie(4), emptyList(), ReleaseStatus.UPCOMING, "2026-07-01"),
            ),
        )
        val texts = homeTexts.copy(releaseBadge = { it.status.name }, releaseCredits = { "With Ann" })
        val rows = buildHomeItems(input, texts).filterIsInstance<ScreenItem.Row>()
        val index = rows.indexOfFirst { it.key == "followed_releases" }
        assertEquals(movie(1), rows[index - 1].cards.first().payload)
        val cards = rows[index].cards
        assertEquals(listOf(CardSource.FOLLOWED_RELEASE, CardSource.FOLLOWED_UPCOMING), cards.map { it.source })
        assertEquals(listOf("IN_CINEMAS", "UPCOMING"), cards.map { it.releaseBadge })
        assertEquals("With Ann", cards.first().badge)
        assertEquals(movie(2), rows[index + 1].cards.first().payload)
    }
}
