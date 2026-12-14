package com.pointlessapps.filman

import com.pointlessapps.filman.data.api.AlignmentOutcome
import com.pointlessapps.filman.data.api.AlignmentTelemetry
import com.pointlessapps.filman.data.telemetry.EventThrottle
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.TelemetryLevel
import com.pointlessapps.filman.data.telemetry.scrubUrls
import io.sentry.Breadcrumb
import io.sentry.IScope
import io.sentry.Sentry
import io.sentry.SentryAttributes
import io.sentry.SentryLevel
import io.sentry.SentryLogLevel
import io.sentry.logger.SentryLogParameters

/**
 * Sends diagnostics to Rustrak through the Sentry SDK: breadcrumbs, messages, tags, extras and structured
 * logs (Rustrak's Logs view). Every breadcrumb, event and error is also written as a log line so the
 * whole stream can be searched. Tracing is not used. Nothing is sent while [isEnabled] is false.
 */
class SentryTelemetry(
    private val isEnabled: () -> Boolean = { true },
    private val throttle: EventThrottle = EventThrottle(),
) : Telemetry, AlignmentTelemetry {

    override fun breadcrumb(category: String, message: String, data: Map<String, String?>) {
        if (!isEnabled()) return
        val crumb = Breadcrumb().apply {
            this.category = category
            this.message = scrubUrls(message)
            level = SentryLevel.INFO
            data.forEach { (key, value) -> if (value != null) setData(key, scrubUrls(value)) }
        }
        Sentry.addBreadcrumb(crumb)
        log(SentryLogLevel.INFO, "$category: $message", data + ("category" to category))
    }

    override fun event(
        name: String,
        level: TelemetryLevel,
        tags: Map<String, String?>,
        extras: Map<String, String?>,
    ) {
        if (!isEnabled()) return
        log(level.toLog(), name, tags + extras + ("event_name" to name))
        val key = "event:$name"
        if (!throttle.allow(key)) return
        val dropped = throttle.takeDropped(key)
        Sentry.captureMessage(name) { scope ->
            scope.level = level.toSentry()
            scope.setTag("event_name", name)
            applyData(scope, tags, withDropped(extras, dropped))
        }
    }

    override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) {
        if (!isEnabled()) return
        log(
            SentryLogLevel.ERROR,
            "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty().take(200)}",
            tags + extras + ("exception" to throwable.javaClass.name),
        )
        val key = "error:${throwable.javaClass.name}:${throwable.message?.take(80)}"
        if (!throttle.allow(key)) return
        val dropped = throttle.takeDropped(key)
        Sentry.captureException(throwable) { scope ->
            scope.level = SentryLevel.ERROR
            applyData(scope, tags, withDropped(extras, dropped))
        }
    }

    private fun withDropped(extras: Map<String, String?>, dropped: Int): Map<String, String?> =
        if (dropped > 0) extras + ("dropped_since_last" to dropped.toString()) else extras

    override fun setContext(key: String, value: String?) {
        if (!isEnabled()) return
        Sentry.setTag(key, value ?: "")
    }

    // --- AlignmentTelemetry (kept for the subtitle code) ---

    override fun breadcrumb(step: String, data: Map<String, String?>) =
        breadcrumb(ALIGNMENT_CATEGORY, step, data)

    override fun captureAttempt(outcome: String, data: Map<String, String?>) {
        if (!isEnabled()) return
        log(levelFor(outcome).let { if (it == SentryLevel.INFO) SentryLogLevel.INFO else if (it == SentryLevel.WARNING) SentryLogLevel.WARN else SentryLogLevel.ERROR }, "Subtitle alignment: $outcome", data + ("outcome" to outcome))
        // A successful alignment is context for later errors, not an incident.
        if (levelFor(outcome) == SentryLevel.INFO) {
            breadcrumb(ALIGNMENT_CATEGORY, "outcome_$outcome", data)
            return
        }
        val key = "alignment:$outcome"
        if (!throttle.allow(key)) return
        val dropped = throttle.takeDropped(key)
        Sentry.captureMessage("Subtitle alignment: $outcome") { scope ->
            scope.level = levelFor(outcome)
            scope.setTag("outcome", outcome)
            scope.setTag("feature", "subtitle_alignment")
            applyData(
                scope,
                data.filterKeys { it in TAG_KEYS },
                withDropped(data.filterKeys { it !in TAG_KEYS }, dropped),
            )
        }
    }

    override fun captureError(throwable: Throwable, data: Map<String, String?>) {
        error(
            throwable,
            tags = mapOf("feature" to "subtitle_alignment") + data.filterKeys { it in TAG_KEYS },
            extras = data.filterKeys { it !in TAG_KEYS },
        )
    }

    private fun log(level: SentryLogLevel, message: String, data: Map<String, String?>) {
        val attributes = HashMap<String, Any>()
        data.forEach { (key, value) -> if (value != null) attributes[key] = scrubUrls(value) }
        val params = SentryLogParameters.create(SentryAttributes.fromMap(attributes)).apply {
            isMessageAlreadyFormatted = true
        }
        Sentry.logger().log(level, params, scrubUrls(message))
    }

    private fun TelemetryLevel.toLog() = when (this) {
        TelemetryLevel.INFO -> SentryLogLevel.INFO
        TelemetryLevel.WARNING -> SentryLogLevel.WARN
        TelemetryLevel.ERROR -> SentryLogLevel.ERROR
    }

    private fun applyData(scope: IScope, tags: Map<String, String?>, extras: Map<String, String?>) {
        tags.forEach { (key, value) -> if (value != null) scope.setTag(key, scrubUrls(value)) }
        extras.forEach { (key, value) -> if (value != null) scope.setExtra(key, scrubUrls(value)) }
    }

    private fun TelemetryLevel.toSentry() = when (this) {
        TelemetryLevel.INFO -> SentryLevel.INFO
        TelemetryLevel.WARNING -> SentryLevel.WARNING
        TelemetryLevel.ERROR -> SentryLevel.ERROR
    }

    companion object {
        private const val ALIGNMENT_CATEGORY = "subtitles"
        private val TAG_KEYS = setOf("provider", "trigger", "host", "step", "reference_source")

        fun levelFor(outcome: String): SentryLevel = when (outcome) {
            AlignmentOutcome.SUCCESS -> SentryLevel.INFO
            AlignmentOutcome.LOW_CONFIDENCE,
            AlignmentOutcome.NO_REFERENCE,
            AlignmentOutcome.NO_SUBTITLE_CONTENT,
            -> SentryLevel.WARNING

            else -> SentryLevel.ERROR
        }
    }
}
