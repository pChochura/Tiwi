package com.pointlessapps.filman

import androidx.compose.runtime.snapshots.SnapshotStateList

internal fun SnapshotStateList<Route>.navigateToRoute(route: Route?) {
    if (route == null) {
        if (size == 1 && last() is Route.Onboarding) {
            // Onboarding replaced the only route (login before it was replaced too): go home
            set(0, Route.Home)
            return
        }
        if (size > 1) {
            removeLastOrNull()
        }
        return
    }

    if (route is Route.Onboarding && lastOrNull() is Route.Onboarding) return

    var routeToAdd = route
    if (routeToAdd is Route.Details && routeToAdd.replaceCurrentRoute) {
        if (size > 1) {
            removeLastOrNull()
        }
    } else if (routeToAdd is Route.Login) {
        val currentRoute = lastOrNull()
        if (currentRoute is Route.Login) {
            return
        }
        if (currentRoute != null) {
            routeToAdd = routeToAdd.copy(
                returnRoute = routeToAdd.returnRoute ?: currentRoute,
            )
            if (routeToAdd.replaceCurrentRoute) {
                removeLastOrNull()
            }
        }
    } else if (lastOrNull() is Route.Onboarding) {
        removeLastOrNull()
    } else if (lastOrNull() is Route.Login) {
        val loginRoute = last() as Route.Login
        removeLastOrNull()

        if (!loginRoute.replaceCurrentRoute && lastOrNull() == routeToAdd) {
            return
        }
    }

    add(routeToAdd)
}

internal fun SnapshotStateList<Route>.navigateToTabRoute(route: Route) {
    removeAll { it.showNavigationBar }
    add(route)
}
