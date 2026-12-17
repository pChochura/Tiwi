package com.pointlessapps.filman.data.intro

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Remembered intro jumps: `{ showKey: { season: entry } }`. */
typealias IntroMemoryMap = Map<String, Map<String, LearnedIntroEntry>>

private val Context.introMemoryDataStore by preferencesDataStore(name = "filman_intro_memory")

/**
 * Locally remembered intro skips (no cloud sync). Without a [context] the memory only lives in RAM,
 * which keeps view models constructible in unit tests.
 */
class IntroMemoryManager(
    private val context: Context? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memoryKey = stringPreferencesKey("intro_memory_map")
    private val json = Json { ignoreUnknownKeys = true }

    private val _memoryFlow = MutableStateFlow<IntroMemoryMap>(emptyMap())
    val memoryFlow: StateFlow<IntroMemoryMap> = _memoryFlow.asStateFlow()

    private val saveChannel = Channel<IntroMemoryMap>(Channel.CONFLATED)
    private val lock = Any()

    init {
        if (context != null) {
            scope.launch {
                run {
                    val jsonString = context.introMemoryDataStore.data.first()[memoryKey]
                    if (jsonString != null) {
                        val loaded = runCatchingReporting("DataStore", "Corrupt intro memory data, using defaults") {
                            sanitize(json.decodeFromString<IntroMemoryMap>(jsonString))
                        }.getOrDefault(emptyMap())
                        synchronized(lock) {
                            if (_memoryFlow.value.isEmpty()) {
                                _memoryFlow.value = loaded
                            } else {
                                // Entries saved before the disk read finished win over the stored ones.
                                _memoryFlow.value = loaded + _memoryFlow.value
                                saveChannel.trySend(_memoryFlow.value)
                            }
                        }
                    }
                }

                for (map in saveChannel) {
                    val toSave = json.encodeToString(map)
                    context.introMemoryDataStore.edit { it[memoryKey] = toSave }
                }
            }
        }
    }

    fun get(showKey: String?, season: Int?): LearnedIntroEntry? {
        if (showKey == null) return null
        return IntroMemory.pickLearnedEntry(_memoryFlow.value[showKey], season)
    }

    /** Stores [entry] for the season of the show, or removes the season when [entry] is null. */
    fun save(showKey: String?, season: Int?, entry: LearnedIntroEntry?) {
        if (showKey == null || season == null) return
        update { prev ->
            val seasons = prev[showKey].orEmpty().toMutableMap()
            if (entry != null) seasons[season.toString()] = entry else seasons.remove(season.toString())
            val next = prev.toMutableMap()
            if (seasons.isNotEmpty()) next[showKey] = seasons else next.remove(showKey)
            next
        }
    }

    /** Forgets every remembered intro of a show (used after the user keeps ignoring the prompt). */
    fun clear(showKey: String?) {
        if (showKey == null) return
        update { prev -> if (showKey in prev) prev - showKey else prev }
    }

    /** Forgets every remembered intro (used when the user logs out). */
    fun clearAll() {
        update { emptyMap() }
    }

    private fun update(transform: (IntroMemoryMap) -> IntroMemoryMap) {
        synchronized(lock) {
            val current = _memoryFlow.value
            val next = transform(current)
            if (next == current) return
            _memoryFlow.value = next
            if (context != null) saveChannel.trySend(next)
        }
    }

    private fun sanitize(raw: IntroMemoryMap): IntroMemoryMap =
        raw.mapNotNull { (showKey, seasons) ->
            val clean = seasons.filterValues { it.startMs >= 0 && it.durationMs > 0 }
            if (clean.isEmpty()) null else showKey to clean
        }.toMap()
}
