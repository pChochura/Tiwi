package com.pointlessapps.filman.data.telemetry

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class TelemetryLevel { INFO, WARNING, ERROR }

/**
 * App-wide diagnostics facade. `core:data` has no tracker dependency, so the app installs the real
 * implementation in [Telemetry.instance]. The default does nothing.
 *
 * Rules for callers: never pass raw video URLs (use [com.pointlessapps.filman.data.api.redactUrl]), never
 * pass credentials, names or e-mail addresses.
 */
interface Telemetry {
    /** Cheap trail entry that is attached to the next [event] or [error]. */
    fun breadcrumb(category: String, message: String, data: Map<String, String?> = emptyMap())

    /** A standalone event worth counting (not a crash). */
    fun event(
        name: String,
        level: TelemetryLevel = TelemetryLevel.INFO,
        tags: Map<String, String?> = emptyMap(),
        extras: Map<String, String?> = emptyMap(),
    )

    fun error(
        throwable: Throwable,
        tags: Map<String, String?> = emptyMap(),
        extras: Map<String, String?> = emptyMap(),
    )

    /** Sets a tag that is attached to every following event, e.g. the current screen. Null clears it. */
    fun setContext(key: String, value: String?) = Unit

    object NoOp : Telemetry {
        override fun breadcrumb(category: String, message: String, data: Map<String, String?>) = Unit
        override fun event(
            name: String,
            level: TelemetryLevel,
            tags: Map<String, String?>,
            extras: Map<String, String?>,
        ) = Unit

        override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) =
            Unit
    }

    companion object {
        @Volatile
        var instance: Telemetry = NoOp
    }
}

private val URL_REGEX = Regex("""https?://[^\s"'<>)\]]+""", RegexOption.IGNORE_CASE)

/**
 * Removes query strings and fragments from every URL found in [text], so signed tokens never leave the
 * device even when they sit inside an exception message.
 */
fun scrubUrls(text: String): String =
    URL_REGEX.replace(text) { match ->
        match.value.substringBefore('?').substringBefore('#')
    }

/**
 * Allows at most [maxPerWindow] events per [key] within [windowMs], so a failure loop cannot burn the quota.
 */
class EventThrottle(
    private val maxPerWindow: Int = 5,
    private val windowMs: Long = 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val hits = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val dropped = ConcurrentHashMap<String, AtomicInteger>()

    fun allow(key: String): Boolean {
        val now = clock()
        val queue = hits.getOrPut(key) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && now - queue.first() >= windowMs) queue.removeFirst()
            if (queue.size >= maxPerWindow) {
                dropped.getOrPut(key) { AtomicInteger() }.incrementAndGet()
                return false
            }
            queue.addLast(now)
            return true
        }
    }

    /** Number of events for [key] that [allow] rejected since the last call. Report it with the next sent event. */
    fun takeDropped(key: String): Int = dropped[key]?.getAndSet(0) ?: 0
}
