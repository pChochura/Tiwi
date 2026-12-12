package com.pointlessapps.filman

import com.pointlessapps.filman.data.api.AlignmentOutcome
import com.pointlessapps.filman.data.api.AlignmentTelemetry
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryLevel

/**
 * Sends alignment telemetry to GlitchTip through the Sentry SDK. Only breadcrumbs, messages, tags and
 * extras are used (GlitchTip does not support Sentry Logs or tracing). Callers must redact URLs first.
 */
class SentryAlignmentTelemetry : AlignmentTelemetry {

    override fun breadcrumb(step: String, data: Map<String, String?>) {
        val crumb = Breadcrumb().apply {
            category = CATEGORY
            message = step
            level = SentryLevel.INFO
            data.forEach { (key, value) -> if (value != null) setData(key, value) }
        }
        Sentry.addBreadcrumb(crumb)
    }

    override fun captureAttempt(outcome: String, data: Map<String, String?>) {
        Sentry.captureMessage("Subtitle alignment: $outcome") { scope ->
            scope.level = levelFor(outcome)
            scope.setTag("outcome", outcome)
            scope.setTag("feature", "subtitle_alignment")
            applyData(scope, data)
        }
    }

    override fun captureError(throwable: Throwable, data: Map<String, String?>) {
        Sentry.captureException(throwable) { scope ->
            scope.level = SentryLevel.ERROR
            scope.setTag("feature", "subtitle_alignment")
            applyData(scope, data)
        }
    }

    private fun applyData(scope: io.sentry.IScope, data: Map<String, String?>) {
        data.forEach { (key, value) ->
            if (value == null) return@forEach
            if (key in TAG_KEYS) scope.setTag(key, value) else scope.setExtra(key, value)
        }
    }

    companion object {
        private const val CATEGORY = "subtitles"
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
