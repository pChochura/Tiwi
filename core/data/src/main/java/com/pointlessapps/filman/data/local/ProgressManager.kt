package com.pointlessapps.filman.data.local

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pointlessapps.filman.data.mapper.toInProgress
import com.pointlessapps.filman.data.mapper.toWatched
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private val Context.progressDataStore by preferencesDataStore(
    name = "filman_progress",
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, "filman_progress"))
    },
)

class ProgressManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val progressKey = stringPreferencesKey("progress_list")
    private val json = Json { ignoreUnknownKeys = true }

    private val _progressItemsFlow = MutableStateFlow<List<ProgressItem>>(emptyList())
    val progressItemsFlow: StateFlow<List<ProgressItem>> = _progressItemsFlow.asStateFlow()

    private val saveChannel = Channel<List<ProgressItem>>(Channel.CONFLATED)

    private val initialLoad =
        scope.async {
            val prefs = context.progressDataStore.data.first()
            val jsonString = prefs[progressKey]
            if (jsonString != null) {
                val rawList =
                    runCatchingReporting("DataStore", "Corrupt progress data, using defaults") {
                        json.decodeFromString<List<ProgressItem>>(jsonString)
                    }.getOrDefault(emptyList())
                val list = rawList.mapNotNull { it.sanitizeToTmdb() }.distinctBy { it.url }

                if (_progressItemsFlow.value.isEmpty()) {
                    _progressItemsFlow.value = list
                    if (list.size != rawList.size || list != rawList) {
                        saveChannel.trySend(list)
                    }
                } else {
                    val merged =
                        (_progressItemsFlow.value + list)
                            .distinctBy { it.url.normalizeUrl() }
                    _progressItemsFlow.value = merged
                    saveChannel.trySend(merged)
                }
            }
        }

    init {
        scope.launch {
            initialLoad.await()
            for (items in saveChannel) {
                val toSave = json.encodeToString(items)
                context.progressDataStore.edit { editPrefs ->
                    editPrefs[progressKey] = toSave
                }
            }
        }
    }

    fun saveProgress(item: ProgressItem) {
        if (
            item is ProgressItem.InProgress &&
            item.progressPercentage >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
        ) {
            return saveProgress(
                ProgressItem.Watched(
                    url = item.url,
                    parentUrl = item.parentUrl,
                    posterUrl = item.posterUrl,
                    titlePl = item.titlePl,
                    season = item.season,
                    episode = item.episode,
                    seriesTitle = item.seriesTitle,
                    episodeTitle = item.episodeTitle,
                    hasNextEpisode = item.hasNextEpisode,
                    progressMs = item.progressMs,
                ),
            )
        }

        _progressItemsFlow.update { current ->
            val items = current.toMutableList()
            items.removeAll { it.url.normalizeUrl() == item.url.normalizeUrl() }

            val mostRecent =
                items.firstOrNull {
                    it.parentUrl.normalizeUrl() == item.parentUrl.normalizeUrl()
                }

            val itemSeason = item.season ?: 0
            val itemEpisode = item.episode ?: 0
            val recentSeason = mostRecent?.season ?: 0
            val recentEpisode = mostRecent?.episode ?: 0

            val isOlder =
                if (mostRecent != null) {
                    val seasonDiff = itemSeason.compareTo(recentSeason)
                    seasonDiff < 0 || seasonDiff == 0 && itemEpisode < recentEpisode
                } else {
                    false
                }

            if (isOlder && mostRecent != null) {
                val index = items.indexOf(mostRecent)
                items.add(index + 1, item)
            } else {
                items.add(0, item)
            }
            items.take(500)
        }
        saveChannel.trySend(_progressItemsFlow.value)
    }

    fun removeProgress(url: String) {
        val items = _progressItemsFlow.value.toMutableList()
        if (items.removeAll { it.url.normalizeUrl() == url.normalizeUrl() }) {
            _progressItemsFlow.value = items
            saveChannel.trySend(items)
        }
    }

    fun markAsWatched(movie: MovieItem) {
        saveProgress(movie.toWatched())
    }

    fun markAsWatched(movies: List<MovieItem>) {
        val items = _progressItemsFlow.value.toMutableList()
        val newItems = movies.map(MovieItem::toWatched)

        for (item in newItems) {
            items.removeAll { it.url.normalizeUrl() == item.url.normalizeUrl() }
            val mostRecent =
                items.firstOrNull {
                    it.parentUrl.normalizeUrl() == item.parentUrl.normalizeUrl()
                }

            val itemSeason = item.season ?: 0
            val itemEpisode = item.episode ?: 0
            val recentSeason = mostRecent?.season ?: 0
            val recentEpisode = mostRecent?.episode ?: 0

            val isOlder =
                if (mostRecent != null) {
                    val seasonDiff = itemSeason.compareTo(recentSeason)
                    seasonDiff < 0 || seasonDiff == 0 && itemEpisode < recentEpisode
                } else {
                    false
                }

            if (isOlder && mostRecent != null) {
                val index = items.indexOf(mostRecent)
                items.add(index + 1, item)
            } else {
                items.add(0, item)
            }
        }

        val trimmedItems = items.take(500)
        _progressItemsFlow.value = trimmedItems
        saveChannel.trySend(trimmedItems)
    }

    /**
     * Saves where playback stopped. [finished] is the player's own verdict (see WatchCompletion): true
     * marks the item watched, false keeps it in progress even past the plain 95% mark (the stored share is
     * capped just below it, so no screen shows it as watched), null falls back to the plain percentage.
     */
    fun saveProgress(
        movie: MovieItem,
        progressMs: Long,
        durationMs: Long,
        finished: Boolean? = null,
    ) {
        if (finished == true) {
            markAsWatched(movie)
            return
        }
        val progressPercentage = progressShare(
            progressMs = progressMs,
            durationMs = durationMs,
            existingShare = if (durationMs > 0) 0f else getProgressForUrl(movie.url)?.progressPercentage ?: 0f,
            finished = finished,
        )

        saveProgress(movie.toInProgress(progressPercentage, progressMs))
    }

    fun markAsNotWatched(url: String) {
        val items = _progressItemsFlow.value.toMutableList()
        if (
            items.removeAll {
                it.url.normalizeUrl() == url.normalizeUrl() && it is ProgressItem.Watched
            }
        ) {
            _progressItemsFlow.value = items
            saveChannel.trySend(items)
        }
    }

    fun getProgressForUrl(url: String): ProgressItem? =
        _progressItemsFlow.value.find { it.url.normalizeUrl() == url.normalizeUrl() }

    suspend fun getProgressForUrlWhenLoaded(url: String): ProgressItem? {
        initialLoad.await()
        return getProgressForUrl(url)
    }

    fun clearAll() {
        _progressItemsFlow.value = emptyList()
        saveChannel.trySend(emptyList())
    }

    fun mergeSyncedProgress(syncedItems: List<ProgressItem>) {
        if (syncedItems.isEmpty()) return
        _progressItemsFlow.update { current ->
            val map = current.associateBy { it.url.normalizeUrl() }.toMutableMap()
            for (incoming in syncedItems) {
                val key = incoming.url.normalizeUrl() ?: continue
                val existing = map[key]
                if (existing == null) {
                    map[key] = incoming
                } else {
                    val resolved = when {
                        incoming.timestamp > existing.timestamp -> incoming
                        existing.timestamp > incoming.timestamp -> existing
                        incoming is ProgressItem.Watched -> incoming
                        existing is ProgressItem.Watched -> existing
                        incoming.progressPercentage > existing.progressPercentage -> incoming
                        else -> existing
                    }
                    map[key] = resolved
                }
            }
            map.values.sortedByDescending { it.timestamp }.take(500)
        }
        saveChannel.trySend(_progressItemsFlow.value)
    }

    private fun String?.normalizeUrl(): String? {
        if (this == null) return null
        return MediaRef.parse(this)?.canonicalKey ?: this
    }

    companion object {
        const val MARK_AS_WATCHED_PROGRESS_THRESHOLD = 0.95f

        /** An unfinished item past the threshold is stored this far below it. */
        const val UNFINISHED_PROGRESS_CAP = MARK_AS_WATCHED_PROGRESS_THRESHOLD - 0.01f

        /** Share stored for a non-finished save; [existingShare] is used when the runtime is unknown. */
        fun progressShare(progressMs: Long, durationMs: Long, existingShare: Float, finished: Boolean?): Float {
            val share = if (durationMs > 0) progressMs.toFloat() / durationMs.toFloat() else existingShare
            return if (finished == false && share >= MARK_AS_WATCHED_PROGRESS_THRESHOLD) {
                UNFINISHED_PROGRESS_CAP
            } else {
                share
            }
        }
    }
}
