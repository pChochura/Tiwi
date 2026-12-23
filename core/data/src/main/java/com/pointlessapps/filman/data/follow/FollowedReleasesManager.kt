package com.pointlessapps.filman.data.follow

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.tmdb.TmdbUrlBuilder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * New and upcoming titles of the followed people. Everybody's titles are cached on disk and
 * checked at most once a day, so opening Home normally needs no request.
 */
class FollowedReleasesManager(
    private val repository: TiwiRepository,
    private val followedPeople: FollowedPeopleManager,
    private val file: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> String = { TmdbUrlBuilder.todayIsoDate() },
) {
    @Serializable
    private data class CachedPerson(
        val day: String,
        val language: String,
        val titles: List<PersonRelease>,
    )

    @Serializable
    private data class Cache(
        val people: Map<String, CachedPerson> = emptyMap(),
        /** Urls of the titles the user was already notified about. */
        val notified: Set<String> = emptySet(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var isLoaded = false
    private val cache = MutableStateFlow(Cache())

    val releases: Flow<List<FollowedRelease>> =
        combine(followedPeople.state, cache) { state, cache -> merge(state.followed, cache) }
            .distinctUntilChanged()

    /** Refreshes now and whenever somebody is followed; runs until cancelled. */
    suspend fun keepFresh() {
        followedPeople.state
            .map { state -> state.followed.map { it.id }.toSet() }
            .distinctUntilChanged()
            .collectLatest { refresh() }
    }

    suspend fun refresh(): Unit = mutex.withLock {
        load()
        val people = followedPeople.awaitFollowed()
        val day = today()
        val language = repository.currentLanguageTag()
        val outdated = people.filter { person ->
            cache.value.people[person.id]?.let { it.day == day && it.language == language } != true
        }
        val ids = people.mapTo(HashSet()) { it.id }
        if (outdated.isEmpty() && ids.containsAll(cache.value.people.keys)) return@withLock

        val permits = Semaphore(PARALLELISM)
        val fresh = coroutineScope {
            outdated.map { person ->
                async {
                    // A failed check keeps the titles of the last one and is retried next time.
                    permits.withPermit { repository.getPersonReleases(person.id) }
                        ?.let { person.id to CachedPerson(day, language, it) }
                }
            }.awaitAll().filterNotNull()
        }
        cache.update { it.copy(people = (it.people + fresh).filterKeys(ids::contains)) }
        save()
    }

    /** Releases the user should hear about; each is returned only once. */
    suspend fun takeNewReleases(): List<FollowedRelease> = mutex.withLock {
        load()
        val people = followedPeople.awaitFollowed()
        val current = merge(people, cache.value)
        val new = current.notifiable(people, cache.value.notified, today())
        if (new.isNotEmpty()) {
            val urls = current.mapTo(HashSet()) { it.movie.url }
            cache.update { it.copy(notified = (it.notified + new.map { release -> release.movie.url }).filterTo(HashSet(), urls::contains)) }
            save()
        }
        new
    }

    /** Forgets everything (used when the user logs out). */
    fun clearAll() {
        cache.value = Cache()
        file.delete()
    }

    private fun merge(people: List<FollowedPerson>, cache: Cache) =
        mergeReleases(people, cache.people.mapValues { it.value.titles }, today())

    private suspend fun load() {
        if (isLoaded) return
        withContext(ioDispatcher) {
            runCatching { json.decodeFromString<Cache>(file.readText()) }.getOrNull()
        }?.let { cache.value = it }
        isLoaded = true
    }

    private suspend fun save() = withContext(ioDispatcher) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(cache.value))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
        Unit
    }

    private companion object {
        const val PARALLELISM = 3
    }
}
