package com.pointlessapps.filman.data.telemetry

import android.util.Log
import java.io.IOException

/**
 * Drop-in replacement for `Log.e` / `Log.w` that also feeds [Telemetry].
 *
 * - [e] with a throwable becomes an error event (offline-type [IOException]s only leave a breadcrumb).
 * - [e] without a throwable becomes a `log_error` event.
 * - [w] is always just a breadcrumb: warnings are context, not incidents.
 *
 * Messages are scrubbed of URL queries by the telemetry implementation.
 */
object Diag {
    fun e(tag: String, message: String, throwable: Throwable? = null): Int {
        val result = if (throwable != null) Log.e(tag, message, throwable) else Log.e(tag, message)
        when {
            throwable is IOException -> {
                Telemetry.instance.breadcrumb(tag, message, mapOf("type" to throwable::class.java.simpleName))
                IoFailures.record(tag, throwable)
            }

            throwable != null ->
                Telemetry.instance.error(throwable, tags = mapOf("log_tag" to tag), extras = mapOf("log_message" to message))

            else -> Telemetry.instance.event(
                "log_error",
                TelemetryLevel.ERROR,
                tags = mapOf("log_tag" to tag),
                extras = mapOf("log_message" to message),
            )
        }
        return result
    }

    fun w(tag: String, message: String, throwable: Throwable? = null): Int {
        val result = if (throwable != null) Log.w(tag, message, throwable) else Log.w(tag, message)
        Telemetry.instance.breadcrumb(
            tag,
            message,
            throwable?.let { mapOf("type" to it::class.java.simpleName) }.orEmpty(),
        )
        return result
    }
}
