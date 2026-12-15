package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonUIState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerNextEpisodeDelegateTest {

    private val duration = 2_700_000L

    /** Last spoken line ends at 41:40 (2_500_000 ms). */
    private val timingSrt = """
        1
        00:00:10,000 --> 00:00:15,000
        Hello there, how are you?

        2
        00:41:30,000 --> 00:41:40,000
        This is the end of our adventure.
    """.trimIndent()

    /** Last spoken line ends at 40:00 (2_400_000 ms). */
    private val shorterSrt = """
        1
        00:00:10,000 --> 00:00:15,000
        Hello there, how are you?

        2
        00:39:50,000 --> 00:40:00,000
        This is the end of our adventure.
    """.trimIndent()

    private fun uiState(state: PlayerState, creditsStartMs: Long? = null): NextEpisodeButtonUIState {
        val settings = mockk<SettingsManager>()
        every { settings.initialAppearanceTypeFlow } returns MutableStateFlow(NextEpisodeAppearance.SHOW)
        every { settings.initialAppearanceOffsetFlow } returns MutableStateFlow(2L)
        every { settings.secondaryAppearanceTypeFlow } returns
                MutableStateFlow(NextEpisodeAppearance.SHOW_WITH_TIMER)
        every { settings.secondaryAppearanceOffsetFlow } returns MutableStateFlow(15L)
        every { settings.secondaryTimerAmountFlow } returns MutableStateFlow(10L)
        every { settings.autoPlayNextFlow } returns MutableStateFlow(true)
        val delegate = PlayerNextEpisodeDelegate(
            settingsManager = settings,
            videoUrlResolver = mockk<VideoUrlResolver>(relaxed = true),
            stateProvider = { state },
            launchPrefetch = { _, _ -> mockk(relaxed = true) },
            creditsStartProvider = { creditsStartMs },
        )
        return runBlocking { delegate.observeUiState(MutableStateFlow(state)).first() }
    }

    private fun state(
        position: Long,
        raw: String? = null,
        timing: String? = null,
        offsetMs: Int = 0,
    ) = PlayerState(
        duration = duration,
        currentPositionMs = position,
        rawSubtitleContent = raw,
        timingSubtitleContent = timing,
        subtitleOffsetMs = offsetMs,
    )

    @Test
    fun `timing-only subtitle shows the button 2s after the last spoken line`() {
        assertFalse(uiState(state(2_501_999, timing = timingSrt)).isVisible)

        val atThreshold = uiState(state(2_502_000, timing = timingSrt))
        assertTrue(atThreshold.isVisible)
        assertFalse(atThreshold.isSecondaryPhase)
    }

    @Test
    fun `timing-only subtitle starts the countdown 15s after the last spoken line`() {
        val before = uiState(state(2_514_999, timing = timingSrt))
        assertFalse(before.isSecondaryPhase)
        assertFalse(before.isTimerRunning)

        val after = uiState(state(2_515_000, timing = timingSrt))
        assertTrue(after.isVisible)
        assertTrue(after.isSecondaryPhase)
        assertTrue(after.isTimerRunning)
        assertEquals(10_000L, after.timerDurationMs)
    }

    @Test
    fun `without any subtitle the old fallback is used`() {
        assertFalse(uiState(state(2_503_000)).isVisible)
        assertFalse(uiState(state(2_609_999)).isVisible)
        assertTrue(uiState(state(2_610_000)).isVisible)
    }

    @Test
    fun `selected subtitle takes priority over timing-only subtitle`() {
        // Only the selected track (last line 40:00) reaches its threshold at this position.
        assertFalse(uiState(state(2_405_000, timing = timingSrt)).isVisible)
        assertTrue(uiState(state(2_405_000, raw = shorterSrt, timing = timingSrt)).isVisible)
        assertFalse(uiState(state(2_405_000, raw = timingSrt, timing = shorterSrt)).isVisible)
    }

    @Test
    fun `timing-only subtitle ignores the subtitle offset`() {
        assertTrue(uiState(state(2_502_000, timing = timingSrt, offsetMs = 5_000)).isVisible)
        assertFalse(uiState(state(2_502_000, raw = timingSrt, offsetMs = 5_000)).isVisible)
    }

    /** Last spoken line ends at 2_570_000 ms. */
    private val lateDialogueSrt = """
        1
        00:00:10,000 --> 00:00:15,000
        First spoken line.

        2
        00:42:40,000 --> 00:42:50,000
        Last spoken line.
    """.trimIndent()

    @Test
    fun `service credits start the initial phase right there and the secondary one later`() {
        val credits = 2_580_000L
        // The button appears 5 s before the credits start.
        assertFalse(uiState(state(2_574_999, timing = lateDialogueSrt), credits).isVisible)

        val initial = uiState(state(2_575_000, timing = lateDialogueSrt), credits)
        assertTrue(initial.isVisible)
        assertFalse(initial.isSecondaryPhase)

        // Secondary delay 15 s minus initial delay 2 s = 13 s after the credits start.
        assertFalse(uiState(state(2_587_999, timing = lateDialogueSrt), credits).isSecondaryPhase)
        assertTrue(uiState(state(2_588_000, timing = lateDialogueSrt), credits).isSecondaryPhase)
    }

    @Test
    fun `service credits ignore the spoken dialogue suppression`() {
        // 2_565_000 is inside the last spoken line; the credits start earlier.
        val withCredits = uiState(state(2_565_000, timing = lateDialogueSrt), 2_560_000L)
        assertTrue(withCredits.isVisible)
        assertFalse(uiState(state(2_565_000, timing = lateDialogueSrt)).isVisible)
    }

    @Test
    fun `credits far before the last spoken line fall back to the dialogue logic`() {
        assertFalse(uiState(state(2_450_000, timing = lateDialogueSrt), 2_400_000L).isVisible)
        assertFalse(uiState(state(2_571_000, timing = lateDialogueSrt), null).isVisible)
        assertTrue(uiState(state(2_573_000, timing = lateDialogueSrt), null).isVisible)
    }

    @Test
    fun `credits without any subtitle are used and credits at the very end are ignored`() {
        assertTrue(uiState(state(2_500_000), 2_500_000L).isVisible)
        assertFalse(uiState(state(2_450_000), 2_500_000L).isVisible)
        // Too close to the end: the 90 s fallback applies (2_610_000).
        assertFalse(uiState(state(2_600_000), 2_699_500L).isVisible)
        assertTrue(uiState(state(2_610_000), 2_699_500L).isVisible)
    }
}
