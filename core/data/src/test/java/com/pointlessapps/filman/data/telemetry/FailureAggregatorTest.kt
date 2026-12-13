package com.pointlessapps.filman.data.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FailureAggregatorTest {
    private var now = 1_000L
    private val sent = mutableListOf<Map<String, Int>>()
    private val aggregator = FailureAggregator(windowMs = 60_000L, clock = { now }) { sent += it }

    @Test
    fun `failures inside a window are counted and sent once`() {
        repeat(3) { aggregator.record("a") }
        aggregator.record("b")
        assertTrue(sent.isEmpty())

        now += 60_000L
        aggregator.record("a")

        assertEquals(1, sent.size)
        assertEquals(mapOf("a" to 4, "b" to 1), sent.single())
    }

    @Test
    fun `flush sends the remainder and an empty flush sends nothing`() {
        aggregator.flush()
        assertTrue(sent.isEmpty())

        aggregator.record("a")
        aggregator.flush()
        aggregator.flush()

        assertEquals(listOf(mapOf("a" to 1)), sent)
    }

    @Test
    fun `report becomes one event with counts`() {
        val events = mutableListOf<Pair<String, Map<String, String?>>>()
        val previous = Telemetry.instance
        Telemetry.instance = object : Telemetry {
            override fun breadcrumb(category: String, message: String, data: Map<String, String?>) = Unit
            override fun event(
                name: String,
                level: TelemetryLevel,
                tags: Map<String, String?>,
                extras: Map<String, String?>,
            ) {
                events += name to extras
            }

            override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) = Unit
        }
        try {
            IoFailures.report(mapOf("TmdbApiClient|host|UnknownHostException" to 7, "x||IOException" to 1))
        } finally {
            Telemetry.instance = previous
        }

        val (name, extras) = events.single()
        assertEquals("io_failures", name)
        assertEquals("8", extras["total"])
        assertEquals("TmdbApiClient|host|UnknownHostException x7", extras["f1"])
    }
}
