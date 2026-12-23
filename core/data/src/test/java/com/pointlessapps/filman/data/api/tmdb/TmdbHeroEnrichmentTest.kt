package com.pointlessapps.filman.data.api.tmdb

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TmdbHeroEnrichmentTest {
    private fun parse(json: String) =
        Json.parseToJsonElement(json).jsonObject
            .toHeroEnrichment(isTvShow = false, languageCode = "pl", country = "PL")

    @Test
    fun `parses trailer and billed cast with popularity`() {
        val result = parse(
            """
            {
              "videos": {"results": [
                {"site": "YouTube", "key": "abc", "type": "Trailer", "iso_639_1": "pl"}
              ]},
              "credits": {"cast": [
                {"name": "Lead", "character": "Hero", "profile_path": "/a.jpg", "popularity": 88.5},
                {"name": "Extra", "character": "", "popularity": 1.0},
                {"name": " ", "popularity": 5.0}
              ]}
            }
            """.trimIndent(),
        )

        assertEquals("https://www.youtube.com/watch?v=abc", result.trailerUrl)
        assertEquals(2, result.cast.size)
        assertEquals("Lead", result.cast[0].name)
        assertEquals("Hero", result.cast[0].character)
        assertEquals(TmdbApiClient.PROFILE_BASE_URL + "/a.jpg", result.cast[0].photoUrl)
        assertEquals(88.5, result.cast[0].popularity, 0.0)
        assertNull(result.cast[1].character)
        assertNull(result.cast[1].photoUrl)
    }

    @Test
    fun `parses genres, length and seasons`() {
        val movie = parse("""{"genres": [{"id": 18, "name": "Dramat"}], "runtime": 117}""")
        assertEquals(listOf("Dramat"), movie.genres)
        assertEquals(117, movie.runtimeMinutes)
        assertNull(movie.seasonsCount)

        val series = parse("""{"runtime": 0, "number_of_seasons": 3}""")
        assertNull(series.runtimeMinutes)
        assertEquals(3, series.seasonsCount)
    }

    @Test
    fun `missing videos and credits give no trailer and no cast`() {
        val result = parse("{}")

        assertNull(result.trailerUrl)
        assertEquals(emptyList<CastMember>(), result.cast)
    }
}
