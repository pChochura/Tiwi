package com.pointlessapps.filman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationTelemetryTest {
    @Test
    fun `describes push pop replace and no change`() {
        assertEquals("push Details", NavigationTelemetry.describe(listOf("Home"), listOf("Home", "Details")))
        assertEquals("pop to Home", NavigationTelemetry.describe(listOf("Home", "Details"), listOf("Home")))
        assertEquals("replace Home with Movies", NavigationTelemetry.describe(listOf("Home"), listOf("Movies")))
        assertNull(NavigationTelemetry.describe(listOf("Home"), listOf("Home")))
        assertEquals("push Home", NavigationTelemetry.describe(emptyList(), listOf("Home")))
    }
}
