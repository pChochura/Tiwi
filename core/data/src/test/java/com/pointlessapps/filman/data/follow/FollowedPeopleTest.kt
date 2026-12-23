package com.pointlessapps.filman.data.follow

import com.pointlessapps.filman.data.api.dto.ActorDetail
import com.pointlessapps.filman.data.api.dto.MediaSummary
import com.pointlessapps.filman.data.api.tmdb.parseReleaseInfo
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ReleaseInfo
import com.pointlessapps.filman.data.model.ReleaseStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class FollowedPeopleTest {

    private val today = "2026-06-15"

    private fun person(id: String, updatedAt: Long = 1L, followed: Boolean = true) =
        FollowedPerson(id = id, name = "P$id", followed = followed, updatedAt = updatedAt)

    private fun title(id: Int, date: String, role: ActorRole = ActorRole.ACTOR, homeDate: String? = date): PersonRelease {
        val movie = mockk<MovieItem> { every { url } returns "movie_$id" }
        return PersonRelease(movie, role, ReleaseInfo(date, homeDate))
    }

    @Test
    fun `release status follows the cinema and home dates`() {
        fun status(release: String?, home: String? = null) = ReleaseInfo(release, home).status(today)
        assertEquals(ReleaseStatus.IN_CINEMAS, status("2026-06-01"))
        assertEquals(ReleaseStatus.AVAILABLE, status("2026-06-01", "2026-06-10"))
        assertEquals(ReleaseStatus.AVAILABLE, status("2026-01-01"))
        assertEquals(ReleaseStatus.IN_CINEMAS, status("2026-01-01", "2026-07-01"))
        assertEquals(ReleaseStatus.UPCOMING, status("2026-07-01"))
        assertEquals(ReleaseStatus.AVAILABLE, status(null))
    }

    @Test
    fun `release dates take the first cinema and home day, not the premiere`() {
        val json = """{"release_date":"2026-01-01","release_dates":{"results":[
            {"release_dates":[{"type":1,"release_date":"2026-01-01T00:00:00.000Z"},{"type":3,"release_date":"2026-03-05T00:00:00.000Z"}]},
            {"release_dates":[{"type":3,"release_date":"2026-03-01T00:00:00.000Z"},{"type":4,"release_date":"2026-05-01T00:00:00.000Z"}]}
        ]}}"""
        assertEquals(
            ReleaseInfo("2026-03-01", "2026-05-01"),
            Json.parseToJsonElement(json).jsonObject.parseReleaseInfo(),
        )
    }

    @Test
    fun `candidates are near today, have a poster and are no talk show visits`() {
        fun credit(id: Int, date: String = "2026-06-01", poster: String? = "/p", genres: List<Int> = emptyList(), character: String? = null) =
            mockk<MediaSummary>(relaxed = true) {
                every { this@mockk.id } returns id
                every { mediaType } returns "MOVIE"
                every { releaseDate } returns date
                every { posterPath } returns poster
                every { genreIds } returns genres
                every { this@mockk.character } returns character
            }
        val detail = mockk<ActorDetail> {
            every { castCredits } returns listOf(
                credit(1),
                credit(2, date = "2020-01-01"),
                credit(3, poster = null),
                credit(4, genres = listOf(10767)),
                credit(5, character = "Self - Guest"),
                credit(7),
            )
            every { directorCredits } returns listOf(credit(7))
            every { writerCredits } returns emptyList()
        }
        assertEquals(
            setOf(1 to ActorRole.ACTOR, 7 to ActorRole.DIRECTOR),
            detail.releaseCandidates(today).map { (title, role) -> title.id to role }.toSet(),
        )
    }

    @Test
    fun `row lists released titles newest first, then upcoming ones, once each`() {
        val row = mergeReleases(
            people = listOf(person("1"), person("2")),
            titles = mapOf(
                "1" to listOf(title(1, "2026-05-01"), title(2, "2026-06-10"), title(3, "2026-09-01"), title(4, "2026-01-01")),
                "2" to listOf(title(2, "2026-06-10", ActorRole.DIRECTOR), title(5, "2026-07-01"), title(6, "2027-06-01")),
            ),
            today = today,
        )
        assertEquals(listOf("movie_2", "movie_1", "movie_5", "movie_3"), row.map { it.movie.url })
        assertEquals(listOf(ActorRole.ACTOR, ActorRole.DIRECTOR), row.first().people.map { it.role })
    }

    @Test
    fun `only fresh home releases after the follow day are announced, once`() {
        val followedAt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse("2026-06-05")!!.time
        val people = listOf(person("1", updatedAt = followedAt))
        val row = mergeReleases(
            people,
            mapOf(
                "1" to listOf(
                    title(1, "2026-06-04"),
                    title(2, "2026-06-10"),
                    title(3, "2026-06-11", homeDate = null),
                    title(4, "2026-06-12"),
                    title(5, "2026-07-01"),
                ),
            ),
            today,
        )
        assertEquals(listOf("movie_2"), row.notifiable(people, setOf("movie_4"), today).map { it.movie.url })
    }

    @Test
    fun `follows of two devices are merged and the newer record wins`() {
        val local = FollowedPeopleState(listOf(person("1", 10), person("2", 10)))
        val merged = local.merge(
            listOf(person("1", 20, followed = false), person("2", 5, followed = false), person("3", 20), person("x", 20)),
        )
        assertEquals(listOf("3", "2"), merged.followed.map { it.id })
        assertEquals(3, merged.people.size)
    }

    @Test
    fun `following again after an unfollow is newer even when the clock went back`() {
        val state = FollowedPeopleState(listOf(person("1", 100, followed = false))).with(person("1"), now = 50)
        assertEquals(101L, state.followed.single().updatedAt)
    }
}
