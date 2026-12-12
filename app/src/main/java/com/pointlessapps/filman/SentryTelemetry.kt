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
import io.sentry.SentryLevel

/**
 * Sends diagnostics to GlitchTip through the Sentry SDK. Only breadcrumbs, messages, tags and extras are
 * used (GlitchTip does not support Sentry Logs or tracing). Nothing is sent while [isEnabled] is false.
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
    }

    override fun event(
        name: String,
        level: TelemetryLevel,
        tags: Map<String, String?>,
        extras: Map<String, String?>,
    ) {
        if (!isEnabled() || !throttle.allow("event:$name")) return
        Sentry.captureMessage(name) { scope ->
            scope.level = level.toSentry()
            scope.setTag("event_name", name)
            applyData(scope, tags, extras)
        }
    }

    override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) {
        if (!isEnabled()) return
        val key = "error:${throwable.javaClass.name}:${throwable.message?.take(80)}"
        if (!throttle.allow(key)) return
        Sentry.captureException(throwable) { scope ->
            scope.level = SentryLevel.ERROR
            applyData(scope, tags, extras)
        }
    }

    override fun setContext(key: String, value: String?) {
        if (!isEnabled()) return
        Sentry.setTag(key, value ?: "")
    }

    // --- AlignmentTelemetry (kept for the subtitle code) ---

    override fun breadcrumb(step: String, data: Map<String, String?>) =
        breadcrumb(ALIGNMENT_CATEGORY, step, data)

    override fun captureAttempt(outcome: String, data: Map<String, String?>) {
        if (!isEnabled()) return
        Sentry.captureMessage("Subtitle alignment: $outcome") { scope ->
            scope.level = levelFor(outcome)
            scope.setTag("outcome", outcome)
            scope.setTag("feature", "subtitle_alignment")
            applyData(scope, data.filterKeys { it in TAG_KEYS }, data.filterKeys { it !in TAG_KEYS })
        }
    }

    override fun captureError(throwable: Throwable, data: Map<String, String?>) {
        error(
            throwable,
            tags = mapOf("feature" to "subtitle_alignment") + data.filterKeys { it in TAG_KEYS },
            extras = data.filterKeys { it !in TAG_KEYS },
        )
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
