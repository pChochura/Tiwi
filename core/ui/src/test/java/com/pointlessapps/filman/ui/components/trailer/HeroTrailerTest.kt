package com.pointlessapps.filman.ui.components.trailer

import com.pointlessapps.filman.ui.components.trailer.HeroTrailerState.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroTrailerTest {
    private fun run(vararg events: HeroTrailerEvent) =
        events.fold(HeroTrailerState()) { state, event -> HeroTrailer.reduce(state, event) }

    @Test
    fun `waits until the hero is idle`() {
        val state = HeroTrailerState()

        assertEquals(Phase.Waiting, state.phase)
        assertFalse(state.isActive)
        assertFalse(state.chromeHidden)
    }

    @Test
    fun `idle hero starts the trailer with only the title shown`() {
        val state = run(HeroTrailerEvent.Idle)

        assertEquals(Phase.Playing, state.phase)
        assertTrue(state.chromeHidden)
    }

    @Test
    fun `a key press shows the hero while the trailer keeps playing`() {
        val state = run(HeroTrailerEvent.Idle, HeroTrailerEvent.KeyPressed)

        assertEquals(Phase.Playing, state.phase)
        assertFalse(state.chromeHidden)
    }

    @Test
    fun `the next idle period hides the hero again`() {
        val state = run(HeroTrailerEvent.Idle, HeroTrailerEvent.KeyPressed, HeroTrailerEvent.Idle)

        assertTrue(state.chromeHidden)
    }

    @Test
    fun `leaving the hero pauses and the next idle period resumes`() {
        val paused = run(HeroTrailerEvent.Idle, HeroTrailerEvent.FocusLost)
        assertEquals(Phase.Paused, paused.phase)
        assertTrue(paused.isActive)
        assertFalse(paused.chromeHidden)

        val resumed = HeroTrailer.reduce(paused, HeroTrailerEvent.Idle)
        assertEquals(Phase.Playing, resumed.phase)
        assertTrue(resumed.chromeHidden)
    }

    @Test
    fun `leaving the hero before the trailer started keeps waiting`() {
        assertEquals(Phase.Waiting, run(HeroTrailerEvent.FocusLost).phase)
    }

    @Test
    fun `an ended trailer does not start again`() {
        val state = run(HeroTrailerEvent.Idle, HeroTrailerEvent.Ended, HeroTrailerEvent.Idle)

        assertEquals(Phase.Finished, state.phase)
        assertFalse(state.isActive)
        assertFalse(state.chromeHidden)
    }
}
