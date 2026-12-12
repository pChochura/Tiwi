package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.TelemetryLevel
import com.pointlessapps.filman.utils.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LaunchHandledTelemetryTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private data class TestState(override val shared: SharedState = SharedState()) :
        StateWithShared<TestState> {
        override fun copyWithShared(shared: SharedState) = copy(shared = shared)
    }

    private object TestEvent : TiwiEvent

    private class TestViewModel : BaseViewModel<TestState, TestEvent, Unit>(TestState()) {
        var handled: Throwable? = null
        override fun handleEvent(event: TestEvent) = Unit
        override fun getAuthErrorEffect(): Unit? = null
        override fun handleError(t: Throwable) {
            handled = t
        }

        fun run(block: suspend () -> Unit) {
            launchHandled { block() }
        }
    }

    private val errors = mutableListOf<Pair<Throwable, Map<String, String?>>>()
    private val crumbs = mutableListOf<String>()

    @Before
    fun setUp() {
        Telemetry.instance = object : Telemetry {
            override fun breadcrumb(category: String, message: String, data: Map<String, String?>) {
                crumbs += "$category:$message"
            }

            override fun event(
                name: String,
                level: TelemetryLevel,
                tags: Map<String, String?>,
                extras: Map<String, String?>,
            ) = Unit

            override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) {
                errors += throwable to tags
            }
        }
    }

    @After
    fun tearDown() {
        Telemetry.instance = Telemetry.NoOp
    }

    @Test
    fun `unexpected failure is reported and still handled`() = runTest {
        val vm = TestViewModel()
        vm.run { throw IllegalStateException("boom") }

        assertEquals("boom", errors.single().first.message)
        assertEquals("TestViewModel", errors.single().second["viewmodel"])
        assertEquals("boom", vm.handled?.message)
    }

    @Test
    fun `io failure leaves only a breadcrumb`() = runTest {
        val vm = TestViewModel()
        vm.run { throw IOException("offline") }

        assertTrue(errors.isEmpty())
        assertEquals(listOf("error:io_failure"), crumbs)
        assertEquals("offline", vm.handled?.message)
    }

    @Test
    fun `cancellation is neither reported nor handled`() = runTest {
        val vm = TestViewModel()
        val started = CompletableDeferred<Unit>()
        vm.run {
            started.complete(Unit)
            throw kotlinx.coroutines.CancellationException("cancelled")
        }

        assertTrue(errors.isEmpty())
        assertEquals(null, vm.handled)
    }
}
