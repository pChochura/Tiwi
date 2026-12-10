package com.pointlessapps.filman.data.cache

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Thread-safe LRU cache with a per-entry time to live and in-flight de-duplication of loads.
 *
 * - At most [maxEntries] values are kept; the least recently used one is evicted first.
 * - A value older than [ttlMs] (measured with [clock]) is treated as missing.
 * - [getOrLoad] shares one load per key between concurrent callers. The load runs in [scope]
 *   (a supervisor scope owned by the cache), so one caller's cancellation does not cancel it for
 *   the others. It is cancelled only when no caller is waiting any more.
 * - Failed or cancelled loads are never cached.
 */
class TtlLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(ttlMs > 0) { "ttlMs must be positive" }
    }

    private class Entry<V>(val value: V, val storedAt: Long)

    private class Flight<V>(val deferred: Deferred<V>) {
        var waiters = 0
    }

    private val lock = Any()
    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > maxEntries
    }
    private val inFlight = HashMap<K, Flight<V>>()

    val size: Int get() = synchronized(lock) { entries.size }

    operator fun get(key: K): V? = synchronized(lock) { getLocked(key) }

    fun put(key: K, value: V) {
        synchronized(lock) { entries[key] = Entry(value, clock()) }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    /**
     * Returns the cached value or runs [loader] (once per key, however many callers wait).
     * Values rejected by [shouldCache] are returned to the waiting callers but not stored.
     */
    suspend fun getOrLoad(
        key: K,
        shouldCache: (V) -> Boolean = { true },
        loader: suspend () -> V,
    ): V {
        var cached: V? = null
        var flight: Flight<V>? = null
        var created = false
        synchronized(lock) {
            cached = getLocked(key)
            if (cached == null) {
                val existing = inFlight[key]
                flight = existing ?: Flight(
                    scope.async(start = CoroutineStart.LAZY) {
                        val value = loader()
                        synchronized(lock) {
                            if (shouldCache(value)) entries[key] = Entry(value, clock())
                        }
                        value
                    },
                ).also {
                    inFlight[key] = it
                    created = true
                }
                flight!!.waiters++
            }
        }
        cached?.let { return it }

        val current = flight!!
        if (created) {
            current.deferred.invokeOnCompletion {
                synchronized(lock) { if (inFlight[key] === current) inFlight.remove(key) }
            }
            current.deferred.start()
        }
        try {
            return current.deferred.await()
        } finally {
            val cancelLoad = synchronized(lock) {
                current.waiters--
                (current.waiters == 0 && !current.deferred.isCompleted).also { abandon ->
                    if (abandon && inFlight[key] === current) inFlight.remove(key)
                }
            }
            if (cancelLoad) current.deferred.cancel(CancellationException("No callers waiting"))
        }
    }

    private fun getLocked(key: K): V? {
        val entry = entries[key] ?: return null
        if (clock() - entry.storedAt >= ttlMs) {
            entries.remove(key)
            return null
        }
        return entry.value
    }
}
