package com.pointlessapps.filman.ui.screensaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SlidePlannerTest {

    private fun sequence(
        castEligible: Boolean,
        seed: Int,
        posterAvailable: Boolean = true,
        size: Int = 500,
    ): List<SlideLayout> {
        val random = Random(seed)
        val result = mutableListOf<SlideLayout>()
        var previous: SlideLayout? = null
        repeat(size) {
            val next = SlidePlanner.choose(previous, castEligible, random, posterAvailable)
            result += next
            previous = next
        }
        return result
    }

    @Test
    fun `never repeats the previous layout`() {
        val layouts = sequence(castEligible = true, seed = 1)

        assertTrue(layouts.zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun `cast spotlight only for eligible titles`() {
        val layouts = sequence(castEligible = false, seed = 2)

        assertFalse(SlideLayout.CastSpotlight in layouts)
        assertTrue(SlideLayout.PosterShowcase in layouts)
    }

    @Test
    fun `no poster showcase without a poster`() {
        val layouts = sequence(castEligible = true, seed = 3, posterAvailable = false)

        assertFalse(SlideLayout.PosterShowcase in layouts)
        assertTrue(SlideLayout.CastSpotlight in layouts)
    }

    @Test
    fun `falls back to the backdrop when nothing else is allowed`() {
        val layout = SlidePlanner.choose(
            previous = SlideLayout.Backdrop,
            castEligible = false,
            random = Random(4),
            posterAvailable = false,
        )

        assertEquals(SlideLayout.Backdrop, layout)
    }

    @Test
    fun `is deterministic for a seed`() {
        assertEquals(sequence(castEligible = true, seed = 5), sequence(castEligible = true, seed = 5))
    }

    @Test
    fun `uses every layout over time`() {
        val layouts = sequence(castEligible = true, seed = 6).toSet()

        assertEquals(SlideLayout.entries.toSet(), layouts)
    }
}
