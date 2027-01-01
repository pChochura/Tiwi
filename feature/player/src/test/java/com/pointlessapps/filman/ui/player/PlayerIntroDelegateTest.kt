package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.data.intro.IntroJsonFetch
import com.pointlessapps.filman.data.intro.IntroMemory
import com.pointlessapps.filman.data.intro.IntroMemoryManager
import com.pointlessapps.filman.data.intro.IntroSegmentAggregator
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.player.lektor.model.SubtitleCue
import com.pointlessapps.filman.player.lektor.model.SubtitleTimeline
import com.pointlessapps.filman.data.intro.DialogueRange
import com.pointlessapps.filman.ui.player.model.IntroSkipUIState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlayerIntroDelegateTest {
    private val duration = 2_700_000L
    private lateinit var previousDispatcher: CoroutineDispatcher

    @Before
    fun setUp() {
        previousDispatcher = PlayerDispatchers.compute
        PlayerDispatchers.compute = Dispatchers.Default
    }

    @After
    fun tearDown() {
        PlayerDispatchers.compute = previousDispatcher
    }

    private val episode = MovieItem(
        url = "show_1396_1_2",
        titlePl = "Show",
        posterUrl = "",
        seriesUrl = "show_1396",
        seasonNumber = 1,
        episodeNumber = 2,
        isTvShow = true,
    )

    private fun baseState(position: Long = 0, item: MovieItem = episode) = PlayerState(
        detailedMedia = DetailedMedia(baseItem = item, tmdbId = 1396, imdbId = "tt0903747"),
        duration = duration,
        currentPositionMs = position,
    )

    private val withProviderIntro: IntroJsonFetch = { url ->
        if (url.contains("theintrodb")) {
            Json.parseToJsonElement("""{"intro":[{"start_ms":60000,"end_ms":120000,"confidence":0.9}]}""")
        } else {
            null
        }
    }
    private val nothingKnown: IntroJsonFetch = { url ->
        if (url.contains("theintrodb")) Json.parseToJsonElement("{}") else null
    }

    private class Harness(
        fetch: IntroJsonFetch,
        val memory: IntroMemoryManager,
        initial: PlayerState,
    ) {
        val state = MutableStateFlow(initial)
        val delegate = PlayerIntroDelegate(
            aggregator = IntroSegmentAggregator(fetch),
            memoryManager = memory,
            timelineProvider = { s ->
                s.timingSubtitleContent?.let { SubtitleTimeline(cues = TIMING_CUES) }
            },
            stateProvider = { state.value },
            updateState = { transform -> state.update { transform(it) } },
        )

        @Volatile
        var ui = IntroSkipUIState()
        var job: Job? = null

        suspend fun start(scope: kotlinx.coroutines.CoroutineScope) {
            job = scope.launch { delegate.observeUiState(state).collect { ui = it } }
        }

        suspend fun await(predicate: (IntroSkipUIState) -> Boolean): IntroSkipUIState {
            withTimeout(5_000) { while (!predicate(ui)) delay(5) }
            return ui
        }

        fun position(ms: Long) = state.update { it.copy(currentPositionMs = ms) }
    }

    private fun harness(
        fetch: IntroJsonFetch,
        memory: IntroMemoryManager = IntroMemoryManager(),
        state: PlayerState = baseState(),
    ) = Harness(fetch, memory, state)

    @Test
    fun `provider segment shows the button inside the segment and skips to its end`() = runBlocking<Unit> {
        val h = harness(withProviderIntro)
        h.start(this)
        h.await { it.skipToMs == 120_000L }
        h.position(30_000)
        delay(50)
        assertFalse(h.ui.isVisible)
        h.position(61_000)
        val shown = h.await { it.isVisible }
        assertEquals(120_000L, shown.skipToMs)
        assertFalse(shown.isLearned)
        h.position(119_000)
        h.await { !it.isVisible }
        h.job?.cancel()
    }

    @Test
    fun `the credits start reaches the screen for the recommendations of the last episode`() = runBlocking<Unit> {
        val h = harness({ url ->
            if (url.contains("theintrodb")) {
                Json.parseToJsonElement("""{"credits":[{"start_ms":2600000,"end_ms":null,"confidence":0.9}]}""")
            } else {
                null
            }
        })
        h.start(this)
        assertEquals(2_600_000L, h.await { it.creditsStartMs != null }.creditsStartMs)
        assertEquals(2_600_000L, h.delegate.creditsStartMs)
        h.job?.cancel()
    }

    @Test
    fun `dismissing hides the button for the episode`() = runBlocking<Unit> {
        val h = harness(withProviderIntro, state = baseState(position = 61_000))
        h.start(this)
        h.await { it.isVisible }
        h.delegate.onDismiss()
        h.await { !it.isVisible }
        assertTrue(h.state.value.isIntroDismissed)
        h.job?.cancel()
    }

    @Test
    fun `skipping hides the button and keeps the memory untouched for provider segments`() = runBlocking<Unit> {
        val memory = IntroMemoryManager()
        val h = harness(withProviderIntro, memory, baseState(position = 61_000))
        h.start(this)
        h.await { it.isVisible }
        h.delegate.onSkip()
        h.await { !it.isVisible }
        h.delegate.onSeekCommitted(fromMs = 61_000, toMs = 120_000)
        assertTrue(memory.memoryFlow.value.isEmpty())
        h.job?.cancel()
    }

    @Test
    fun `movies and trailers get no button`() = runBlocking<Unit> {
        val movie = episode.copy(isTvShow = false, seasonNumber = null, episodeNumber = null)
        val h = harness(withProviderIntro, state = baseState(position = 61_000, item = movie))
        h.start(this)
        delay(100)
        assertFalse(h.ui.isVisible)
        h.job?.cancel()
        val trailer = harness(withProviderIntro, state = baseState(position = 61_000, item = episode.copy(isTrailer = true)))
        trailer.start(this)
        delay(100)
        assertFalse(trailer.ui.isVisible)
        trailer.job?.cancel()
    }

    @Test
    fun `a manual jump is learned when no service knows the episode`() = runBlocking<Unit> {
        val memory = IntroMemoryManager()
        val h = harness(nothingKnown, memory, baseState(position = 100_000))
        h.start(this)
        delay(100)
        h.delegate.onSeekCommitted(fromMs = 100_000, toMs = 160_000)
        val entry = memory.get("show_1396", 1)
        assertNotNull(entry)
        assertEquals(100_000L, entry!!.startMs)
        assertEquals(60_000L, entry.durationMs)
        // Too short to be an intro.
        val other = IntroMemoryManager()
        val h2 = harness(nothingKnown, other, baseState())
        h2.start(this)
        delay(100)
        h2.delegate.onSeekCommitted(fromMs = 100_000, toMs = 110_000)
        assertNull(other.get("show_1396", 1))
        h.job?.cancel()
        h2.job?.cancel()
    }

    @Test
    fun `a jump far from the remembered intro does not overwrite it`() = runBlocking<Unit> {
        val memory = IntroMemoryManager()
        val entry = IntroMemory.createLearnedEntry(100_000, 160_000, now = 1)
        memory.save("show_1396", 1, entry)
        val h = harness(nothingKnown, memory, baseState())
        h.start(this)
        h.await { it.hasLearnedEntry }
        h.delegate.onSeekCommitted(fromMs = 900_000, toMs = 960_000)
        assertEquals(entry, memory.get("show_1396", 1))
        h.delegate.onSeekCommitted(fromMs = 110_000, toMs = 175_000)
        assertEquals(110_000L, memory.get("show_1396", 1)!!.startMs)
        h.job?.cancel()
    }

    @Test
    fun `a jump is not learned when a service has the episode`() = runBlocking<Unit> {
        val memory = IntroMemoryManager()
        val h = harness(withProviderIntro, memory, baseState())
        h.start(this)
        h.await { it.skipToMs == 120_000L }
        h.delegate.onSeekCommitted(fromMs = 300_000, toMs = 360_000)
        assertTrue(memory.memoryFlow.value.isEmpty())
        h.job?.cancel()
    }

    @Test
    fun `a remembered intro is offered shortly before its start without subtitles`() = runBlocking<Unit> {
        val memory = IntroMemoryManager()
        memory.save("show_1396", 1, IntroMemory.createLearnedEntry(100_000, 160_000, now = 1))
        val h = harness(nothingKnown, memory, baseState(position = 80_000))
        h.start(this)
        val learned = h.await { it.hasLearnedEntry }
        assertTrue(learned.isLearned)
        assertFalse(learned.isVisible)
        h.position(90_500)
        val shown = h.await { it.isVisible }
        assertEquals(160_000L, shown.skipToMs)
        h.job?.cancel()
    }

    @Test
    fun `a remembered intro snaps to the gap between spoken lines`() = runBlocking<Unit> {
        val memory = IntroMemoryManager()
        memory.save("show_1396", 1, IntroMemory.createLearnedEntry(100_000, 160_000, now = 1))
        val h = harness(nothingKnown, memory, baseState(position = 90_500).copy(timingSubtitleContent = "x"))
        h.start(this)
        val snapped = h.await { it.hasLearnedEntry && it.skipToMs == 162_500L }
        // Snapped segments appear only a second before the gap starts.
        assertFalse(snapped.isVisible)
        h.position(97_500)
        h.await { it.isVisible }
        h.job?.cancel()
    }

    @Test
    fun `a remembered intro is forgotten after being ignored twice and confirmed when skipped`() = runBlocking<Unit> {
        val memory = IntroMemoryManager()
        memory.save("show_1396", 1, IntroMemory.createLearnedEntry(100_000, 160_000, now = 1))
        memory.save("show_1396", 2, IntroMemory.createLearnedEntry(120_000, 180_000, now = 2))
        val h = harness(nothingKnown, memory, baseState(position = 95_000))
        h.start(this)
        h.await { it.isVisible }
        h.delegate.onDismiss()
        assertEquals(1, memory.get("show_1396", 1)!!.misses)
        h.job?.cancel()

        val again = harness(nothingKnown, memory, baseState(position = 95_000))
        again.start(this)
        again.await { it.isVisible }
        again.delegate.onDismiss()
        assertNull(memory.get("show_1396", 1))
        again.job?.cancel()

        val accepted = IntroMemoryManager()
        accepted.save("show_1396", 1, IntroMemory.createLearnedEntry(100_000, 160_000, now = 1).copy(misses = 1))
        val third = harness(nothingKnown, accepted, baseState(position = 95_000))
        third.start(this)
        third.await { it.isVisible }
        third.delegate.onSkip()
        val confirmed = accepted.get("show_1396", 1)!!
        assertEquals(0, confirmed.misses)
        assertTrue(confirmed.confirmed)
        third.job?.cancel()
    }

    @Test
    fun `dialogue ranges skip music and credit cues and honour offset and scale`() {
        fun cue(i: Int, s: Long, e: Long, text: String) = SubtitleCue(i, s, e, text)
        val timeline = SubtitleTimeline(
            cues = listOf(
                cue(1, 1_000, 3_000, "Hello there, how are you?"),
                cue(2, 4_000, 6_000, "♪♪"),
                cue(3, 7_000, 9_000, "Napisy: Someone"),
                cue(4, 10_000, 12_000, "[music playing]"),
                cue(5, 20_000, 24_000, "<i>Welcome back.</i>"),
            ),
            offsetMs = 500,
            fpsScale = 1.0,
        )
        assertEquals(
            listOf(DialogueRange(1_500, 3_500), DialogueRange(20_500, 24_500)),
            timeline.dialogueRanges(),
        )
        val scaled = timeline.copy(offsetMs = 0, fpsScale = 2.0)
        assertEquals(DialogueRange(2_000, 6_000), scaled.dialogueRanges().first())
    }

    private companion object {
        /** Spoken lines with ~65 s of music from 98 s to 163 s. */
        val TIMING_CUES = listOf(
            SubtitleCue(1, 5_000, 8_000, "Some spoken line here."),
            SubtitleCue(2, 90_000, 98_000, "Another spoken line here."),
            SubtitleCue(3, 163_000, 166_000, "Speech again."),
        )
    }
}
