package com.pointlessapps.filman.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.MovieItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.dislikedDataStore by preferencesDataStore(name = "filman_disliked")

/** Titles the user asked not to see in recommendation rows ("Don't recommend"). */
data class DislikedState(
    val items: List<MovieItem> = emptyList(),
    /** Time of the last local or synced change, used to pick the newer side when syncing. */
    val updatedAt: Long = 0L,
) {
    val keys: Set<String> = items.mapTo(HashSet()) { it.url }
}

@Serializable
internal data class DislikedEntry(
    val url: String = "",
    val titlePl: String = "",
    val posterUrl: String = "",
    val isTvShow: Boolean = false,
    val year: Int? = null,
)

@Serializable
internal data class DislikedSnapshot(
    val updatedAt: Long = 0L,
    val items: List<DislikedEntry> = emptyList(),
)

class DislikedManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val storeKey = stringPreferencesKey("disliked_snapshot")

    private val _state = MutableStateFlow(DislikedState())
    val state: StateFlow<DislikedState> = _state.asStateFlow()

    private val saveChannel = Channel<String>(Channel.CONFLATED)

    init {
        scope.launch {
            launch {
                for (encoded in saveChannel) {
                    context.dislikedDataStore.edit { it[storeKey] = encoded }
                }
            }

            context.dislikedDataStore.data.first()[storeKey]?.let { stored ->
                // Changes made before the stored state was loaded win over the stored ones
                if (_state.value.updatedAt == 0L) {
                    decode(stored)?.let { _state.value = it }
                }
            }
        }
    }

    fun getDisliked(): List<MovieItem> = _state.value.items

    fun isDisliked(url: String): Boolean = keyOf(url) in _state.value.keys

    fun addDisliked(movie: MovieItem) {
        val key = keyOf(movie.url, movie.isTvShow)
        update { current ->
            if (key in current.keys) {
                current.items
            } else {
                current.items + movie.copy(url = key, detailsRequest = null)
            }
        }
    }

    fun removeDisliked(url: String) {
        val key = keyOf(url)
        update { current -> current.items.filterNot { it.url == key } }
    }

    /** Forgets every disliked title (used when the user logs out). */
    fun clearAll() {
        _state.value = DislikedState()
        saveChannel.trySend(encode(_state.value))
    }

    /** Value of the synced preference, or null when the user never used the feature. */
    fun snapshotForSync(): String? =
        _state.value.takeIf { it.updatedAt > 0L }?.let { encode(it, forSync = true) }

    /** Applies a snapshot from another device when it is newer than the local state. */
    fun applySyncedSnapshot(encoded: String) {
        val remote = decode(encoded) ?: return
        var changed = false
        _state.update { current ->
            if (remote.updatedAt > current.updatedAt) {
                changed = true
                remote
            } else {
                current
            }
        }
        if (changed) saveChannel.trySend(encode(_state.value))
    }

    private fun update(transform: (DislikedState) -> List<MovieItem>) {
        _state.update { current ->
            val items = transform(current)
            if (items == current.items) {
                current
            } else {
                DislikedState(items, updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1))
            }
        }
        saveChannel.trySend(encode(_state.value))
    }

    /**
     * The sync server limits a request body to 100 KB and the list shares it with the watch
     * progress, so the synced copy keeps only the newest [MAX_SYNCED_ITEMS] and no posters.
     */
    private fun encode(state: DislikedState, forSync: Boolean = false): String = json.encodeToString(
        DislikedSnapshot(
            updatedAt = state.updatedAt,
            items = (if (forSync) state.items.takeLast(MAX_SYNCED_ITEMS) else state.items).map {
                if (forSync) {
                    DislikedEntry(it.url, it.titlePl, isTvShow = it.isTvShow)
                } else {
                    DislikedEntry(it.url, it.titlePl, it.posterUrl, it.isTvShow, it.year)
                }
            },
        ),
    )

    private fun decode(encoded: String): DislikedState? =
        runCatching { json.decodeFromString<DislikedSnapshot>(encoded) }.getOrNull()?.let { snapshot ->
            DislikedState(
                items = snapshot.items.map {
                    MovieItem(
                        url = it.url,
                        titlePl = it.titlePl,
                        posterUrl = it.posterUrl,
                        isTvShow = it.isTvShow,
                        year = it.year,
                    )
                }.distinctBy { it.url },
                updatedAt = snapshot.updatedAt,
            )
        }

    companion object {
        /** Key in the synced `preferences` map. */
        const val SYNC_PREFERENCE_KEY = "disliked_titles"

        internal const val MAX_SYNCED_ITEMS = 300

        /** An episode or season counts as its whole series. */
        fun keyOf(url: String, isTvShow: Boolean = false): String =
            MediaRef.parse(url, isTvShow)?.parentRef?.canonicalKey ?: url
    }
}
