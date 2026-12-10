package com.pointlessapps.filman.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekTargetTrackerTest {
    @Test
    fun `clears when position reaches the target`() {
        val t = SeekTargetTracker()
        t.onSeek(60_000, now = 0)
        assertFalse(t.onUpdate(10_000, isBuffering = false, isPlaying = true, now = 100))
        assertEquals(60_000L, t.target)
        assertTrue(t.onUpdate(59_000, isBuffering = false, isPlaying = true, now = 200))
        assertNull(t.target)
    }

    @Test
    fun `clears after buffering finishes`() {
        val t = SeekTargetTracker()
        t.onSeek(60_000, now = 0)
        assertFalse(t.onUpdate(10_000, isBuffering = true, isPlaying = true, now = 100))
        assertTrue(t.onUpdate(10_000, isBuffering = false, isPlaying = true, now = 200))
    }

    @Test
    fun `clears when paused`() {
        val t = SeekTargetTracker()
        t.onSeek(60_000, now = 0)
        assertTrue(t.onUpdate(10_000, isBuffering = false, isPlaying = false, now = 100))
        assertNull(t.target)
    }

    @Test
    fun `clears on timeout even when still buffering`() {
        val t = SeekTargetTracker()
        t.onSeek(60_000, now = 0)
        assertFalse(t.onUpdate(10_000, isBuffering = true, isPlaying = true, now = 2_999))
        assertTrue(t.onUpdate(10_000, isBuffering = true, isPlaying = true, now = 3_000))
    }

    @Test
    fun `clears when target was clamped to the end`() {
        val t = SeekTargetTracker()
        t.onSeek(100_000, now = 0)
        assertTrue(t.onUpdate(99_000, isBuffering = false, isPlaying = true, now = 50))
    }

    @Test
    fun `new seek replaces the pending target`() {
        val t = SeekTargetTracker()
        t.onSeek(60_000, now = 0)
        t.onUpdate(10_000, isBuffering = true, isPlaying = true, now = 10)
        t.onSeek(20_000, now = 20)
        assertFalse(t.onUpdate(10_000, isBuffering = false, isPlaying = true, now = 30))
        assertEquals(20_000L, t.target)
    }
}
