package com.pointlessapps.filman.ui.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UiVariantTest {
    @Before
    @After
    fun reset() = UiVariant.reset()

    @Test
    fun `default is xml`() = assertTrue(UiVariant.useXml)

    @Test
    fun `extra values map to variants`() {
        assertEquals(true, UiVariant.parseExtra("xml"))
        assertEquals(false, UiVariant.parseExtra("compose"))
        assertNull(UiVariant.parseExtra(null))
        assertNull(UiVariant.parseExtra("other"))
    }

    @Test
    fun `extra switches the session to compose and back`() {
        UiVariant.update("compose")
        assertFalse(UiVariant.useXml)
        UiVariant.update("xml")
        assertTrue(UiVariant.useXml)
    }

    @Test
    fun `missing or unknown extra keeps the current variant`() {
        UiVariant.update("compose")
        UiVariant.update(null)
        UiVariant.update("other")
        assertFalse(UiVariant.useXml)
    }
}
