package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.api.tmdb.CastMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastSpotlightTest {
    private fun member(name: String, popularity: Double = 1.0, photo: String? = "https://x/$name.jpg") =
        CastMember(name = name, character = "as $name", photoUrl = photo, popularity = popularity)

    private fun cast(lead: Double) = SpotlightCast(
        actors = listOf(SpotlightActor("A", null, "p"), SpotlightActor("B", null, "p")),
        leadPopularity = lead,
    )

    @Test
    fun `keeps billing order and caps the number of actors`() {
        val result = CastSpotlight.from((1..6).map { member("A$it") })!!

        assertEquals(listOf("A1", "A2"), result.actors.map { it.name })
        assertEquals("as A1", result.actors.first().role)
    }

    @Test
    fun `skips actors without a photo`() {
        val result = CastSpotlight.from(
            listOf(member("A1", photo = null), member("A2"), member("A3")),
        )!!

        assertEquals(listOf("A2", "A3"), result.actors.map { it.name })
    }

    @Test
    fun `needs at least two actors with photos`() {
        assertNull(CastSpotlight.from(listOf(member("A1"), member("A2", photo = ""))))
        assertNull(CastSpotlight.from(emptyList()))
    }

    @Test
    fun `lead popularity is the most popular shown actor`() {
        val result = CastSpotlight.from(listOf(member("A1", 3.0), member("A2", 9.0), member("A3", 50.0)))!!

        assertEquals(9.0, result.leadPopularity, 0.0)
    }

    @Test
    fun `a popular actor outside the billing window does not count`() {
        val result = CastSpotlight.from((1..8).map { member("A$it") } + member("Cameo", 500.0))!!

        assertEquals(1.0, result.leadPopularity, 0.0)
    }

    @Test
    fun `popular cast is always trending`() {
        val popular = cast(CastSpotlight.TRENDING_POPULARITY)

        assertTrue(CastSpotlight.isTrending(popular, listOf(popular, cast(100.0), cast(200.0))))
    }

    @Test
    fun `top third of the loaded casts is trending`() {
        val all = listOf(cast(9.0), cast(6.0), cast(3.0), cast(2.0), cast(1.0), cast(0.5))

        assertTrue(CastSpotlight.isTrending(all[0], all))
        assertTrue(CastSpotlight.isTrending(all[1], all))
        assertFalse(CastSpotlight.isTrending(all[2], all))
    }

    @Test
    fun `the only loaded cast is trending, an unknown one is not`() {
        val only = cast(2.0)

        assertTrue(CastSpotlight.isTrending(only, listOf(only)))
        assertFalse(CastSpotlight.isTrending(cast(0.0), listOf(cast(0.0))))
    }
}
