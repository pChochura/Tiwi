package com.pointlessapps.filman.ui.home

import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.model.TrendingWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HomeSnapshotStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun file() = File(folder.root, "snap.json")
    private fun store(maxBytes: Int = HomeSnapshotStore.MAX_BYTES) =
        HomeSnapshotStore(file(), maxBytes, Dispatchers.Unconfined, clock = { 42L })

    private fun item(i: Int) = MovieItem(url = "movie_$i", titlePl = "T$i", posterUrl = "p$i")

    private val sections = listOf(
        HomeSnapshotSection(
            slot = HomeSlot.TRENDING_TODAY,
            movies = (1..5).map(::item),
            feed = TmdbFeed.TrendingAll(TrendingWindow.DAY),
            page = 2,
            hasMore = true,
        ),
        HomeSnapshotSection(HomeSlot.RECOMMENDED, listOf(item(9)), TmdbFeed.MoviesPopular),
    )

    @Test
    fun `saved snapshot is restored`() = runTest {
        store().save("pl", listOf(item(0)), sections)

        val loaded = store().load("pl")

        assertNotNull(loaded)
        assertEquals(listOf("movie_0"), loaded!!.hero.map { it.url })
        assertEquals(sections, loaded.sections)
        assertEquals(42L, loaded.savedAtMs)
    }

    @Test
    fun `missing file returns null`() = runTest {
        assertNull(store().load("pl"))
    }

    @Test
    fun `different language is ignored`() = runTest {
        store().save("pl", listOf(item(0)), sections)
        assertNull(store().load("en"))
    }

    @Test
    fun `version mismatch is ignored`() = runTest {
        store().save("pl", listOf(item(0)), sections)
        file().writeText(file().readText().replace("\"version\":1", "\"version\":999"))
        assertNull(store().load("pl"))
    }

    @Test
    fun `corrupt file is ignored`() = runTest {
        file().writeText("{ not json")
        assertNull(store().load("pl"))
    }

    @Test
    fun `oversized snapshot is trimmed to fit`() = runTest {
        val big = HomeSnapshotSection(HomeSlot.TRENDING_TODAY, (1..30).map(::item))
        val small = store(maxBytes = 6000)
        small.save("pl", emptyList(), listOf(big))

        val loaded = small.load("pl")
        assertNotNull(loaded)
        assertTrue(loaded!!.sections.single().movies.size < 30)
        assertTrue(file().length() <= 6000)
    }

    @Test
    fun `snapshot that cannot fit is dropped`() = runTest {
        store(maxBytes = 50).save("pl", listOf(item(0)), sections)
        assertFalse(file().exists())
    }

    @Test
    fun `empty content is not saved`() = runTest {
        store().save("pl", emptyList(), emptyList())
        assertFalse(file().exists())
    }
}
