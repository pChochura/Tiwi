package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.AlignmentOutcome
import com.pointlessapps.filman.data.api.AlignmentTelemetry
import com.pointlessapps.filman.data.api.ReferenceResult
import com.pointlessapps.filman.data.api.RawSubtitleLoadResult
import com.pointlessapps.filman.data.api.SubtitleRepository
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TvShowSourceSettings
import com.pointlessapps.filman.player.lektor.alignment.SpeechTiming
import com.pointlessapps.filman.ui.core.TextValue
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlayerSubtitleAlignmentRetryTest {
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nCze\u015b\u0107\n"
    private val repository = mockk<SubtitleRepository>(relaxed = true)
    private val effects = mutableListOf<PlayerEffect>()
    private val attempts = mutableListOf<Pair<String, Map<String, String?>>>()
    private var state = PlayerState(
        videoUrl = "http://cdn.test/a/b.mp4?wsSecret=abc",
        selectedSubtitleUrl = "http://sub.test/pl.srt",
        rawSubtitleContent = srt,
        detailedMedia = DetailedMedia(
            baseItem = MovieItem(url = "m", titlePl = "x", titleEn = "X", posterUrl = ""),
            tmdbId = 1,
        ),
    )

    private var settings = TvShowSourceSettings()

    private val telemetry = object : AlignmentTelemetry {
        override fun breadcrumb(step: String, data: Map<String, String?>) = Unit
        override fun captureAttempt(outcome: String, data: Map<String, String?>) {
            attempts += outcome to data
        }

        override fun captureError(throwable: Throwable, data: Map<String, String?>) = Unit
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun delegate() = PlayerSubtitleDelegate(
        subtitleRepository = repository,
        stateProvider = { state },
        updateState = { transform -> state = transform(state) },
        sendEffect = { effects += it },
        updateTvShowSettings = { transform -> settings = transform(settings) },
        refreshOverlayMenu = {},
        launchWork = { _, onError, block ->
            scope.launch {
                try {
                    block()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onError?.invoke(e)
                }
            } as Job
        },
    )

    @Before
    fun setUp() {
        AlignmentTelemetry.instance = telemetry
        coEvery { repository.fetchRawSubtitleContent(any(), any(), any()) } returns
                RawSubtitleLoadResult.Success(srt)
    }

    @After
    fun tearDown() {
        AlignmentTelemetry.instance = AlignmentTelemetry.NoOp
    }

    private fun toastRes() = effects.filterIsInstance<PlayerEffect.ShowToast>()
        .map { (it.message as TextValue.StringResource).resId }

    @Test
    fun `search error on manual run shows network toast and reports attempt`() = runBlocking {
        coEvery { repository.findReferenceSubtitleForAlignment(any(), any(), any(), any(), any(), any(), any(), any()) } returns
                ReferenceResult.Error("search", java.io.IOException("t"))

        delegate().autoAlignCurrentSubtitles(silent = false)

        assertEquals(listOf(R.string.player_subtitle_alignment_search_failed), toastRes())
        assertEquals(AlignmentOutcome.SEARCH_ERROR, attempts.single().first)
        assertEquals("manual", attempts.single().second["trigger"])
        assertFalse(state.isAligningSubtitles)
    }

    @Test
    fun `silent search error shows nothing but is still reported`() = runBlocking {
        coEvery { repository.findReferenceSubtitleForAlignment(any(), any(), any(), any(), any(), any(), any(), any()) } returns
                ReferenceResult.Error("download", java.io.IOException("t"))

        delegate().autoAlignCurrentSubtitles(silent = true)

        assertTrue(effects.isEmpty())
        assertEquals(AlignmentOutcome.SEARCH_ERROR, attempts.single().first)
        assertEquals("auto", attempts.single().second["trigger"])
    }

    @Test
    fun `not found reports no reference with low confidence toast`() = runBlocking {
        coEvery { repository.findReferenceSubtitleForAlignment(any(), any(), any(), any(), any(), any(), any(), any()) } returns
                ReferenceResult.NotFound

        delegate().autoAlignCurrentSubtitles(silent = false)

        assertEquals(listOf(R.string.player_subtitle_alignment_low_confidence), toastRes())
        assertEquals(AlignmentOutcome.NO_REFERENCE, attempts.single().first)
    }

    @Test
    fun `retry clears reference cache and searches again`() = runBlocking {
        coEvery { repository.findReferenceSubtitleForAlignment(any(), any(), any(), any(), any(), any(), any(), any()) } returns
                ReferenceResult.NotFound
        val delegate = delegate()

        delegate.retryAlignment()
        delegate.retryAlignment()

        verify(exactly = 2) { repository.clearReferenceCache() }
        coVerify(exactly = 2) {
            repository.findReferenceSubtitleForAlignment(any(), any(), any(), any(), any(), any(), any(), any())
        }
        assertEquals(2, attempts.size)
    }

    private val url get() = state.selectedSubtitleUrl!!

    @Test
    fun `timing heard in the video is used and then kept over a reference subtitle`() = runBlocking {
        val delegate = delegate()

        delegate.onSpeechTimingFound(url, SpeechTiming(700, 1.0))
        assertEquals(700, state.subtitleOffsetMs)

        delegate.retryAlignment()
        assertEquals(700, state.subtitleOffsetMs)
        verify(exactly = 0) { repository.clearReferenceCache() }
    }

    @Test
    fun `unnoticeable corrections and results for another subtitle change nothing`() {
        state = state.copy(subtitleOffsetMs = 600)
        val delegate = delegate()

        delegate.onSpeechTimingFound(url, SpeechTiming(700, 1.0))
        delegate.onSpeechTimingFound("http://sub.test/other.srt", SpeechTiming(5_000, 1.0))

        assertEquals(600, state.subtitleOffsetMs)
    }

    @Test
    fun `timing set by hand stays until auto align is pressed`() {
        val delegate = delegate()

        delegate.setSubtitleOffset(2_000)
        delegate.onSpeechTimingFound(url, SpeechTiming(700, 25.0 / 23.976))
        assertEquals(2_000, state.subtitleOffsetMs)

        delegate.retryAlignment()
        assertEquals(700, state.subtitleOffsetMs)
        assertEquals(25.0 / 23.976, state.subtitleFpsScale, 1e-9)
    }

    @Test
    fun `only a shift picked by hand is saved for the show`() {
        val delegate = delegate()

        delegate.onSpeechTimingFound(url, SpeechTiming(700, 1.0))
        assertEquals(0, settings.manualSubtitleOffsetMs)

        delegate.adjustSubtitleOffset(500)
        assertEquals(1_200, settings.manualSubtitleOffsetMs)
    }

    @Test
    fun `retry is ignored while aligning`() = runBlocking {
        state = state.copy(isAligningSubtitles = true)

        delegate().retryAlignment()

        verify(exactly = 0) { repository.clearReferenceCache() }
        assertTrue(attempts.isEmpty())
    }
}
