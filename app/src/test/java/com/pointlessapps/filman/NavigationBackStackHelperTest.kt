package com.pointlessapps.filman

import androidx.compose.runtime.mutableStateListOf
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationBackStackHelperTest {

    @Test
    fun `finishing onboarding as the only route goes home`() {
        val stack = mutableStateListOf<Route>(Route.Onboarding)
        stack.navigateToRoute(null)
        assertEquals(listOf<Route>(Route.Home), stack.toList())
    }

    @Test
    fun `finishing onboarding pops back to the previous route`() {
        val stack = mutableStateListOf<Route>(Route.Movies, Route.Onboarding)
        stack.navigateToRoute(null)
        assertEquals(listOf<Route>(Route.Movies), stack.toList())
    }

    @Test
    fun `onboarding is not stacked twice`() {
        val stack = mutableStateListOf<Route>(Route.Home, Route.Onboarding)
        stack.navigateToRoute(Route.Onboarding)
        assertEquals(listOf(Route.Home, Route.Onboarding), stack.toList())
    }
}
