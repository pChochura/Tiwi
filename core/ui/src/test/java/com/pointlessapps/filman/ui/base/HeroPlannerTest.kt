package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.data.model.MovieItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroPlannerTest {

    private fun item(id: Int, backdrop: Boolean = true) = MovieItem(
        url = "movie_$id",
        titlePl = "Title $id",
        posterUrl = "poster_$id",
        backgroundUrl = if (backdrop) "backdrop_$id" else null,
    )

    private fun items(range: IntRange) = range.map { item(it) }

    @Test
    fun `later screens skip titles featured by earlier ones`() {
        val heroes = planHeroes(
            mapOf(
                HeroScreen.HOME to listOf(items(1..5)),
                HeroScreen.MOVIES to listOf(items(3..9)),
                HeroScreen.KIDS to listOf(items(1..12)),
            ),
        )

        assertEquals(items(1..5), heroes.getValue(HeroScreen.HOME))
        assertEquals(items(6..9), heroes.getValue(HeroScreen.MOVIES))
        assertEquals(items(10..12), heroes.getValue(HeroScreen.KIDS))
    }

    @Test
    fun `sources are interleaved, de-duplicated and capped at ten`() {
        val hero = planHeroes(
            mapOf(HeroScreen.MOVIES to listOf(items(1..8), items(5..20))),
        ).getValue(HeroScreen.MOVIES)

        assertEquals(listOf(1, 5, 2, 6, 3, 7, 4, 8, 9, 10), hero.map { it.url.removePrefix("movie_").toInt() })
        assertEquals(HERO_LIMIT, hero.size)
    }

    @Test
    fun `titles without a backdrop never reach the hero`() {
        val hero = planHeroes(
            mapOf(HeroScreen.TV_SHOWS to listOf(listOf(item(1, backdrop = false), item(2)))),
        ).getValue(HeroScreen.TV_SHOWS)

        assertEquals(listOf(item(2)), hero)
        assertTrue(hero.none { it.backgroundUrl == null })
    }
}
