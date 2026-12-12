package com.pointlessapps.filman

import com.pointlessapps.filman.data.api.AlignmentOutcome
import io.sentry.SentryLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class SentryTelemetryTest {

    @Test
    fun `maps outcomes to sentry levels`() {
        assertEquals(SentryLevel.INFO, SentryTelemetry.levelFor(AlignmentOutcome.SUCCESS))
        assertEquals(SentryLevel.WARNING, SentryTelemetry.levelFor(AlignmentOutcome.LOW_CONFIDENCE))
        assertEquals(SentryLevel.WARNING, SentryTelemetry.levelFor(AlignmentOutcome.NO_REFERENCE))
        assertEquals(SentryLevel.WARNING, SentryTelemetry.levelFor(AlignmentOutcome.NO_SUBTITLE_CONTENT))
        assertEquals(SentryLevel.ERROR, SentryTelemetry.levelFor(AlignmentOutcome.SEARCH_ERROR))
        assertEquals(SentryLevel.ERROR, SentryTelemetry.levelFor(AlignmentOutcome.ERROR))
    }
}
