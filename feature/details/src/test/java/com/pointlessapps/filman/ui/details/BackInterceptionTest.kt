package com.pointlessapps.filman.ui.details

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackInterceptionTest {
    @Test
    fun `does not intercept while loading even with a stale scroll position`() {
        assertFalse(shouldInterceptBack(isLoading = true, isPosterSectionVisible = false))
    }

    @Test
    fun `intercepts when content is loaded and scrolled down`() {
        assertTrue(shouldInterceptBack(isLoading = false, isPosterSectionVisible = false))
    }

    @Test
    fun `does not intercept when poster section is visible`() {
        assertFalse(shouldInterceptBack(isLoading = false, isPosterSectionVisible = true))
    }
}
