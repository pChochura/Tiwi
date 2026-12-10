package com.pointlessapps.filman.debug

import org.junit.Assert.assertEquals
import org.junit.Test

class RequestCounterTest {
    @Test
    fun countsPerHostAndTotal() {
        val counter = RequestCounter(logEvery = 0, log = {})
        counter.record("api.themoviedb.org")
        counter.record("api.themoviedb.org")
        counter.record("image.tmdb.org")
        assertEquals(3L, counter.total())
        assertEquals(mapOf("api.themoviedb.org" to 2, "image.tmdb.org" to 1), counter.snapshot())
    }

    @Test
    fun summarySortsByCountThenHost() {
        val counter = RequestCounter(logEvery = 0, log = {})
        counter.record("b.example")
        counter.record("a.example")
        counter.record("c.example")
        counter.record("c.example")
        assertEquals("requests total=4 c.example=2, a.example=1, b.example=1", counter.summary())
    }

    @Test
    fun logsEveryNthRequest() {
        val lines = mutableListOf<String>()
        val counter = RequestCounter(logEvery = 3, log = { lines += it })
        repeat(7) { counter.record("h") }
        assertEquals(listOf("requests total=3 h=3", "requests total=6 h=6"), lines)
    }

    @Test
    fun resetClearsState() {
        val counter = RequestCounter(logEvery = 0, log = {})
        counter.record("h")
        counter.reset()
        assertEquals(0L, counter.total())
        assertEquals(emptyMap<String, Int>(), counter.snapshot())
    }
}
