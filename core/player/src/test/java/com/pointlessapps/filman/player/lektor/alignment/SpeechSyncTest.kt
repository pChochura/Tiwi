package com.pointlessapps.filman.player.lektor.alignment

import com.pointlessapps.filman.player.lektor.model.SubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** The same cases run in web/test/speechSync.test.js. */
class SpeechSyncTest {
    private val random = Random(7)

    /** Lines of 1-4 s with pauses of 0.5-6 s, as they are spoken in the video. */
    private val spoken = buildList {
        var at = 2_000L
        while (at < 20 * 60_000L) {
            val end = at + random.nextLong(1_000, 4_000)
            add(SubtitleCue(size, at, end, "line"))
            at = end + random.nextLong(500, 6_000)
        }
    }

    private fun SpeechSync.hear(fromMs: Long, toMs: Long) {
        for (ms in fromMs until toMs step 50) {
            val isSpeech = spoken.any { ms in it.startMs..it.endMs }
            add(ms + 25, (if (isSpeech) -25f else -40f) + random.nextFloat() * 12)
        }
    }

    private fun file(offsetMs: Int, scale: Double = 1.0) = spoken.map {
        it.copy(startMs = ((it.startMs - offsetMs) / scale).toLong(), endMs = ((it.endMs - offsetMs) / scale).toLong())
    }

    private fun sync(lines: List<SubtitleCue>, offsetMs: Int = 0, fromMs: Long = 300_000L): SpeechTiming? {
        val sync = SpeechSync()
        sync.hear(fromMs, fromMs + 160_000)
        assertNull("one estimate is not enough", sync.align(lines, offsetMs, 1.0))
        sync.hear(fromMs + 160_000, fromMs + 180_000)
        return sync.align(lines, offsetMs, 1.0)
    }

    @Test
    fun `finds how far the subtitle is off`() {
        for (offset in listOf(700, -1_800, 14_000)) {
            val timing = sync(file(offset))
            assertNotNull("offset $offset", timing)
            assertEquals(offset.toDouble(), timing!!.offsetMs.toDouble(), 100.0)
            assertEquals(1.0, timing.fpsScale, 0.0)
        }
    }

    @Test
    fun `searches around the timing in use`() {
        assertEquals(50_000.0, sync(file(50_000), offsetMs = 45_000)!!.offsetMs.toDouble(), 100.0)
    }

    @Test
    fun `recognizes a subtitle made for another frame rate`() {
        val timing = sync(file(300, 25 / 23.976))!!
        assertEquals(25 / 23.976, timing.fpsScale, 1e-9)
        assertEquals(300.0, timing.offsetMs.toDouble(), 150.0)
    }

    @Test
    fun `stays silent before enough sound, for a foreign subtitle and for silence`() {
        val early = SpeechSync().apply { hear(0, 100_000) }
        assertNull(early.align(spoken, 0, 1.0))

        val foreign = Random(99).let { other ->
            List(200) { SubtitleCue(it, it * 6_000L + other.nextLong(3_000), it * 6_000L + 3_000 + other.nextLong(2_000), "x") }
        }
        assertNull(sync(foreign))

        val silent = SpeechSync()
        for (ms in 0L until 200_000L step 50) silent.add(ms, -70f)
        assertNull(silent.align(spoken, 0, 1.0))
    }

    @Test
    fun `needs new sound for the second estimate`() {
        val sync = SpeechSync().apply { hear(300_000, 460_000) }
        val lines = file(700)
        assertNull(sync.align(lines, 0, 1.0))
        assertNull(sync.align(lines, 0, 1.0))
        sync.hear(460_000, 480_000)
        assertEquals(700.0, sync.align(lines, 0, 1.0)!!.offsetMs.toDouble(), 100.0)
    }
}
