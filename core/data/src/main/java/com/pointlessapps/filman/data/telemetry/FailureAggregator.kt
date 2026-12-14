package com.pointlessapps.filman.data.telemetry

/**
 * Counts repeated failures and reports them as one summary per window, so an offline burst becomes a
 * single event instead of dozens. The window is checked on every [record]; [flush] sends what is left
 * (call it when the app goes to the background).
 */
class FailureAggregator(
    private val windowMs: Long = 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sink: (Map<String, Int>) -> Unit,
) {
    private val lock = Any()
    private val counts = HashMap<String, Int>()
    private var windowStart = 0L

    fun record(key: String) {
        val toSend: Map<String, Int>? = synchronized(lock) {
            val now = clock()
            if (counts.isEmpty()) windowStart = now
            counts[key] = (counts[key] ?: 0) + 1
            if (now - windowStart >= windowMs) drainLocked() else null
        }
        toSend?.let(sink)
    }

    fun flush() {
        val toSend = synchronized(lock) { drainLocked() }
        toSend?.let(sink)
    }

    private fun drainLocked(): Map<String, Int>? {
        if (counts.isEmpty()) return null
        val snapshot = HashMap(counts)
        counts.clear()
        return snapshot
    }
}

/** App-wide IO failure summary. Offline and timeout errors are expected, so they are aggregated, never one event each. */
object IoFailures {
    private const val MAX_LISTED = 10

    internal var aggregator = FailureAggregator { counts -> report(counts) }

    fun record(source: String, throwable: Throwable, host: String? = null) {
        aggregator.record("$source|${host.orEmpty()}|${throwable::class.java.simpleName}")
    }

    /** Counts a failure that has no exception, e.g. an HTTP 5xx response. */
    fun record(source: String, label: String, host: String? = null) {
        aggregator.record("$source|${host.orEmpty()}|$label")
    }

    fun flush() = aggregator.flush()

    internal fun report(counts: Map<String, Int>) {
        val top = counts.entries.sortedByDescending { it.value }.take(MAX_LISTED)
        val extras = HashMap<String, String?>()
        extras["total"] = counts.values.sum().toString()
        extras["distinct"] = counts.size.toString()
        top.forEachIndexed { index, (key, count) -> extras["f${index + 1}"] = "$key x$count" }
        Telemetry.instance.event("io_failures", TelemetryLevel.WARNING, extras = extras)
    }
}
