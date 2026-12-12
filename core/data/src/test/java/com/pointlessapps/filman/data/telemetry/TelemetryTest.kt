package com.pointlessapps.filman.data.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryTest {

    @Test
    fun `scrubUrls drops query and fragment but keeps surrounding text`() {
        val text = "Failed http://cdn.test/a/b.mp4?wsSecret=abc&wsTime=1 and https://x.y/z#frag (retry)"
        assertEquals("Failed http://cdn.test/a/b.mp4 and https://x.y/z (retry)", scrubUrls(text))
    }

    @Test
    fun `scrubUrls leaves text without urls untouched`() {
        assertEquals("timeout after 15s", scrubUrls("timeout after 15s"))
    }

    @Test
    fun `throttle allows up to the limit per key then blocks until the window passes`() {
        var now = 0L
        val throttle = EventThrottle(maxPerWindow = 2, windowMs = 1_000L, clock = { now })

        assertTrue(throttle.allow("a"))
        assertTrue(throttle.allow("a"))
        assertFalse(throttle.allow("a"))
        assertTrue(throttle.allow("b"))

        now = 1_000L
        assertTrue(throttle.allow("a"))
    }
}
