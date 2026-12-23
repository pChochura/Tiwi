package com.pointlessapps.filman.data.follow

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import kotlinx.coroutines.CompletableDeferred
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.followedPeopleDataStore by preferencesDataStore(name = "filman_followed_people")

/** A person the user follows, or (with [followed] off) the record that they stopped doing so. */
@Serializable
data class FollowedPerson(
    /** TMDB person id, the same text as `ActorInfo.url`. */
    val id: String = "",
    val name: String = "",
    val photoUrl: String = "",
    val followed: Boolean = true,
    /** When the person was followed or unfollowed; the newer record wins when syncing. */
    val updatedAt: Long = 0L,
) {
    internal fun followedDay(): String = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(updatedAt))
}

@Serializable
data class FollowedPeopleState(val people: List<FollowedPerson> = emptyList()) {
    /** Followed people, the latest first. */
    val followed: List<FollowedPerson>
        get() = people.filter { it.followed }.sortedByDescending { it.updatedAt }.take(MAX_FOLLOWED)

    internal fun with(person: FollowedPerson, now: Long): FollowedPeopleState {
        val previous = people.firstOrNull { it.id == person.id }
        if (previous?.followed == person.followed || (previous == null && !person.followed)) return this
        return merge(listOf(person.copy(updatedAt = maxOf(now, (previous?.updatedAt ?: 0L) + 1))))
    }

    /** Merged person by person, so follows made on two devices are both kept. */
    internal fun merge(other: List<FollowedPerson>): FollowedPeopleState {
        val merged = (people + other)
            .filter { it.id.toIntOrNull() != null }
            .groupBy { it.id }
            .map { (_, records) -> records.maxBy { it.updatedAt } }
            .sortedByDescending { it.updatedAt }
        val (followed, unfollowed) = merged.partition { it.followed }
        return FollowedPeopleState(
            followed + unfollowed.take(MAX_UNFOLLOWED).map { it.copy(name = "", photoUrl = "") },
        )
    }

    companion object {
        const val MAX_FOLLOWED = 50

        /** The sync server limits a request to 100 KB, so only the newest unfollows are kept. */
        private const val MAX_UNFOLLOWED = 100
    }
}

/** Actors, directors and writers whose new releases the user wants to see. */
class FollowedPeopleManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val storeKey = stringPreferencesKey("followed_people")
    private val loaded = CompletableDeferred<Unit>()
    private val saveChannel = Channel<Unit>(Channel.CONFLATED)

    private val _state = MutableStateFlow(FollowedPeopleState())
    val state: StateFlow<FollowedPeopleState> = _state.asStateFlow()

    init {
        scope.launch {
            try {
                val stored = context.followedPeopleDataStore.data.first()[storeKey]
                stored?.let(::decode)?.let { saved -> _state.update { it.merge(saved.people) } }
            } finally {
                loaded.complete(Unit)
            }
            // The current state, not the queued one: that may be from before the stored list was read.
            for (request in saveChannel) {
                context.followedPeopleDataStore.edit { it[storeKey] = json.encodeToString(_state.value) }
            }
        }
    }

    /** Followed people once the stored ones are read; background work can start before that. */
    suspend fun awaitFollowed(): List<FollowedPerson> {
        loaded.await()
        return state.value.followed
    }

    /** Returns false when the limit of followed people is reached. */
    fun follow(id: String, name: String, photoUrl: String): Boolean {
        val followed = _state.value.followed
        if (followed.size >= FollowedPeopleState.MAX_FOLLOWED && followed.none { it.id == id }) return false
        set(FollowedPerson(id, name, photoUrl, followed = true))
        return true
    }

    fun unfollow(id: String) = set(FollowedPerson(id, followed = false))

    private fun set(person: FollowedPerson) {
        _state.update { it.with(person, System.currentTimeMillis()) }
        saveChannel.trySend(Unit)
    }

    /** Forgets everybody (used when the user logs out). */
    fun clearAll() {
        _state.value = FollowedPeopleState()
        saveChannel.trySend(Unit)
    }

    /** Value of the synced preference, or null when the user never used the feature. */
    fun snapshotForSync(): String? =
        _state.value.takeIf { it.people.isNotEmpty() }?.let { json.encodeToString(it) }

    fun applySyncedSnapshot(encoded: String) {
        val remote = decode(encoded) ?: return
        _state.update { it.merge(remote.people) }
        saveChannel.trySend(Unit)
    }

    private fun decode(encoded: String): FollowedPeopleState? =
        runCatchingReporting("DataStore", "Corrupt followed people data") {
            json.decodeFromString<FollowedPeopleState>(encoded)
        }.getOrNull()

    companion object {
        /** Key in the synced `preferences` map. */
        const val SYNC_PREFERENCE_KEY = "followed_people"
    }
}
