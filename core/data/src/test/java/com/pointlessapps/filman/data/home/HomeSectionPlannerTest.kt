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
        assertTrue(result.pinned.single().type in setOf(PromptType.DID_YOU_LIKE, PromptType.FINISH_STARTED))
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
    fun `the trailer feed card follows the first row and can be dismissed`() {
        val planned = plan(candidates = (100 until 130).map { movie(it) })
        val result = planned.withDiscover()

        assertEquals(PromptType.DISCOVER, result.inline.first().type)
        assertEquals(0, result.inline.first().afterRow)
        assertTrue(planned.inline.none { it.afterRow == 0 })
        assertEquals(planned, result.withoutDismissed(setOf(result.inline.first().scopedSpotKey(PromptScope.HOME))))
    }

    @Test
    fun `Surprise me is available with an empty library`() {
        val result = plan()
        assertEquals(listOf(PromptType.SURPRISE), result.pinned.map { it.type })
        assertEquals(listOf(PromptType.MOOD), result.inline.map { it.type })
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
        assertTrue(result.inline.all { it.type == PromptType.WHAT_THINK || it.type == PromptType.MOOD })
        val urls = result.inline.mapNotNull { it.movie?.url }
        assertEquals(urls.size, urls.toSet().size)
        listOf("movie_100", "movie_101", "movie_102").forEach { assertFalse(it in urls) }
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
    fun `inline types are spread out, never two of one type in a row`() {
        for (seed in 1L..30L) {
            val result = plan(
                progress = listOf(watched(1, 1), watched(2, 2), watched(3, 3), watched(5, 4), inProgress(4, 0.4f, 5)),
                candidates = (200 until 210).map { movie(it) },
                seed = seed,
            )
            assertEquals(MAX_INLINE_PROMPTS + 1, result.inline.size)
            val types = (result.pinned + result.inline).map { it.type }
            assertTrue(PromptType.WHAT_THINK in types)
            assertTrue(PromptType.FINISH_STARTED in types)
            assertEquals(PromptType.SURPRISE, types.last())
            for (i in 1 until types.size) assertTrue(types[i] != types[i - 1])
        }
    }

    @Test
    fun `different visits ask different questions`() {
        val progress = (1..6).map { watched(it, it) }
        val candidates = (800 until 840).map { movie(it) }
        val plans = (1L..10L).map { plan(progress = progress, candidates = candidates, seed = it) }
        assertTrue(plans.map { it.pinned.single().id }.toSet().size > 1)
        assertTrue(plans.map { p -> p.inline.map { it.id } }.toSet().size > 1)
    }

    @Test
    fun `titles from the previous visit are drawn less often`() {
        val progress = (1..4).map { watched(it, 1) }
        val shown = setOf("movie_1")
        var repeats = 0
        for (seed in 1L..200L) {
            val result = HomeSectionPlanner.planHomePrompts(
                now, progress, emptyList(), emptyList(), emptySet(), PromptState(), emptyList(),
                createRng(seed, "prompts"), shownBefore = shown,
            )
            if (result.pinned.single().movie?.url == "movie_1") repeats++
        }
        // Without the penalty movie_1 would lead about a quarter of the time.
        assertTrue(repeats < 30)
    }

    @Test
    fun `a dismissed title gets no card of any type, but is not disliked`() {
        val state = PromptState(
            entries = listOf(
                PromptEntry(HomeSectionPlanner.DISMISSED_KEY, "movie_1", now + day),
                PromptEntry(HomeSectionPlanner.DISMISSED_KEY, "movie_4", now + day),
                PromptEntry(HomeSectionPlanner.DISMISSED_KEY, "movie_900", now + day),
            ),
        )
        val result = plan(
            progress = listOf(watched(1, 1), inProgress(4, 0.4f, 5)),
            state = state,
            candidates = listOf(movie(900)) + (901 until 910).map { movie(it) },
        )
        val urls = (result.pinned + result.inline).mapNotNull { it.movie?.url }
        listOf("movie_1", "movie_4", "movie_900").forEach { assertFalse(it in urls) }
        assertEquals(listOf(PromptType.SURPRISE), result.pinned.map { it.type })
    }

    @Test
    fun `many finished titles still leave room for what do you think`() {
        val result = plan(
            progress = (1..8).map { watched(it, it) },
            candidates = (200 until 210).map { movie(it) },
        )
        val questions = result.inline.filter { it.type != PromptType.SURPRISE }
        assertTrue(questions.count { it.type == PromptType.WHAT_THINK } >= 1)
        assertTrue(questions.count { it.type == PromptType.DID_YOU_LIKE } >= 1)
        assertTrue(questions.map { it.type }.zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun `a series still being watched is not asked about`() {
        fun episode(ep: Int, daysAgo: Int, done: Boolean) = if (done) {
            ProgressItem.Watched(
                url = "show_9_1_$ep", parentUrl = "show_9", titlePl = "Ep $ep", seriesTitle = "Show",
                season = 1, episode = ep, hasNextEpisode = false, timestamp = now - daysAgo * day,
            )
        } else {
            ProgressItem.InProgress(
                progressPercentage = 0.3f, url = "show_9_1_$ep", parentUrl = "show_9", progressMs = 1_000_000L,
                titlePl = "Ep $ep", seriesTitle = "Show", season = 1, episode = ep, timestamp = now - daysAgo * day,
            )
        }
        val progress = listOf(episode(2, 1, done = false), episode(1, 3, done = true))
        assertTrue(HomeSectionPlanner.planDidYouLike(now, progress, emptyList(), emptySet(), PromptState()).isEmpty())
    }

    @Test
    fun `a finished series is shown as the whole series`() {
        val finale = ProgressItem.Watched(
            url = "show_9_2_10", parentUrl = "show_9", posterUrl = "episode_still", titlePl = "Finale",
            seriesTitle = null, season = 2, episode = 10, hasNextEpisode = false, timestamp = now - day,
        )
        val series = MovieItem(
            url = "show_9", titlePl = "The Show", posterUrl = "show_poster", backgroundUrl = "show_backdrop",
            isTvShow = true, year = 2020,
        )
        val result = HomeSectionPlanner.planDidYouLike(
            now, listOf(finale), emptyList(), emptySet(), PromptState(), known = listOf(series),
        )
        val subject = result.single().movie!!
        assertEquals("show_9", subject.url)
        assertEquals("The Show", subject.titlePl)
        assertEquals("show_backdrop", subject.backgroundUrl)
        assertTrue(subject.isTvShow)
    }

    @Test
    fun `dismissed spots stay empty`() {
        val result = plan(
            progress = listOf(watched(1, 1)),
            candidates = (200 until 210).map { movie(it) },
        )
        val filtered = result.withoutDismissed(setOf(result.pinned.single().scopedSpotKey(PromptScope.HOME), result.inline[0].scopedSpotKey(PromptScope.HOME)))
        assertTrue(filtered.pinned.isEmpty())
        assertEquals(result.inline.drop(1), filtered.inline)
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

    private fun series(id: Int, season: Int, episode: Int, daysAgo: Int, hasNext: Boolean = false) = ProgressItem.Watched(
        url = "show_${id}_${season}_$episode",
        parentUrl = "show_$id",
        posterUrl = "poster_$id",
        titlePl = "Episode",
        seriesTitle = "Show $id",
        season = season,
        episode = episode,
        hasNextEpisode = hasNext,
        timestamp = now - daysAgo * day,
    )

    private fun show(id: Int, genres: List<Int> = emptyList()) = movie(id, genres).copy(
        url = "show_$id", titlePl = "Show $id", isTvShow = true,
    )

    @Test
    fun `rewatch suggests old titles that match what the user liked`() {
        val result = HomeSectionPlanner.planRewatch(
            now = now,
            progress = listOf(watched(1, 200), watched(2, 200), watched(3, 10), watched(4, 200)),
            favorites = listOf(movie(9, listOf(878)), movie(4)),
            dislikedKeys = emptySet(),
            promptState = PromptState(),
            known = listOf(movie(1, listOf(878)), movie(2, listOf(35)), movie(3, listOf(878))),
        )
        // 1 shares a genre with a favorite, 4 is a favorite itself; 2 matches nothing and 3 is recent.
        assertEquals(setOf("movie_1", "movie_4"), result.map { it.movie?.url }.toSet())
        assertEquals("Movie 9", result.first { it.movie?.url == "movie_1" }.relatedTitle)
        assertEquals("movie_4", result.first().movie?.url)
    }

    @Test
    fun `rewatch skips answered and disliked titles`() {
        val state = PromptState(entries = listOf(PromptEntry("rewatch", "movie_1", now + day)))
        val result = HomeSectionPlanner.planRewatch(
            now, listOf(watched(1, 200), watched(2, 200)), listOf(movie(1), movie(2)), setOf("movie_2"), state,
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `similar picks unseen titles that share genres with a favorite`() {
        val candidates = listOf(movie(10, listOf(878, 12)), movie(11, listOf(35)), movie(12, listOf(878, 12)), movie(1, listOf(878, 12)))
        val result = HomeSectionPlanner.planSimilar(
            now = now,
            candidates = candidates,
            favorites = listOf(movie(1, listOf(878, 12))),
            watchlist = emptyList(),
            progress = emptyList(),
            dislikedKeys = emptySet(),
            promptState = PromptState(),
            rng = createRng(1, "similar"),
            count = 5,
        )
        assertEquals(setOf("movie_10", "movie_12"), result.map { it.movie?.url }.toSet())
        assertTrue(result.all { it.relatedTitle == "Movie 1" })
    }

    @Test
    fun `new season needs an earlier season watched and this one not started`() {
        val episodes = listOf(
            show(1).copy(url = "show_1_3_1", seriesUrl = "show_1", titlePl = "Show 1 - Episode"),
            show(2).copy(url = "show_2_2_1", seriesUrl = "show_2"),
            show(3).copy(url = "show_3_2_5", seriesUrl = "show_3"),
            show(4).copy(url = "show_4_2_1", seriesUrl = "show_4"),
        )
        val progress = listOf(
            series(1, 2, 8, 5), series(2, 1, 8, 5), series(2, 2, 3, 1), series(3, 1, 8, 5),
        )
        val result = HomeSectionPlanner.planNewSeason(now, episodes, progress, emptySet(), PromptState())
        // 1: watched season 2, season 3 is out. 2: already in season 2. 3: not a first episode. 4: never watched.
        assertEquals(listOf("show_1"), result.map { it.movie?.url })
        assertEquals(3, result.single().season)
        assertEquals("show_1_3_1", result.single().episodeUrl)
        assertEquals("Show 1", result.single().movie?.titlePl)
    }

    @Test
    fun `rate asks about titles finished after the did you like window`() {
        val result = HomeSectionPlanner.planRate(
            now, listOf(watched(1, 5), watched(2, 30), watched(3, 100)), emptyList(), emptySet(), PromptState(),
        )
        assertEquals(listOf("movie_2"), result.map { it.movie?.url })
        val answered = PromptState(entries = listOf(PromptEntry("did_you_like", "movie_2", now + day)))
        assertTrue(HomeSectionPlanner.planRate(now, listOf(watched(2, 30)), emptyList(), emptySet(), answered).isEmpty())
    }

    @Test
    fun `watchlist nudge skips started titles`() {
        val result = HomeSectionPlanner.planWatchlistNudge(
            now, listOf(movie(1), movie(2), movie(3)), emptyList(), listOf(inProgress(2, 0.3f, 2)), setOf("movie_3"),
            PromptState(), createRng(1, "nudge"), count = 5,
        )
        assertEquals(listOf("movie_1"), result.map { it.movie?.url })
    }

    @Test
    fun `scopes only ask about their kind of title`() {
        val progress = listOf(watched(1, 2), series(2, 1, 8, 2))
        val known = listOf(movie(1), show(2).copy(url = "show_2"))
        fun types(scope: PromptScope) = HomeSectionPlanner.planHomePrompts(
            now, progress, emptyList(), emptyList(), emptySet(), PromptState(), known, createRng(3, "scope"), scope = scope,
        ).let { (it.pinned + it.inline).mapNotNull { p -> p.movie?.url } }
        assertTrue("movie_1" in types(PromptScope.MOVIES))
        assertFalse(types(PromptScope.MOVIES).any { it.startsWith("show_") })
        assertTrue(types(PromptScope.TV_SHOWS).any { it.startsWith("show_") })
        assertFalse("movie_1" in types(PromptScope.TV_SHOWS))
    }

    @Test
    fun `kids only gets children's titles from the library`() {
        val progress = listOf(watched(1, 2), watched(2, 2))
        val known = listOf(movie(1, listOf(16)), movie(2, listOf(27)))
        val plan = HomeSectionPlanner.planHomePrompts(
            now, progress, emptyList(), emptyList(), emptySet(), PromptState(), known, createRng(3, "kids"), scope = PromptScope.KIDS,
        )
        val urls = (plan.pinned + plan.inline).mapNotNull { it.movie?.url }
        assertTrue("movie_1" in urls)
        assertFalse("movie_2" in urls)
    }

    @Test
    fun `tabs have fewer inline cards and always keep Surprise me`() {
        val candidates = (300 until 330).map { movie(it) } + (400 until 430).map { show(it) }
        PromptScope.entries.filter { it != PromptScope.HOME }.forEach { scope ->
            val plan = HomeSectionPlanner.planHomePrompts(
                now, emptyList(), emptyList(), emptyList(), emptySet(), PromptState(), candidates, createRng(5, scope.key), scope = scope,
            )
            assertEquals(listOf(PromptType.SURPRISE), plan.pinned.map { it.type })
            assertEquals(scope.maxInline, plan.inline.size)
            assertEquals(scope.inlineSlots(scope.maxInline), plan.inline.map { it.afterRow })
        }
    }

    @Test
    fun `answering one card keeps the others in place`() {
        val candidates = (300 until 340).map { movie(it, listOf(35)) }
        val favorites = listOf(movie(1, listOf(35)))
        val first = HomeSectionPlanner.planHomePrompts(
            now, emptyList(), favorites, emptyList(), emptySet(), PromptState(), candidates, createRng(8, "stable"),
        )
        val answered = first.inline.first { it.movie != null }
        val state = PromptState(entries = listOf(PromptEntry(answered.type.key, answered.movie?.url.orEmpty(), now + day)))
        val second = HomeSectionPlanner.planHomePrompts(
            now, emptyList(), favorites, emptyList(), emptySet(), state, candidates, createRng(8, "stable"), previous = first,
        )
        assertEquals(first.inline.map { it.afterRow }, second.inline.map { it.afterRow })
        assertFalse(second.inline.any { it.movie?.url == answered.movie?.url })
    }

    @Test
    fun `the mood card shows three different moods that change between visits`() {
        fun moods(seed: Long, scope: PromptScope = PromptScope.HOME) = HomeSectionPlanner.planHomePrompts(
            now, emptyList(), emptyList(), emptyList(), emptySet(), PromptState(), emptyList(), createRng(seed, "mood"), scope = scope,
        ).inline.single { it.type == PromptType.MOOD }.moods
        (1L..20L).forEach { seed ->
            val picked = moods(seed)
            assertEquals(3, picked.size)
            assertEquals(3, picked.toSet().size)
        }
        assertTrue((1L..20L).map { moods(it) }.toSet().size > 5)
        (1L..20L).forEach { seed -> assertTrue(moods(seed, PromptScope.KIDS).all { it.kidsFriendly }) }
    }
}
