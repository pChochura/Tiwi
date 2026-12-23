package com.pointlessapps.filman.data.local

import com.pointlessapps.filman.data.follow.FollowedPeopleManager
import com.pointlessapps.filman.data.follow.FollowedReleasesManager
import com.pointlessapps.filman.data.intro.IntroMemoryManager

/**
 * Wipes everything that belongs to the signed-in user (watch history, favorites, watchlist, dislikes,
 * followed people, answered prompts, new episodes, per-show source settings, search history, learned intros).
 * Device preferences ([SettingsManager]) are intentionally kept.
 */
class LocalDataCleaner(
    private val progressManager: ProgressManager,
    private val favoritesManager: FavoritesManager,
    private val watchlistManager: WatchlistManager,
    private val dislikedManager: DislikedManager,
    private val followedPeopleManager: FollowedPeopleManager,
    private val followedReleasesManager: FollowedReleasesManager,
    private val promptStateManager: PromptStateManager,
    private val newEpisodesManager: NewEpisodesManager,
    private val tvShowSettingsManager: TvShowSettingsManager,
    private val searchHistoryManager: SearchHistoryManager,
    private val introMemoryManager: IntroMemoryManager,
) {
    fun clearAll() {
        progressManager.clearAll()
        favoritesManager.clearAll()
        watchlistManager.clearAll()
        dislikedManager.clearAll()
        followedPeopleManager.clearAll()
        followedReleasesManager.clearAll()
        promptStateManager.clearAll()
        newEpisodesManager.clearNewEpisodes()
        tvShowSettingsManager.clearAll()
        searchHistoryManager.clearAll()
        introMemoryManager.clearAll()
    }
}
