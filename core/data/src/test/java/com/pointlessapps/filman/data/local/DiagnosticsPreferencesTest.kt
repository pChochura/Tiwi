package com.pointlessapps.filman.data.local

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsPreferencesTest {
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true).also {
        every { it.putBoolean(any(), any()) } returns it
        every { it.putString(any(), any()) } returns it
    }
    private val prefs = mockk<SharedPreferences>()
    private val context = mockk<Context>()

    private fun create(enabled: Boolean? = null, installId: String? = null): DiagnosticsPreferences {
        every { context.applicationContext } returns context
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { prefs.edit() } returns editor
        every { prefs.getBoolean("enabled", true) } returns (enabled ?: true)
        every { prefs.getString("install_id", null) } returns installId
        val constructor = DiagnosticsPreferences::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        return constructor.newInstance(context)
    }

    @Test
    fun `defaults to enabled`() {
        assertTrue(create().enabled.value)
    }

    @Test
    fun `setEnabled persists and updates the flow`() {
        val diagnostics = create()
        diagnostics.setEnabled(false)

        assertFalse(diagnostics.enabled.value)
        verify { editor.putBoolean("enabled", false) }
    }

    @Test
    fun `install id is reused when present and generated once otherwise`() {
        assertEquals("abc", create(installId = "abc").installId)

        val generated = create(installId = null)
        val id = generated.installId
        assertEquals(id, generated.installId)
        assertEquals(36, id.length)
        verify(exactly = 1) { editor.putString("install_id", id) }
    }
}
