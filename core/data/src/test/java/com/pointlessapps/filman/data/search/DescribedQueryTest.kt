package com.pointlessapps.filman.data.search

import com.pointlessapps.filman.data.model.DiscoverSort
import com.pointlessapps.filman.data.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DescribedQueryTest {
    private val today = "2026-12-23"

    @Test
    fun `a Polish description becomes a genre and a theme`() {
        val query = DescribedQuery.parse("Świąteczna komedia")

        assertEquals(listOf(35), query.genreIds)
        assertEquals(listOf(listOf(207317)), query.themes)
        assertEquals("", query.unknown)
        val (movies, tv) = query.feeds(today)
        assertEquals("35" to "207317", movies.params.withGenres to movies.params.withKeywords)
        assertEquals(MediaType.TV, tv.mediaType)
    }

    @Test
    fun `country, type, order and decade are understood`() {
        val query = DescribedQuery.parse("najlepsze polskie seriale kryminalne z lat 90-tych")

        assertEquals("PL", query.country)
        assertEquals(DiscoverSort.RATING, query.sort)
        assertEquals("", query.unknown)
        val feed = query.feeds(today).single()
        assertEquals(MediaType.TV, feed.mediaType)
        assertEquals("80", feed.params.withGenres)
        assertEquals("1990-01-01" to "1999-12-31", feed.params.dateGte to feed.params.dateLte)
        assertEquals(1980, DescribedQuery.parse("80s horror movies").fromYear)
    }

    @Test
    fun `the longest phrase wins`() {
        assertEquals(listOf(listOf(12565)), DescribedQuery.parse("psychological thriller").themes)
        assertEquals(listOf(listOf(1956)), DescribedQuery.parse("film o II wojnie światowej").themes)
        assertEquals(listOf(878), DescribedQuery.parse("fantastyka naukowa").genreIds)
    }

    @Test
    fun `several themes must all match`() {
        val feed = DescribedQuery.parse("filmy o zombie i psach").feeds(today).single()
        assertEquals("12377,15162", feed.params.withKeywords)
        assertEquals("12377|186565", DescribedQuery.parse("filmy o zombie").feeds(today).single().params.withKeywords)
    }

    @Test
    fun `genres series do not have are looked up as keywords`() {
        val tv = DescribedQuery.parse("horror").feeds(today).last()
        assertEquals(null to "315058", tv.params.withGenres to tv.params.withKeywords)
    }

    @Test
    fun `titles are not descriptions`() {
        assertEquals("kevin sam domu", DescribedQuery.parse("Kevin sam w domu").unknown)
        assertEquals("carol", DescribedQuery.parse("A Christmas Carol").unknown)
        listOf("1917", "The Best Movies", "").forEach { assertFalse(it, DescribedQuery.parse(it).isDescriptive) }
        assertTrue(DescribedQuery.parse("Polskie filmy").isDescriptive)
    }
}
