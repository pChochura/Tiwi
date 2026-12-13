package com.pointlessapps.filman.data.telemetry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineStart
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class RunCatchingReportingTest {
    private val errors = mutableListOf<Throwable>()
    private val breadcrumbs = mutableListOf<String>()
    private var previous: Telemetry = Telemetry.NoOp

    @Before
    fun install() {
        previous = Telemetry.instance
        Telemetry.instance = object : Telemetry {
            override fun breadcrumb(category: String, message: String, data: Map<String, String?>) {
                breadcrumbs += message
            }

            override fun event(
                name: String,
                level: TelemetryLevel,
                tags: Map<String, String?>,
                extras: Map<String, String?>,
            ) = Unit

            override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) {
                errors += throwable
            }
        }
    }

    @After
    fun restore() {
        Telemetry.instance = previous
    }

    @Test
    fun `success is returned untouched`() {
        assertEquals(5, runCatchingReporting("T", "m") { 5 }.getOrNull())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `failure is reported and returned`() {
        val boom = IllegalStateException("boom")
        val result = runCatchingReporting("T", "m") { throw boom }
        assertTrue(result.isFailure)
        assertEquals(listOf<Throwable>(boom), errors)
    }

    @Test
    fun `io failure is a breadcrumb not an issue`() {
        runCatchingReporting("T", "m") { throw IOException("offline") }
        assertTrue(errors.isEmpty())
        assertEquals(listOf("m"), breadcrumbs)
    }

    @Test
    fun `cancellation is rethrown and not reported`() = runBlocking {
        val job = async(start = CoroutineStart.UNDISPATCHED) {
            runCatchingReporting("T", "m") { throw CancellationException("stop") }
            awaitCancellation()
        }
        val outcome = runCatching { job.await() }
        assertTrue(outcome.exceptionOrNull() is CancellationException)
        assertTrue(errors.isEmpty())
        job.cancelAndJoin()
    }
}
