package com.pointlessapps.filman.ui.details

import com.pointlessapps.filman.data.model.ProgressItem
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchButtonStateTest {

    private val show = "show_100"
    private val episodes = listOf(
        Triple(1, 1, "show_100_1_1"),
        Triple(1, 2, "show_100_1_2"),
        Triple(1, 3, "show_100_1_3"),
        Triple(1, 4, "show_100_1_4"),
        Triple(1, 5, "show_100_1_5"),
        Triple(2, 1, "show_100_2_1"),
        Triple(2, 2, "show_100_2_2"),
    )

    private fun watched(season: Int, episode: Int, timestamp: Long) = ProgressItem.Watched(
        url = "show_100_${season}_$episode",
        parentUrl = show,
        season = season,
        episode = episode,
        timestamp = timestamp,
    )

    private fun inProgress(season: Int, episode: Int, timestamp: Long) = ProgressItem.InProgress(
        progressPercentage = 0.4f,
        url = "show_100_${season}_$episode",
        parentUrl = show,
        progressMs = 1000L,
        season = season,
        episode = episode,
        timestamp = timestamp,
    )

    private fun pick(vararg items: ProgressItem) =
        pickSeriesWatchButtonState(episodes, items.toList(), show)

    @Test
    fun `in-progress S1E4 beats furthest-ahead S2 entry stored first`() {
        val state = pick(watched(2, 1, 100), inProgress(1, 4, 200))
        assertEquals(WatchButtonState.ContinueEpisode("1", "4", "show_100_1_4"), state)
    }

    @Test
    fun `watched episode offers next one even if already watched`() {
        val state = pick(watched(1, 5, 100), watched(1, 4, 200))
        assertEquals(WatchButtonState.WatchNextEpisode("1", "5", "show_100_1_5"), state)
    }

    @Test
    fun `last episode watched gives watch again from first episode`() {
        val state = pick(watched(2, 2, 300))
        assertEquals(WatchButtonState.WatchAgain("show_100_1_1"), state)
    }

    @Test
    fun `timestamp ties go to highest season and episode`() {
        val state = pick(watched(1, 2, 500), watched(1, 3, 500), watched(1, 1, 500))
        assertEquals(WatchButtonState.WatchNextEpisode("1", "4", "show_100_1_4"), state)
    }

    @Test
    fun `no progress gives default with first episode`() {
        assertEquals(WatchButtonState.Default("show_100_1_1"), pick())
    }

    @Test
    fun `progress for another show is ignored`() {
        val other = ProgressItem.InProgress(
            progressPercentage = 0.4f,
            url = "show_200_1_3",
            parentUrl = "show_200",
            progressMs = 1000L,
            season = 1,
            episode = 3,
            timestamp = 900,
        )
        assertEquals(WatchButtonState.Default("show_100_1_1"), pick(other))
    }

    @Test
    fun `entry missing from episode list gives default`() {
        assertEquals(WatchButtonState.Default("show_100_1_1"), pick(inProgress(9, 9, 100)))
    }

    @Test
    fun `next episode entry continues that episode`() {
        val next = ProgressItem.NextEpisode(
            url = "show_100_1_5",
            parentUrl = show,
            season = 1,
            episode = 5,
            timestamp = 100,
        )
        assertEquals(WatchButtonState.ContinueEpisode("1", "5", "show_100_1_5"), pick(next))
    }
}
