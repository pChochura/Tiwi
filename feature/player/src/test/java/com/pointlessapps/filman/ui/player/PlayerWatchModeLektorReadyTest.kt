package com.pointlessapps.filman.ui.player

import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerWatchModeLektorReadyTest {
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nCze\u015b\u0107\n"
    private val effects = mutableListOf<PlayerEffect>()
    private var state = PlayerState(
        videoUrl = "http://cdn.test/a.mp4",
        isPlaying = true,
        isLektorEnabled = true,
        rawSubtitleContent = srt,
    )

    private fun TestScope.delegate() = PlayerWatchModeDelegate(
        stateProvider = { state },
        updateState = { transform -> state = transform(state) },
        sendEffect = { effects += it },
        sourceDelegate = mockk(relaxed = true),
        launchWork = { context, _, block -> launch(context) { block() } },
    )

    @Test
    fun `enabling the voice-over holds playback until a cue is ready`() = runTest {
        val delegate = delegate()

        delegate.holdForLektor()
        runCurrent()
        advanceTimeBy(1_000)
        assertTrue(state.isSwitchingWatchMode)
        assertFalse(state.isPlaying)

        state = state.copy(isLektorReady = true)
        advanceTimeBy(300)
        runCurrent()

        assertFalse(state.isSwitchingWatchMode)
        assertTrue(state.isPlaying)
    }

    @Test
    fun `playback stays paused when the user had paused before enabling the voice-over`() = runTest {
        state = state.copy(isPlaying = false)
        val delegate = delegate()

        delegate.holdForLektor()
        runCurrent()
        state = state.copy(isLektorReady = true)
        advanceTimeBy(300)
        runCurrent()

        assertFalse(state.isSwitchingWatchMode)
        assertFalse(state.isPlaying)
    }

    @Test
    fun `a play request during the hold is applied once the voice-over is ready`() = runTest {
        state = state.copy(isPlaying = false)
        val delegate = delegate()

        delegate.holdForLektor()
        runCurrent()
        delegate.deferPlayback(true)
        state = state.copy(isLektorReady = true)
        advanceTimeBy(300)
        runCurrent()

        assertTrue(state.isPlaying)
    }

    @Test
    fun `without subtitle text the hold does not wait for a voice-over that cannot start`() = runTest {
        state = state.copy(rawSubtitleContent = null)
        val delegate = delegate()

        delegate.holdForLektor()
        advanceTimeBy(300)
        runCurrent()

        assertFalse(state.isSwitchingWatchMode)
        assertTrue(state.isPlaying)
    }

    @Test
    fun `a voice-over that never becomes ready times out, resumes and tells the user`() = runTest {
        val delegate = delegate()

        delegate.holdForLektor()
        advanceTimeBy(21_000)
        runCurrent()

        assertFalse(state.isSwitchingWatchMode)
        assertTrue(state.isPlaying)
        assertEquals(1, effects.filterIsInstance<PlayerEffect.ShowToast>().size)
    }

    @Test
    fun `turning the voice-over off while holding releases playback`() = runTest {
        val delegate = delegate()

        delegate.holdForLektor()
        runCurrent()
        state = state.copy(isLektorEnabled = false)
        advanceTimeBy(300)
        runCurrent()

        assertFalse(state.isSwitchingWatchMode)
        assertTrue(state.isPlaying)
    }

    @Test
    fun `a running model download keeps the hold alive past the timeout`() = runTest {
        state = state.copy(lektorModelDownloadProgress = 0.4f)
        val delegate = delegate()

        delegate.holdForLektor()
        advanceTimeBy(60_000)
        runCurrent()
        assertTrue(state.isSwitchingWatchMode)
        assertEquals(0, effects.filterIsInstance<PlayerEffect.ShowToast>().size)

        state = state.copy(lektorModelDownloadProgress = null, isLektorReady = true)
        advanceTimeBy(300)
        runCurrent()

        assertFalse(state.isSwitchingWatchMode)
        assertTrue(state.isPlaying)
    }
}
