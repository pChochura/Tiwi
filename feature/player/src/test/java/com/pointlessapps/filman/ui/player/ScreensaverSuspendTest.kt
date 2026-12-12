package com.pointlessapps.filman.ui.player

import androidx.media3.common.Player
import com.pointlessapps.filman.ui.player.ScreensaverSuspend.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreensaverSuspendTest {
    private fun decide(visible: Boolean, suspended: Boolean, state: Int = Player.STATE_READY, playing: Boolean = false) =
        ScreensaverSuspend.decide(visible, suspended, state, playing)

    @Test
    fun `a paused player is stopped when the screensaver shows`() {
        assertEquals(Action.STOP, decide(visible = true, suspended = false))
        assertEquals(Action.STOP, decide(visible = true, suspended = false, state = Player.STATE_BUFFERING))
    }

    @Test
    fun `a playing player is left alone`() {
        assertEquals(Action.NONE, decide(visible = true, suspended = false, playing = true))
    }

    @Test
    fun `an idle or ended player is not stopped and so never resumed`() {
        assertEquals(Action.NONE, decide(visible = true, suspended = false, state = Player.STATE_IDLE))
        assertEquals(Action.NONE, decide(visible = true, suspended = false, state = Player.STATE_ENDED))
    }

    @Test
    fun `it stays stopped while the screensaver shows`() {
        assertEquals(Action.NONE, decide(visible = true, suspended = true, state = Player.STATE_IDLE))
    }

    @Test
    fun `it resumes when the screensaver closes`() {
        assertEquals(Action.RESUME, decide(visible = false, suspended = true, state = Player.STATE_IDLE))
    }

    @Test
    fun `nothing happens without a screensaver`() {
        assertEquals(Action.NONE, decide(visible = false, suspended = false))
    }
}
