package com.xjb.medicalquestionai.ui

import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination

/** Use one saved stack per tab, including shortcuts outside the bottom bar. */
fun NavController.openTopLevel(route: String) {
    if (currentDestination?.route == route) return
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Ignore another tap while the current destination is entering or leaving. */
fun NavController.openDetail(route: String) {
    if (currentBackStackEntry?.lifecycle?.currentState != Lifecycle.State.RESUMED) return
    navigate(route) { launchSingleTop = true }
}

/**
 * Safely opens `result/{questionId}` from a notification deep link or the global task capsule.
 * Returns false if the NavHost graph is not ready or the ID is blank so callers can retry later.
 */
fun NavController.openResultFromDeepLink(questionId: String): Boolean {
    val targetId = questionId.trim()
    if (targetId.isEmpty()) return false
    val currentEntry = currentBackStackEntry ?: return false
    val currentRoute = currentEntry.destination.route
    val currentQuestionId = currentEntry.arguments?.getString("questionId")
    if (currentRoute == "result/{questionId}" && currentQuestionId == targetId) {
        return true
    }
    navigate("result/${Uri.encode(targetId)}") {
        if (currentRoute == "result/{questionId}") {
            popUpTo("result/{questionId}") { inclusive = true }
        }
        launchSingleTop = true
    }
    return true
}

fun NavController.returnFromDetail() {
    if (!popBackStack()) openTopLevel("home")
}
