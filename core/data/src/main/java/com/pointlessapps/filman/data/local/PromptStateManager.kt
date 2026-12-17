package com.pointlessapps.filman.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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

private val Context.promptStateDataStore by preferencesDataStore(name = "filman_prompt_state")

@Serializable
data class PromptEntry(
    val type: String = "",
    val url: String = "",
    /** Epoch millis until which the prompt stays hidden. */
    val until: Long = 0L,
)

/** Answered and snoozed Home prompt cards. [updatedAt] picks the newer side when syncing. */
@Serializable
data class PromptState(
    val updatedAt: Long = 0L,
    val entries: List<PromptEntry> = emptyList(),
) {
    fun isSnoozed(type: String, url: String, now: Long = System.currentTimeMillis()): Boolean =
        entries.any { it.type == type && it.url == url && it.until > now }
}

class PromptStateManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val storeKey = stringPreferencesKey("prompt_state_snapshot")

    private val _state = MutableStateFlow(PromptState())
    val state: StateFlow<PromptState> = _state.asStateFlow()

    private val saveChannel = Channel<String>(Channel.CONFLATED)

    init {
        scope.launch {
            launch {
                for (encoded in saveChannel) {
                    context.promptStateDataStore.edit { it[storeKey] = encoded }
                }
            }

            context.promptStateDataStore.data.first()[storeKey]?.let { stored ->
                // Changes made before the stored state was loaded win over the stored ones
                if (_state.value.updatedAt == 0L) {
                    decode(stored)?.let { _state.value = it }
                }
            }
        }
    }

    /** Hides a prompt for [durationMs] (defaults to the type's window). */
    fun snooze(
        type: String,
        url: String,
        durationMs: Long = SNOOZE_MS[type] ?: DEFAULT_SNOOZE_MS,
        now: Long = System.currentTimeMillis(),
    ) {
        _state.update { current ->
            val entries = current.entries
                .filterNot { it.type == type && it.url == url }
                .filter { it.until > now } + PromptEntry(type, url, now + durationMs)
            PromptState(
                updatedAt = maxOf(now, current.updatedAt + 1),
                entries = entries.takeLast(MAX_ENTRIES),
            )
        }
        saveChannel.trySend(encode(_state.value))
    }

    /** Forgets every answered prompt (used when the user logs out). */
    fun clearAll() {
        _state.value = PromptState()
        saveChannel.trySend(encode(_state.value))
    }

    /** Value of the synced preference, or null when the user never answered a prompt. */
    fun snapshotForSync(): String? =
        _state.value.takeIf { it.updatedAt > 0L }?.let(::encode)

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

    private fun encode(state: PromptState): String = json.encodeToString(state)

    private fun decode(encoded: String, now: Long = System.currentTimeMillis()): PromptState? =
        runCatching { json.decodeFromString<PromptState>(encoded) }.getOrNull()?.let { snapshot ->
            snapshot.copy(
                entries = snapshot.entries
                    .filter { it.type.isNotEmpty() && it.url.isNotEmpty() && it.until > now }
                    .distinctBy { it.type to it.url }
                    .takeLast(MAX_ENTRIES),
            )
        }

    companion object {
        /** Key in the synced `preferences` map. */
        const val SYNC_PREFERENCE_KEY = "prompt_state"

        internal const val MAX_ENTRIES = 200
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val DEFAULT_SNOOZE_MS = 30 * DAY_MS

        /** How long an answered prompt stays hidden, per prompt type key. */
        val SNOOZE_MS = mapOf(
            "did_you_like" to 365 * DAY_MS,
            "finish_started" to 14 * DAY_MS,
            "what_think" to 30 * DAY_MS,
            "rewatch" to 60 * DAY_MS,
            "similar" to 30 * DAY_MS,
            "new_season" to 60 * DAY_MS,
            "rate" to 365 * DAY_MS,
            "watchlist_nudge" to 14 * DAY_MS,
            // Closed with a card's × button: no prompt card about the title for a while.
            "dismissed" to 30 * DAY_MS,
        )
    }
}
