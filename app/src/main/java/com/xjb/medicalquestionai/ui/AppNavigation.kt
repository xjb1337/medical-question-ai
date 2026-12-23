package com.xjb.medicalquestionai.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.xjb.medicalquestionai.MainViewModel
import com.xjb.medicalquestionai.data.update.UpdateViewModel
import com.xjb.medicalquestionai.ui.components.GlobalTaskCapsule
import com.xjb.medicalquestionai.ui.components.UpdateAvailablePrompt
import com.xjb.medicalquestionai.ui.components.UpdateProgressDialog
import com.xjb.medicalquestionai.ui.screens.CameraScreen
import com.xjb.medicalquestionai.ui.screens.HistoryScreen
import com.xjb.medicalquestionai.ui.screens.NewQuestionScreen
import com.xjb.medicalquestionai.ui.screens.ResultScreen
import com.xjb.medicalquestionai.ui.screens.SettingsScreen

private data class BottomDestination(
    val route: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector
)

private val bottomDestinations = listOf(
    BottomDestination("home", "拍题", Icons.Outlined.CameraAlt, Icons.Filled.CameraAlt),
    BottomDestination("history", "题库", Icons.Outlined.History, Icons.Filled.History),
    BottomDestination("settings", "设置", Icons.Outlined.Settings, Icons.Filled.Settings)
)

@Composable
fun MedicalQuestionApp(
    viewModel: MainViewModel = viewModel(),
    updateViewModel: UpdateViewModel = viewModel(),
    navController: NavHostController = rememberNavController(),
    pendingQuestionId: String? = null,
    onDeepLinkConsumed: () -> Unit = {}
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute == "home" || currentRoute == "history" || currentRoute == "settings"
    val updateState by updateViewModel.state.collectAsStateWithLifecycle()
    val isAnalyzing by viewModel.isAnalyzing.collectAsStateWithLifecycle()
    val followUpSendingIds by viewModel.followUpSendingIds.collectAsStateWithLifecycle()
    val taskBanner by viewModel.taskBanner.collectAsStateWithLifecycle()
    val analysisElapsedMs by viewModel.analysisElapsedMs.collectAsStateWithLifecycle()
    val hasActiveWork = isAnalyzing || followUpSendingIds.isNotEmpty()
    val lifecycleOwner = LocalLifecycleOwner.current
    var appResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    // Register only while foregrounded; produceState disposal releases the callback.
    val networkOnline by produceState(false, appResumed, updateViewModel) {
        if (appResumed) updateViewModel.connectivity.collect { value = it }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appResumed = true
                updateViewModel.onAppResumed()
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                appResumed = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(appResumed, hasActiveWork, currentRoute, networkOnline, updateState.status) {
        if (appResumed && !hasActiveWork) updateViewModel.autoCheckIfDue()
    }
    LaunchedEffect(pendingQuestionId, currentRoute) {
        val targetId = pendingQuestionId?.trim()?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        if (navController.openResultFromDeepLink(targetId)) {
            onDeepLinkConsumed()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GlobalTaskCapsule(
                        banner = taskBanner,
                        fallbackElapsedMs = analysisElapsedMs,
                        onOpen = { clicked ->
                            if (!clicked.isActive) {
                                viewModel.dismissTaskBanner()
                            }
                            navController.openResultFromDeepLink(clicked.questionId)
                        },
                        onStop = viewModel::stopTaskBanner,
                        onDismiss = viewModel::dismissTaskBanner
                    )
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        bottomDestinations.forEach { destination ->
                            NavigationBarItem(
                                selected = currentRoute == destination.route,
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                onClick = {
                                    navController.openTopLevel(destination.route)
                                },
                                icon = {
                                    val selected = currentRoute == destination.route
                                    Icon(
                                        if (selected) destination.selectedIcon else destination.icon,
                                        contentDescription = null
                                    )
                                },
                                label = { Text(destination.label) }
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = "home",
            modifier = Modifier.padding(padding),
            enterTransition = { fadeIn(animationSpec = tween(180)) },
            exitTransition = { fadeOut(animationSpec = tween(140)) }
        ) {
            composable("home") {
                NewQuestionScreen(viewModel = viewModel, navController = navController)
            }
            composable(
                route = "camera?source={source}&sessionId={sessionId}",
                arguments = listOf(
                    navArgument("source") {
                        type = NavType.StringType
                        defaultValue = "home"
                    },
                    navArgument("sessionId") {
                        type = NavType.StringType
                        defaultValue = ""
                    }
                ),
                enterTransition = { slideInVertically(tween(220)) { it / 4 } + fadeIn(tween(180)) },
                exitTransition = { slideOutVertically(tween(180)) { it / 4 } + fadeOut(tween(140)) }
            ) { entry ->
                CameraScreen(
                    viewModel = viewModel,
                    navController = navController,
                    source = entry.arguments?.getString("source").orEmpty(),
                    sessionId = entry.arguments?.getString("sessionId").orEmpty()
                )
            }
            composable("history") {
                HistoryScreen(viewModel = viewModel, navController = navController)
            }
            composable("settings") {
                SettingsScreen(
                    viewModel = viewModel,
                    updateViewModel = updateViewModel
                )
            }
            composable(
                route = "result/{questionId}",
                arguments = listOf(navArgument("questionId") { type = NavType.StringType }),
                enterTransition = { slideInHorizontally(tween(220)) { it / 5 } + fadeIn(tween(180)) },
                popExitTransition = { slideOutHorizontally(tween(180)) { it / 5 } + fadeOut(tween(140)) }
            ) { entry ->
                ResultScreen(
                    viewModel = viewModel,
                    navController = navController,
                    questionId = entry.arguments?.getString("questionId").orEmpty()
                )
            }
        }

        if (showBottomBar && !hasActiveWork) {
            UpdateAvailablePrompt(
                state = updateState,
                onDownload = updateViewModel::download,
                onIgnoreVersion = updateViewModel::ignoreCurrentVersion,
                onDismiss = updateViewModel::dismissPrompt
            )
            UpdateProgressDialog(
                state = updateState,
                updateViewModel = updateViewModel,
                onDismiss = updateViewModel::dismissProgress,
                canInstall = !hasActiveWork
            )
        }
    }
}
