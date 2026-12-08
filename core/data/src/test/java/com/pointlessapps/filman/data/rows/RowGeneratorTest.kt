package com.pointlessapps.filman.data.rows

import com.pointlessapps.filman.data.api.tmdb.NamedId
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.TmdbFeed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RowGeneratorTest {
    private val genres = mapOf(
        28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime",
        99 to "Documentary", 18 to "Drama", 10751 to "Family", 14 to "Fantasy", 36 to "History",
        27 to "Horror", 10402 to "Music", 9648 to "Mystery", 10749 to "Romance", 878 to "Sci-Fi",
        53 to "Thriller", 10752 to "War", 37 to "Western", 10759 to "Action & Adventure",
        10765 to "Sci-Fi & Fantasy", 10768 to "War & Politics", 10762 to "Kids",
    )

    private fun item(id: Int) = MovieItem(url = "movie_$id", titlePl = "T$id", posterUrl = "/p.jpg")

    private class CountingFetcher {
        var counter = 0
        val calls = mutableListOf<Pair<TmdbFeed, Int>>()

        suspend fun fetch(feed: TmdbFeed, page: Int): PageResult {
            calls += feed to page
            val movies = List(12) {
                counter += 1
                MovieItem(url = "movie_$counter", titlePl = "T$counter", posterUrl = "/p.jpg")
            }
            return PageResult(movies, movies, feed = feed, page = page, totalPages = 50)
        }
    }

    private fun generator(
        scope: RowScope,
        seed: Long,
        profile: TasteProfile = TasteProfile(),
        fetcher: CountingFetcher = CountingFetcher(),
    ) = RowGenerator(
        scope = scope,
        seed = seed,
        context = RowContext(scope, genres, genres, profile),
        fetchPage = fetcher::fetch,
    )

    private fun collect(gen: RowGenerator, count: Int): List<GeneratedRow> = runBlocking {
        buildList { repeat(count) { gen.next()?.let(::add) } }
    }

    @Test
    fun `same seed replays the same rows and another seed does not`() {
        val a = collect(generator(RowScope.HOME, 1234), 6).map { it.rowId }
        val b = collect(generator(RowScope.HOME, 1234), 6).map { it.rowId }
        val c = collect(generator(RowScope.HOME, 98765), 6).map { it.rowId }
        assertEquals(a, b)
        assertNotEquals(a, c)
    }

    @Test
    fun `never repeats a recipe or a title`() {
        val rows = collect(generator(RowScope.MOVIES, 42), 20)
        assertTrue(rows.size >= 10)
        assertEquals(rows.size, rows.map { it.rowId }.toSet().size)
        val urls = rows.flatMap { r -> r.movies.map { it.url } }
        assertEquals(urls.size, urls.toSet().size)
    }

    @Test
    fun `movies and tv scopes only produce their media type`() {
        assertTrue(collect(generator(RowScope.MOVIES, 7), 12).all { it.mediaType == MediaType.MOVIE })
        assertTrue(collect(generator(RowScope.TV, 7), 12).all { it.mediaType == MediaType.TV })
    }

    @Test
    fun `kids rows are flagged kids and kids tv uses the kids genre`() {
        val rows = collect(generator(RowScope.KIDS, 99), 25)
        assertTrue(rows.size > 5)
        rows.forEach { row ->
            val feed = row.feed as TmdbFeed.Discover
            assertTrue(feed.kids)
            assertTrue(!row.rowId.startsWith("gen_keyword"))
            if (row.mediaType == MediaType.TV) {
                assertTrue(feed.params.withGenres!!.contains("10762"))
            }
        }
    }

    @Test
    fun `random pages stay in range`() {
        val rng = createRng(5L, "x")
        repeat(200) {
            val page = rng.randomPage(6)
            assertTrue(page in 1..6)
        }
    }

    @Test
    fun `stops when rows keep coming back too small`() = runBlocking {
        val gen = RowGenerator(
            scope = RowScope.MOVIES,
            seed = 1L,
            context = RowContext(RowScope.MOVIES, genres, genres),
            fetchPage = { feed, page ->
                PageResult(listOf(item(1)), listOf(item(1)), feed = feed, page = page, totalPages = 1)
            },
        )
        assertNull(gen.next())
        assertTrue(gen.isExhausted)
        assertNull(gen.next())
    }

    @Test
    fun `retries page one when the random page is empty`() = runBlocking {
        val pages = mutableListOf<Int>()
        val gen = RowGenerator(
            scope = RowScope.MOVIES,
            seed = 11L,
            context = RowContext(RowScope.MOVIES, genres, genres),
            fetchPage = { feed, page ->
                pages += page
                val movies = if (page > 1) emptyList() else List(8) { item(it + 1) }
                PageResult(movies, movies, feed = feed, page = page, totalPages = 5)
            },
        )
        val row = gen.next()
        assertNotNull(row)
        assertEquals(1, row!!.page)
    }

    @Test
    fun `because you watched rows use appended details without requests`() = runBlocking {
        val entry = ProfileEntry(
            key = "movie_1",
            isTvShow = false,
            title = "Heat",
            keywords = listOf(NamedId(1, "heist")),
            directors = listOf(NamedId(9, "Michael Mann")),
            cast = listOf(NamedId(8, "Al Pacino")),
            recommendations = List(8) { item(100 + it) },
            similar = emptyList(),
        )
        val fetcher = CountingFetcher()
        val gen = generator(RowScope.HOME, 3L, TasteProfile(listOf(entry)), fetcher)
        val rows = collect(gen, 25)
        val because = rows.firstOrNull { it.rowId == "gen_because:movie_1" }
        assertNotNull(because)
        assertNull(because!!.feed)
        assertEquals(false, because.hasMore)
        assertEquals(listOf("Heat"), because.titleArgs)
    }

    @Test
    fun `excludeSeen drops favorites watch later and anything with progress`() {
        val items = listOf("movie_1", "movie_2", "movie_3", "show_4", "movie_5")
            .map { MovieItem(url = it, titlePl = it, posterUrl = "/p.jpg") }
        val seen = buildSeenSet(
            favorites = listOf(items[0]),
            watchlist = listOf(items[1]),
            progress = listOf(
                ProgressItem.InProgress(
                    url = "show_4_1_2",
                    parentUrl = "show_4",
                    progressPercentage = 0.5f,
                    progressMs = 1000L,
                ),
            ),
        )
        assertEquals(listOf("movie_3", "movie_5"), items.excludeSeen(seen).map { it.url })
    }

    @Test
    fun `prepareRowItems relaxes the seen filter when too little remains and avoids repeats between rows`() {
        val items = (1..10).map(::item)
        val seen = items.take(8).map { it.url }.toSet()
        val shown = mutableSetOf<String>()
        val first = items.prepareRowItems(seen, shown, Random(1))
        assertEquals(10, first.size)
        val second = items.prepareRowItems(emptySet(), shown, Random(2))
        assertTrue(second.isEmpty())
    }

    @Test
    fun `taste profile samples by seed and loads each title once`() = runBlocking {
        val favorites = (1..12).map { MovieItem(url = "movie_$it", titlePl = "F$it", posterUrl = "/p.jpg") }
        val loaded = mutableListOf<String>()
        val profile = TasteProfileBuilder.build(favorites, emptyList(), seed = 5L, max = 8) { ref ->
            loaded += ref.canonicalKey
            ProfileEntry(ref.canonicalKey, false, "t", emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        }
        assertEquals(8, profile.entries.size)
        assertEquals(8, loaded.toSet().size)
        val other = TasteProfileBuilder.build(favorites, emptyList(), seed = 77L, max = 8) { ref ->
            ProfileEntry(ref.canonicalKey, false, "t", emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        }
        assertNotEquals(profile.entries.map { it.key }, other.entries.map { it.key })
    }
}
