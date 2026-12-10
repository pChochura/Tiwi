package com.pointlessapps.filman.data.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TtlLruCacheTest {
    private var now = 0L
    private fun cache(max: Int = 10, ttl: Long = 1_000) =
        TtlLruCache<String, Int>(max, ttl, clock = { now })

    @Test
    fun `concurrent getOrLoad calls share one loader run`() = runBlocking {
        val cache = cache()
        val calls = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val loader: suspend () -> Int = { calls.incrementAndGet(); gate.await(); 42 }
        val a = async { cache.getOrLoad("k", loader = loader) }
        val b = async { cache.getOrLoad("k", loader = loader) }
        while (calls.get() == 0) kotlinx.coroutines.yield()
        gate.complete(Unit)
        assertEquals(42, withTimeout(5_000) { a.await() })
        assertEquals(42, withTimeout(5_000) { b.await() })
        assertEquals(1, calls.get())
        assertEquals(42, cache.getOrLoad("k") { error("cached") })
    }

    @Test
    fun `entries expire after ttl`() = runBlocking {
        val cache = cache(ttl = 1_000)
        cache.put("k", 1)
        now = 999
        assertEquals(1, cache["k"])
        now = 1_000
        assertNull(cache["k"])
        assertEquals(2, cache.getOrLoad("k") { 2 })
    }

    @Test
    fun `least recently used entry is evicted`() {
        val cache = cache(max = 2)
        cache.put("a", 1)
        cache.put("b", 2)
        cache["a"]
        cache.put("c", 3)
        assertNull(cache["b"])
        assertEquals(1, cache["a"])
        assertEquals(3, cache["c"])
        assertEquals(2, cache.size)
    }

    @Test
    fun `cancelling one waiter does not cancel the shared load`() = runBlocking {
        val cache = cache()
        val calls = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val loader: suspend () -> Int = { calls.incrementAndGet(); gate.await(); 7 }
        val a = async { cache.getOrLoad("k", loader = loader) }
        val b = async { cache.getOrLoad("k", loader = loader) }
        while (calls.get() == 0) kotlinx.coroutines.yield()
        a.cancelAndJoin()
        gate.complete(Unit)
        assertEquals(7, withTimeout(5_000) { b.await() })
        assertEquals(1, calls.get())
    }

    @Test
    fun `load is cancelled when the last waiter leaves and is not cached`() = runBlocking {
        val cache = cache()
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val a = async {
            cache.getOrLoad("k") {
                started.complete(Unit)
                try {
                    CompletableDeferred<Int>().await()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        started.await()
        a.cancelAndJoin()
        withTimeout(5_000) { cancelled.await() }
        assertNull(cache["k"])
        assertEquals(5, cache.getOrLoad("k") { 5 })
    }

    @Test
    fun `failures are not cached and propagate to every waiter`() = runBlocking {
        val cache = cache()
        val calls = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val failing: suspend () -> Int = { calls.incrementAndGet(); gate.await(); error("boom") }
        val a = async { runCatching { cache.getOrLoad("k", loader = failing) } }
        val b = async { runCatching { cache.getOrLoad("k", loader = failing) } }
        while (calls.get() == 0) kotlinx.coroutines.yield()
        gate.complete(Unit)
        assertTrue(a.await().isFailure)
        assertTrue(b.await().isFailure)
        assertEquals(1, calls.get())
        assertEquals(9, cache.getOrLoad("k") { 9 })
    }

    @Test
    fun `values rejected by shouldCache are returned but not stored`() = runBlocking {
        val cache = cache()
        assertEquals(0, cache.getOrLoad("k", shouldCache = { it > 0 }) { 0 })
        assertNull(cache["k"])
        assertEquals(3, cache.getOrLoad("k", shouldCache = { it > 0 }) { 3 })
        assertEquals(3, cache["k"])
    }
}
