package com.pointlessapps.filman

import com.pointlessapps.filman.data.api.AlignmentOutcome
import io.sentry.SentryLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class SentryAlignmentTelemetryTest {

    @Test
    fun `maps outcomes to sentry levels`() {
        assertEquals(SentryLevel.INFO, SentryAlignmentTelemetry.levelFor(AlignmentOutcome.SUCCESS))
        assertEquals(SentryLevel.WARNING, SentryAlignmentTelemetry.levelFor(AlignmentOutcome.LOW_CONFIDENCE))
        assertEquals(SentryLevel.WARNING, SentryAlignmentTelemetry.levelFor(AlignmentOutcome.NO_REFERENCE))
        assertEquals(SentryLevel.WARNING, SentryAlignmentTelemetry.levelFor(AlignmentOutcome.NO_SUBTITLE_CONTENT))
        assertEquals(SentryLevel.ERROR, SentryAlignmentTelemetry.levelFor(AlignmentOutcome.SEARCH_ERROR))
        assertEquals(SentryLevel.ERROR, SentryAlignmentTelemetry.levelFor(AlignmentOutcome.ERROR))
    }
}
