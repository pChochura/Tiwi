package com.pointlessapps.filman.data.home

import com.pointlessapps.filman.data.home.HomeSectionPlanner.MAX_INLINE_PROMPTS
import com.pointlessapps.filman.data.home.HomeSectionPlanner.MAX_PINNED_IMPORTANT
import com.pointlessapps.filman.data.local.PromptEntry
import com.pointlessapps.filman.data.local.PromptState
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.rows.createRng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSectionPlannerTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    private fun movie(id: Int, genres: List<Int> = emptyList(), votes: Int? = 1000) = MovieItem(
        url = "movie_$id",
        titlePl = "Movie $id",
        posterUrl = "poster_$id",
        genreIds = genres,
        voteCount = votes,
    )

    private fun watched(id: Int, daysAgo: Int) = ProgressItem.Watched(
        url = "movie_$id",
        parentUrl = "movie_$id",
        posterUrl = "poster_$id",
        titlePl = "Movie $id",
        timestamp = now - daysAgo * day,
    )

    private fun inProgress(id: Int, pct: Float, daysAgo: Int) = ProgressItem.InProgress(
        progressPercentage = pct,
        url = "movie_$id",
        parentUrl = "movie_$id",
        progressMs = 600_000L,
        posterUrl = "poster_$id",
        titlePl = "Movie $id",
        timestamp = now - daysAgo * day,
    )

    private fun plan(
        progress: List<ProgressItem> = emptyList(),
        favorites: List<MovieItem> = emptyList(),
        watchlist: List<MovieItem> = emptyList(),
        disliked: Set<String> = emptySet(),
        state: PromptState = PromptState(),
        candidates: List<MovieItem> = emptyList(),
        seed: Long = 7,
    ) = HomeSectionPlanner.planHomePrompts(
        now, progress, favorites, watchlist, disliked, state, candidates, createRng(seed, "prompts"),
    )

    @Test
    fun `did you like lists recently finished movies newest first`() {
        val result = HomeSectionPlanner.planDidYouLike(
            now, listOf(watched(1, 10), watched(2, 1), watched(3, 30)), emptyList(), emptySet(), PromptState(),
        )
        assertEquals(listOf("movie_2", "movie_1"), result.map { it.movie?.url })
        assertEquals(1, result[0].daysAgo)
    }

    @Test
    fun `did you like skips favorites, disliked and answered titles`() {
        val state = PromptState(entries = listOf(PromptEntry("did_you_like", "movie_3", now + day)))
        val result = HomeSectionPlanner.planDidYouLike(
            now,
            listOf(watched(1, 1), watched(2, 1), watched(3, 1), watched(4, 1)),
            listOf(movie(1)),
            setOf("movie_2"),
            state,
        )
        assertEquals(listOf("movie_4"), result.map { it.movie?.url })
    }

    @Test
    fun `a series counts only after its last episode`() {
        fun episode(hasNext: Boolean) = ProgressItem.Watched(
            url = "show_9_1_2",
            parentUrl = "show_9",
            titlePl = "Ep",
            seriesTitle = "Show",
            season = 1,
            episode = 2,
            hasNextEpisode = hasNext,
            timestamp = now - day,
        )
        assertTrue(
            HomeSectionPlanner.planDidYouLike(now, listOf(episode(true)), emptyList(), emptySet(), PromptState()).isEmpty(),
        )
        val result = HomeSectionPlanner.planDidYouLike(now, listOf(episode(false)), emptyList(), emptySet(), PromptState())
        assertEquals(1, result.size)
        assertEquals("show_9", result[0].movie?.url)
        assertEquals("Show", result[0].movie?.titlePl)
        assertTrue(result[0].movie?.isTvShow == true)
    }

    @Test
    fun `finish started respects progress and idle windows`() {
        val result = HomeSectionPlanner.planFinishStarted(
            now,
            listOf(
                inProgress(1, 0.4f, 5),
                inProgress(2, 0.4f, 1),
                inProgress(3, 0.95f, 5),
                inProgress(4, 0.5f, 400),
                inProgress(5, 0.5f, 4),
            ),
            emptySet(),
            PromptState(),
        )
        assertEquals(listOf("movie_5", "movie_1"), result.map { it.movie?.url })
        assertEquals(40, result[1].percent)
    }

    @Test
    fun `finish started skips disliked and snoozed titles`() {
        val state = PromptState(entries = listOf(PromptEntry("finish_started", "movie_2", now + day)))
        val result = HomeSectionPlanner.planFinishStarted(
            now,
            listOf(inProgress(1, 0.4f, 5), inProgress(2, 0.4f, 5), inProgress(3, 0.4f, 5)),
            setOf("movie_1"),
            state,
        )
        assertEquals(listOf("movie_3"), result.map { it.movie?.url })
    }

    @Test
    fun `one important card below the hero, Surprise me moves after the inline questions`() {
        val result = plan(
            progress = listOf(watched(1, 1), watched(2, 2), inProgress(3, 0.4f, 5)),
            candidates = (500 until 520).map { movie(it) },
        )
        assertEquals(MAX_PINNED_IMPORTANT, result.pinned.size)
        assertEquals(PromptType.DID_YOU_LIKE, result.pinned.single().type)
        val questions = result.inline.filter { it.type != PromptType.SURPRISE }
        assertEquals(MAX_INLINE_PROMPTS, questions.size)
        val surprise = result.inline.last()
        assertEquals(PromptType.SURPRISE, surprise.type)
        assertEquals(HomeSectionPlanner.inlineSlots(MAX_INLINE_PROMPTS + 1), result.inline.map { it.afterRow })
    }

    @Test
    fun `Surprise me takes the slot below the hero once every important card is answered`() {
        val state = PromptState(entries = listOf(PromptEntry("did_you_like", "movie_1", now + day)))
        val result = plan(progress = listOf(watched(1, 1)), state = state, candidates = (600 until 610).map { movie(it) })
        assertEquals(listOf(PromptType.SURPRISE), result.pinned.map { it.type })
        assertTrue(result.inline.none { it.type == PromptType.SURPRISE })
    }

    @Test
    fun `Surprise me is available with an empty library`() {
        val result = plan()
        assertEquals(listOf(PromptType.SURPRISE), result.pinned.map { it.type })
        assertTrue(result.inline.isEmpty())
    }

    @Test
    fun `inline cards are capped, spaced and never seen or disliked`() {
        val candidates = (100 until 130).map { movie(it) }
        val result = plan(
            progress = listOf(inProgress(100, 0.5f, 1)),
            favorites = listOf(movie(101)),
            disliked = setOf("movie_102"),
            candidates = candidates,
        )
        assertEquals(MAX_INLINE_PROMPTS, result.inline.size)
        assertEquals(HomeSectionPlanner.inlineSlots(MAX_INLINE_PROMPTS), result.inline.map { it.afterRow })
        val urls = result.inline.map { it.movie?.url }
        assertEquals(urls.size, urls.toSet().size)
        listOf("movie_100", "movie_101", "movie_102").forEach { assertFalse(it in urls) }
        assertTrue(result.inline.all { it.type == PromptType.WHAT_THINK })
    }

    @Test
    fun `dismissing a what do you think card replaces only that card, in its place`() {
        val candidates = (700 until 730).map { movie(it) }
        val first = plan(candidates = candidates)
        val dismissed = first.inline[1]
        val second = HomeSectionPlanner.planHomePrompts(
            now, emptyList(), emptyList(), emptyList(), setOf(dismissed.movie!!.url), PromptState(),
            candidates, createRng(7, "prompts"), previous = first,
        )
        assertEquals(first.inline.size, second.inline.size)
        assertEquals(first.inline.map { it.afterRow }, second.inline.map { it.afterRow })
        first.inline.indices.filter { it != 1 }.forEach { assertEquals(first.inline[it].id, second.inline[it].id) }
        assertTrue(second.inline[1].id != dismissed.id)
        assertEquals(PromptType.WHAT_THINK, second.inline[1].type)
    }

    @Test
    fun `overflow important cards alternate with what do you think`() {
        val result = plan(
            progress = listOf(watched(1, 1), watched(2, 2), watched(3, 3), inProgress(4, 0.4f, 5)),
            candidates = (200 until 210).map { movie(it) },
        )
        assertEquals(1, result.pinned.size)
        assertEquals(MAX_INLINE_PROMPTS + 1, result.inline.size)
        val types = result.inline.map { it.type }
        assertEquals(PromptType.DID_YOU_LIKE, types[0])
        assertEquals(PromptType.WHAT_THINK, types[1])
        assertEquals(PromptType.DID_YOU_LIKE, types[2])
        assertEquals(PromptType.FINISH_STARTED, types[3])
        assertEquals(PromptType.SURPRISE, types.last())
        for (i in 1 until types.size) assertTrue(types[i] != types[i - 1])
    }

    @Test
    fun `inline cards lean towards the favorite genres`() {
        val horror = (300 until 310).map { movie(it, listOf(27)) }
        val other = (400 until 410).map { movie(it, listOf(35)) }
        var horrorPicks = 0
        var total = 0
        for (seed in 1L..40L) {
            val result = plan(
                favorites = listOf(movie(1, listOf(27))),
                candidates = horror + other,
                seed = seed,
            )
            result.inline.forEach {
                total += 1
                if (27 in (it.movie?.genreIds ?: emptyList())) horrorPicks += 1
            }
        }
        assertTrue("share ${horrorPicks.toDouble() / total}", horrorPicks.toDouble() / total > 0.6)
    }

    @Test
    fun `top genres weigh favorites above the watchlist`() {
        val genres = HomeSectionPlanner.topGenreIds(
            listOf(movie(1, listOf(27, 53))),
            listOf(movie(2, listOf(35)), movie(3, listOf(35)), movie(4, listOf(35))),
        )
        assertEquals(listOf(35, 27, 53), genres)
    }

    @Test
    fun `surprise skips seen, disliked and unpopular titles`() {
        val pool = listOf(movie(1), movie(2), movie(3, votes = 10), movie(4))
        for (seed in 1L..20L) {
            val pick = HomeSectionPlanner.pickSurprise(
                pool, listOf(movie(1)), emptyList(), emptyList(), setOf("movie_2"), createRng(seed, "s"),
            )
            assertEquals("movie_4", pick?.url)
        }
    }

    @Test
    fun `surprise is null without usable titles and varies with the seed`() {
        assertNull(
            HomeSectionPlanner.pickSurprise(emptyList(), emptyList(), emptyList(), emptyList(), emptySet(), createRng(1, "s")),
        )
        val pool = (500 until 550).map { movie(it) }
        val picks = (1L..30L).map {
            HomeSectionPlanner.pickSurprise(pool, emptyList(), emptyList(), emptyList(), emptySet(), createRng(it, "s"))?.url
        }.toSet()
        assertTrue(picks.size > 5)
        assertNotNull(picks.firstOrNull())
    }

    @Test
    fun `surprise mostly picks from the top genres`() {
        val liked = (600 until 620).map { movie(it, listOf(27)) }
        val other = (700 until 720).map { movie(it, listOf(35)) }
        val runs = 300
        val likedPicks = (1..runs).count {
            val pick = HomeSectionPlanner.pickSurprise(
                liked + other, listOf(movie(1, listOf(27))), emptyList(), emptyList(), emptySet(), createRng(it.toLong(), "mix"),
            )
            27 in (pick?.genreIds ?: emptyList())
        }
        val share = likedPicks.toDouble() / runs
        assertTrue("share $share", share > 0.6 && share < 0.85)
    }

    @Test
    fun `prompt state knows what is snoozed`() {
        val state = PromptState(
            entries = listOf(
                PromptEntry("did_you_like", "movie_1", now + day),
                PromptEntry("finish_started", "movie_2", now - day),
            ),
        )
        assertTrue(state.isSnoozed("did_you_like", "movie_1", now))
        assertFalse(state.isSnoozed("finish_started", "movie_2", now))
        assertFalse(state.isSnoozed("did_you_like", "movie_9", now))
    }
}
