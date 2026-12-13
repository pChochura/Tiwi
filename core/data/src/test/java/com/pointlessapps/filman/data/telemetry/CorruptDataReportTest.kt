package com.pointlessapps.filman.data.telemetry

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class CorruptDataReportTest {
    private val errors = mutableListOf<Throwable>()
    private var previous: Telemetry = Telemetry.NoOp

    @Before
    fun install() {
        previous = Telemetry.instance
        Telemetry.instance = object : Telemetry {
            override fun breadcrumb(category: String, message: String, data: Map<String, String?>) = Unit
            override fun event(
                name: String,
                level: TelemetryLevel,
                tags: Map<String, String?>,
                extras: Map<String, String?>,
            ) = Unit

            override fun error(throwable: Throwable, tags: Map<String, String?>, extras: Map<String, String?>) {
                errors += throwable
            }
        }
    }

    @After
    fun restore() {
        Telemetry.instance = previous
    }

    @Test
    fun `corrupt json falls back to the default and is reported once`() {
        val result = runCatchingReporting("DataStore", "Corrupt progress data, using defaults") {
            Json.decodeFromString<List<String>>("{ not json")
        }.getOrDefault(emptyList())

        assertEquals(emptyList<String>(), result)
        assertEquals(1, errors.size)
        assertEquals(true, errors.single() is SerializationException)
    }
}
