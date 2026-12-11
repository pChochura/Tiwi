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
    fun `default is compose`() = assertFalse(UiVariant.useXml)

    @Test
    fun `extra values map to variants`() {
        assertEquals(true, UiVariant.parseExtra("xml"))
        assertEquals(false, UiVariant.parseExtra("compose"))
        assertNull(UiVariant.parseExtra(null))
        assertNull(UiVariant.parseExtra("other"))
    }

    @Test
    fun `saved choice applies`() {
        UiVariant.setSaved(true)
        assertTrue(UiVariant.useXml)
    }

    @Test
    fun `extra overrides the saved choice`() {
        UiVariant.setSaved(true)
        UiVariant.update("compose")
        assertFalse(UiVariant.useXml)
        UiVariant.setSaved(false)
        UiVariant.update("xml")
        assertTrue(UiVariant.useXml)
    }

    @Test
    fun `missing or unknown extra keeps the current choice`() {
        UiVariant.update("xml")
        UiVariant.update(null)
        UiVariant.update("other")
        assertTrue(UiVariant.useXml)
    }

    @Test
    fun `selecting in settings replaces the session override`() {
        UiVariant.update("xml")
        UiVariant.select(false)
        assertFalse(UiVariant.useXml)
    }
}
