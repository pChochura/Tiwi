package com.pointlessapps.filman.data.intro

import com.pointlessapps.filman.data.local.ProgressManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mirrors web/test/watchCompletion.test.js. */
class WatchCompletionTest {
    private val duration = 2_700_000L
    private val lastDialogueEnd = 2_450_000L

    private fun verdict(
        position: Long,
        credits: Long? = null,
        dialogue: Long? = null,
    ) = WatchCompletion.resolvePlaybackFinished(position, duration, credits, dialogue)

    @Test
    fun `with service credits, finished starts 30 s before them`() {
        assertEquals(PlaybackVerdict(false, FinishBasis.CREDITS), verdict(2_560_000, credits = 2_600_000))
        assertEquals(PlaybackVerdict(true, FinishBasis.CREDITS), verdict(2_570_000, credits = 2_600_000))
    }

    @Test
    fun `a pause past 95 percent is not finished when the credits start later`() {
        assertEquals(false, verdict(2_600_000, credits = 2_680_000)!!.finished)
    }

    @Test
    fun `credits well before the last spoken line are not trusted`() {
        val v = verdict(2_000_000, credits = 1_900_000, dialogue = lastDialogueEnd)!!
        assertEquals(FinishBasis.DIALOGUE, v.basis)
        assertEquals(false, v.finished)
    }

    @Test
    fun `without credits the last spoken line decides, then the percentage`() {
        assertEquals(false, verdict(2_410_000, dialogue = lastDialogueEnd)!!.finished)
        val at = verdict(2_425_000, dialogue = lastDialogueEnd)!!
        assertTrue(at.finished)
        assertEquals(FinishBasis.DIALOGUE, at.basis)
        assertEquals(false, verdict(2_500_000)!!.finished)
        val plain = verdict(2_570_000)!!
        assertTrue(plain.finished)
        assertEquals(FinishBasis.PERCENTAGE, plain.basis)
    }

    @Test
    fun `the end of the video always counts and an unknown runtime gives no verdict`() {
        assertEquals(PlaybackVerdict(true, FinishBasis.END), verdict(2_690_000, credits = 2_699_000))
        assertNull(WatchCompletion.resolvePlaybackFinished(100, 0))
    }

    @Test
    fun `an unfinished save past 95 percent is capped below the threshold`() {
        val threshold = ProgressManager.MARK_AS_WATCHED_PROGRESS_THRESHOLD
        val capped = ProgressManager.progressShare(2_600_000, duration, 0f, finished = false)
        assertTrue(capped < threshold)
        assertEquals(threshold - 0.01f, capped, 0f)
        // below the threshold nothing changes, null keeps the legacy percentage
        assertEquals(0.5f, ProgressManager.progressShare(1_350_000, duration, 0f, finished = false), 0.0001f)
        assertEquals(2_600_000f / duration, ProgressManager.progressShare(2_600_000, duration, 0f, null), 0.0001f)
        // unknown runtime reuses the stored share
        assertEquals(0.4f, ProgressManager.progressShare(1_000, 0, 0.4f, finished = false), 0f)
    }
}
