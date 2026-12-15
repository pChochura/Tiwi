package com.pointlessapps.filman.data.intro

import com.pointlessapps.filman.data.intro.IntroParsers.isConfirmedNoIntro
import com.pointlessapps.filman.data.intro.IntroParsers.isValidCreditsRange
import com.pointlessapps.filman.data.intro.IntroParsers.isValidIntroRange
import com.pointlessapps.filman.data.intro.IntroParsers.parseIntroDb
import com.pointlessapps.filman.data.intro.IntroParsers.parseSkipDb
import com.pointlessapps.filman.data.intro.IntroParsers.parseTheIntroDb
import com.pointlessapps.filman.data.intro.IntroParsers.selectIntroSegment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

private const val EPISODE_MS = 2_820_000L

private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

class IntroParsersTest {
    @Test
    fun `TheIntroDB arrays, null starts and zero confidence`() {
        val out = parseTheIntroDb(
            json(
                """{"intro":[
                {"start_ms":null,"end_ms":90000,"confidence":0.85},
                {"start_ms":100000,"end_ms":160000,"confidence":0},
                {"start_ms":200000,"end_ms":null}]}""",
            ),
            EPISODE_MS,
        )
        assertEquals(1, out.size)
        assertEquals(0L, out[0].startMs)
        assertEquals(90_000L, out[0].endMs)
        assertEquals(1, out[0].tier)
    }

    @Test
    fun `weak TheIntroDB confidence ranks in the last tier`() {
        val out = parseTheIntroDb(
            json("""{"intro":[{"start_ms":1000,"end_ms":61000,"confidence":0.3}]}"""),
            EPISODE_MS,
        )
        assertEquals(4, out[0].tier)
    }

    @Test
    fun `TheIntroDB release group far from the playing duration is rejected`() {
        val body = json("""{"group_duration_ms":2400000,"intro":[{"start_ms":1000,"end_ms":61000}]}""")
        assertTrue(parseTheIntroDb(body, EPISODE_MS).isEmpty())
        assertEquals(1, parseTheIntroDb(body, 2_410_000).size)
        assertEquals(1, parseTheIntroDb(body, 0).size)
    }

    @Test
    fun `IntroDB parses the segment and reads the no_intro flag`() {
        val body = json("""{"intro":{"start_ms":2500,"end_ms":58000,"confidence":0.92},"no_intro":false}""")
        assertEquals(2, parseIntroDb(body, EPISODE_MS)[0].tier)
        assertTrue(parseIntroDb(json("""{"intro":null,"no_intro":true}""")).isEmpty())
        assertTrue(isConfirmedNoIntro(json("""{"no_intro":true}""")))
        assertFalse(isConfirmedNoIntro(json("""{"no_intro":false}""")))
    }

    @Test
    fun `IntroDB accepts second based bounds`() {
        val out = parseIntroDb(json("""{"intro":{"start_sec":3,"end_sec":63.5}}"""), EPISODE_MS)
        assertEquals(3_000L, out[0].startMs)
        assertEquals(63_500L, out[0].endMs)
    }

    @Test
    fun `SkipDB accepts only exact or shifted matches with confidence of at least 0_8`() {
        fun seg(match: String, confidence: Double) = json(
            """{"segments":{"intro":{"start_ms":61000,"end_ms":91000,"match":"$match","confidence":$confidence}}}""",
        )
        assertEquals(1, parseSkipDb(seg("exact", 0.93), EPISODE_MS).size)
        assertEquals(1, parseSkipDb(seg("shifted", 0.8), EPISODE_MS).size)
        assertEquals(0, parseSkipDb(seg("out-of-range", 0.6), EPISODE_MS).size)
        assertEquals(0, parseSkipDb(seg("agnostic", 0.95), EPISODE_MS).size)
        assertEquals(0, parseSkipDb(seg("exact", 0.79), EPISODE_MS).size)
    }

    @Test
    fun `range sanity`() {
        assertFalse(isValidIntroRange(0, 4000))
        assertFalse(isValidIntroRange(10_000, 5000))
        assertFalse(isValidIntroRange(0, 400_000))
        assertFalse(isValidIntroRange(0, 60_000, 100_000))
        assertFalse(isValidIntroRange(2_800_000, 2_830_000, EPISODE_MS))
        assertTrue(isValidIntroRange(61_000, 91_000, EPISODE_MS))
        assertFalse(isValidIntroRange(null, 91_000, EPISODE_MS))
    }

    private fun c(source: IntroSource, tier: Int, start: Long, end: Long, confidence: Double? = null) =
        IntroCandidate(source, tier, start, end, confidence)

    @Test
    fun `selection returns null without candidates`() {
        assertNull(selectIntroSegment(emptyList()))
    }

    @Test
    fun `selection prefers the lowest tier, then confidence, then the earliest start`() {
        val picked = selectIntroSegment(
            listOf(
                c(IntroSource.SKIP_DB, 3, 1000, 61_000, 0.95),
                c(IntroSource.INTRO_DB, 2, 2000, 62_000, 0.5),
                c(IntroSource.THE_INTRO_DB, 4, 3000, 63_000, 0.3),
            ),
        )
        assertEquals(IntroSource.INTRO_DB, picked!!.source)
        // Weak candidates never widen a better one, the others do.
        assertEquals(1000L to 62_000L, picked.startMs to picked.endMs)
        val sameTier = selectIntroSegment(
            listOf(
                c(IntroSource.THE_INTRO_DB, 1, 5000, 65_000, 0.6),
                c(IntroSource.THE_INTRO_DB, 1, 9000, 69_000, 0.9),
            ),
        )
        assertEquals(5000L to 69_000L, sameTier!!.startMs to sameTier.endMs)
        val earliest = selectIntroSegment(
            listOf(
                c(IntroSource.THE_INTRO_DB, 1, 9000, 69_000, null),
                c(IntroSource.THE_INTRO_DB, 1, 5000, 65_000, null),
            ),
        )
        assertEquals(5000L, earliest!!.startMs)
    }

    private fun open(source: IntroSource, tier: Int, start: Long, confidence: Double? = null) =
        IntroCandidate(source, tier, start, null, confidence)

    @Test
    fun `merging takes the earliest start and the latest end of overlapping sources`() {
        val merged = selectIntroSegment(
            listOf(
                c(IntroSource.THE_INTRO_DB, 1, 228_000, 246_500, 0.85),
                c(IntroSource.INTRO_DB, 2, 226_500, 245_000),
                c(IntroSource.SKIP_DB, 3, 229_500, 248_000, 0.9),
            ),
        )!!
        assertEquals(Triple(226_500L, 248_000L, IntroSource.THE_INTRO_DB), Triple(merged.startMs, merged.endMs, merged.source))
    }

    @Test
    fun `merging ignores sources that describe another part of the episode`() {
        val merged = selectIntroSegment(
            listOf(
                c(IntroSource.THE_INTRO_DB, 1, 228_000, 246_000),
                c(IntroSource.INTRO_DB, 2, 900_000, 960_000),
            ),
        )!!
        assertEquals(228_000L to 246_000L, merged.startMs to merged.endMs)
    }

    @Test
    fun `merging keeps an open end for credits and uses the earliest start`() {
        val merged = IntroParsers.selectCreditsSegment(
            listOf(
                open(IntroSource.THE_INTRO_DB, 1, 2_600_000),
                c(IntroSource.INTRO_DB, 2, 2_590_000, 2_820_000),
            ),
        )!!
        assertEquals(2_590_000L, merged.startMs)
        assertNull(merged.endMs)
    }

    @Test
    fun `merging does not widen past the maximum length`() {
        val merged = selectIntroSegment(
            listOf(
                c(IntroSource.THE_INTRO_DB, 1, 100_000, 300_000),
                c(IntroSource.INTRO_DB, 2, 90_000, 400_000),
            ),
            maxLengthMs = 300_000,
        )!!
        assertEquals(100_000L to 300_000L, merged.startMs to merged.endMs)
    }
}

class IntroSegmentAggregatorTest {
    /** Routes by URL fragment; a [Throwable] value is thrown, a missing route answers like a non-2xx status. */
    private class FakeFetch(private val routes: Map<String, Any>) {
        val calls = CopyOnWriteArrayList<String>()
        val fetch: IntroJsonFetch = { url ->
            calls += url
            val body = routes.entries.firstOrNull { url.contains(it.key) }?.value
            when (body) {
                is Throwable -> throw body
                is String -> json(body)
                else -> null
            }
        }
    }

    @Test
    fun `asks all three services and falls back through the tiers`() = runBlocking {
        val fake = FakeFetch(
            mapOf(
                "api.theintrodb.org" to """{"intro":[]}""",
                "api.introdb.app" to """{"intro":{"start_ms":3000,"end_ms":63000},"no_intro":false}""",
                "api.skipdb.tv" to
                    """{"segments":{"intro":{"start_ms":4000,"end_ms":64000,"match":"exact","confidence":0.9}}}""",
            ),
        )
        val result = IntroSegmentAggregator(fake.fetch).fetchIntroSegment(
            tmdbId = 1396, imdbId = "tt0903747", season = 1, episode = 1, durationMs = EPISODE_MS,
        )
        assertEquals(3, fake.calls.size)
        assertTrue(fake.calls.any { it.contains("tmdb_id=1396") && it.contains("merge_unknown=false") })
        assertTrue(fake.calls.any { it.contains("imdb_id=tt0903747") && it.contains("duration=2820.0") })
        assertTrue(fake.calls.any { it.startsWith("https://api.introdb.app/segments?imdb_id=tt0903747") })
        assertEquals(IntroSource.INTRO_DB, result.segment!!.source)
        assertFalse(result.confirmedNone)
    }

    @Test
    fun `survives a failing service and reports progressive updates`() = runBlocking {
        val fake = FakeFetch(
            mapOf(
                "api.theintrodb.org" to java.io.IOException("network down"),
                "api.introdb.app" to """{"intro":null,"no_intro":true}""",
                "api.skipdb.tv" to
                    """{"segments":{"intro":{"start_ms":4000,"end_ms":64000,"match":"shifted","confidence":0.85}}}""",
            ),
        )
        val updates = CopyOnWriteArrayList<IntroLookupResult>()
        val result = IntroSegmentAggregator(fake.fetch).fetchIntroSegment(
            tmdbId = 1, imdbId = "tt0000001", season = 2, episode = 3, durationMs = EPISODE_MS,
            onUpdate = { updates += it },
        )
        assertEquals(IntroSource.SKIP_DB, result.segment!!.source)
        assertTrue(updates.size >= 2)
    }

    @Test
    fun `reports a confirmed absence only when no service has an intro`() = runBlocking {
        val fake = FakeFetch(
            mapOf(
                "api.theintrodb.org" to "{}",
                "api.introdb.app" to """{"intro":null,"no_intro":true}""",
                "api.skipdb.tv" to """{"segments":{"intro":null}}""",
            ),
        )
        val result = IntroSegmentAggregator(fake.fetch).fetchIntroSegment(
            tmdbId = 9, imdbId = "tt0000009", season = 1, episode = 1, durationMs = EPISODE_MS,
        )
        assertNull(result.segment)
        assertTrue(result.confirmedNone)
    }

    @Test
    fun `a found segment wins over no_intro`() = runBlocking {
        val fake = FakeFetch(
            mapOf(
                "api.theintrodb.org" to """{"intro":[{"start_ms":1000,"end_ms":61000,"confidence":0.9}]}""",
                "api.introdb.app" to """{"intro":null,"no_intro":true}""",
            ),
        )
        val result = IntroSegmentAggregator(fake.fetch).fetchIntroSegment(
            tmdbId = 9, imdbId = "tt0000009", season = 1, episode = 1, durationMs = EPISODE_MS,
        )
        assertEquals(IntroSource.THE_INTRO_DB, result.segment!!.source)
        assertFalse(result.confirmedNone)
    }

    @Test
    fun `skips SkipDB without a duration and returns nothing without episode info`() = runBlocking {
        val fake = FakeFetch(mapOf("api.theintrodb.org" to "{}", "api.introdb.app" to "{}"))
        val aggregator = IntroSegmentAggregator(fake.fetch)
        aggregator.fetchIntroSegment(tmdbId = 5, imdbId = "tt0000005", season = 1, episode = 2, durationMs = 0)
        assertTrue(fake.calls.none { it.contains("skipdb") })
        val none = aggregator.fetchIntroSegment(tmdbId = 5, imdbId = null, season = null, episode = null)
        assertEquals(IntroLookupResult(), none)
    }

    @Test
    fun `caches complete lookups but not lookups with a failing service`() = runBlocking {
        var clock = 0L
        val ok = FakeFetch(mapOf("api.theintrodb.org" to """{"intro":[{"start_ms":0,"end_ms":60000}]}"""))
        val aggregator = IntroSegmentAggregator(ok.fetch, now = { clock })
        repeat(2) { aggregator.fetchIntroSegment(7, null, 1, 1, EPISODE_MS) }
        assertEquals(1, ok.calls.size)
        clock += 31 * 60 * 1000L
        aggregator.fetchIntroSegment(7, null, 1, 1, EPISODE_MS)
        assertEquals(2, ok.calls.size)

        val failing = FakeFetch(mapOf("api.theintrodb.org" to java.io.IOException("down")))
        val flaky = IntroSegmentAggregator(failing.fetch)
        repeat(2) { flaky.fetchIntroSegment(7, null, 1, 1, EPISODE_MS) }
        assertEquals(2, failing.calls.size)
    }

    @Test
    fun `shifts TheIntroDB earlier when the stream is shorter than the release group`() {
        val body = json("""{"group_duration_ms":2830000,"intro":[{"start_ms":60000,"end_ms":120000}]}""")
        val shorter = parseTheIntroDb(body, 2_820_000)
        assertEquals(listOf(50_000L, 110_000L), listOf(shorter[0].startMs, shorter[0].endMs))
        val longer = parseTheIntroDb(body, 2_840_000)
        assertEquals(listOf(60_000L, 120_000L), listOf(longer[0].startMs, longer[0].endMs))
    }
}

class CreditsSegmentsTest {
    private val credits = SegmentKind.CREDITS

    @Test
    fun `validates credits ranges`() {
        assertTrue(isValidCreditsRange(2_500_000, null, EPISODE_MS))
        assertTrue(isValidCreditsRange(2_500_000, 2_800_000, EPISODE_MS))
        assertFalse(isValidCreditsRange(0, null, EPISODE_MS))
        assertFalse(isValidCreditsRange(600_000, null, EPISODE_MS))
        assertFalse(isValidCreditsRange(2_818_000, null, EPISODE_MS))
        assertFalse(isValidCreditsRange(2_500_000, 2_400_000, EPISODE_MS))
    }

    @Test
    fun `parses credits from all three services`() {
        val tidb = parseTheIntroDb(
            json("""{"credits":[{"start_ms":2600000,"end_ms":null,"confidence":0.85}]}"""),
            EPISODE_MS,
            credits,
        )
        assertEquals(2_600_000L, tidb[0].startMs)
        assertNull(tidb[0].endMs)
        val idb = parseIntroDb(json("""{"outro":{"start_ms":2610000,"end_ms":2820000}}"""), EPISODE_MS, credits)
        assertEquals(2_610_000L, idb[0].startMs)
        val sk = parseSkipDb(
            json("""{"segments":{"outro":{"start_ms":2620000,"end_ms":2820000,"match":"exact","confidence":0.9}}}"""),
            EPISODE_MS,
            credits,
        )
        assertEquals(2_620_000L, sk[0].startMs)
        assertTrue(
            parseTheIntroDb(json("""{"credits":[{"start_ms":100000,"end_ms":null}]}"""), EPISODE_MS, credits).isEmpty(),
        )
        // Intro parsing never picks up the credits and ignores an open-ended intro.
        assertTrue(parseTheIntroDb(json("""{"credits":[{"start_ms":2600000,"end_ms":null}]}"""), EPISODE_MS).isEmpty())
    }

    @Test
    fun `TheIntroDB shift applies to credits too`() {
        val body = json("""{"group_duration_ms":2830000,"credits":[{"start_ms":2600000,"end_ms":null}]}""")
        assertEquals(2_590_000L, parseTheIntroDb(body, 2_820_000, credits)[0].startMs)
    }

    @Test
    fun `selects credits by tier and allows an open end`() {
        val picked = IntroParsers.selectCreditsSegment(
            listOf(
                IntroCandidate(IntroSource.SKIP_DB, 3, 2_600_000, 2_800_000, 0.9),
                IntroCandidate(IntroSource.THE_INTRO_DB, 1, 2_610_000, null, 0.8),
            ),
        )
        assertEquals(CreditsSegment(2_600_000, null, IntroSource.THE_INTRO_DB, 0.8), picked)
        assertNull(IntroParsers.selectIntroSegment(listOf(IntroCandidate(IntroSource.THE_INTRO_DB, 1, 2_610_000, null, 0.8))))
    }

    @Test
    fun `fetch returns the credits next to the intro and SkipDB is asked without a type`() = runBlocking {
        val calls = CopyOnWriteArrayList<String>()
        val fetch: IntroJsonFetch = { url ->
            calls += url
            if (url.contains("theintrodb")) {
                json("""{"intro":[{"start_ms":3000,"end_ms":63000}],"credits":[{"start_ms":2600000,"end_ms":null}]}""")
            } else {
                json("""{"intro":null}""")
            }
        }
        val result = IntroSegmentAggregator(fetch).fetchIntroSegment(
            tmdbId = 7, imdbId = "tt0000007", season = 1, episode = 1, durationMs = EPISODE_MS,
        )
        assertEquals(3_000L, result.segment!!.startMs)
        assertEquals(2_600_000L, result.credits!!.startMs)
        assertTrue(calls.filter { it.contains("skipdb") }.none { it.contains("type=") })
    }

    @Test
    fun `movie lookups ask for the movie without season and episode`() = runBlocking {
        val calls = CopyOnWriteArrayList<String>()
        val fetch: IntroJsonFetch = { url ->
            calls += url
            json("""{"credits":[{"start_ms":2600000,"end_ms":null}],"outro":null}""")
        }
        val aggregator = IntroSegmentAggregator(fetch)
        val result = aggregator.fetchIntroSegment(
            tmdbId = 603, imdbId = "tt0133093", season = null, episode = null, durationMs = EPISODE_MS, isMovie = true,
        )
        assertEquals(2_600_000L, result.credits!!.startMs)
        assertTrue(calls.any { it.contains("theintrodb") && it.contains("type=movie") && !it.contains("season") })
        assertTrue(calls.any { it.contains("introdb.app") && it.contains("is_movie=true") && !it.contains("season") })
        assertTrue(calls.any { it.contains("skipdb") && !it.contains("season") })
        val none = aggregator.fetchIntroSegment(tmdbId = 5, imdbId = null, season = null, episode = null)
        assertNull(none.credits)
    }
}
