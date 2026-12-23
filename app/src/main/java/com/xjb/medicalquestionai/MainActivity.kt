package com.xjb.medicalquestionai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.medicalquestionai.background.AnalysisNotifications
import com.xjb.medicalquestionai.ui.MedicalQuestionApp
import com.xjb.medicalquestionai.ui.theme.MedicalQuestionAiTheme

class MainActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()
    private var pendingQuestionId by mutableStateOf<String?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Denial never blocks analysis; users can re-enable notifications from Settings.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingQuestionId = extractQuestionId(intent)
        setContent {
            val settings by mainViewModel.settings.collectAsStateWithLifecycle()
            val isAnalyzing by mainViewModel.isAnalyzing.collectAsStateWithLifecycle()

            LaunchedEffect(isAnalyzing) {
                if (isAnalyzing) {
                    maybeRequestNotificationPermissionOnce()
                }
            }

            MedicalQuestionAiTheme(themeMode = settings.themeMode) {
                MedicalQuestionApp(
                    viewModel = mainViewModel,
                    pendingQuestionId = pendingQuestionId,
                    onDeepLinkConsumed = ::consumePendingQuestionId
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractQuestionId(intent)?.let { questionId ->
            pendingQuestionId = questionId
        }
    }

    override fun onStart() {
        super.onStart()
        mainViewModel.setAppInForeground(true)
    }

    override fun onResume() {
        super.onResume()
        mainViewModel.setAppInForeground(true)
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            mainViewModel.setAppInForeground(false)
        }
        super.onStop()
    }

    private fun extractQuestionId(intent: Intent?): String? =
        intent?.getStringExtra(AnalysisNotifications.EXTRA_QUESTION_ID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun consumePendingQuestionId() {
        pendingQuestionId = null
        intent?.removeExtra(AnalysisNotifications.EXTRA_QUESTION_ID)
    }

    private fun maybeRequestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val prefs = getSharedPreferences(NOTIFICATION_PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false)) return
        prefs.edit().putBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, true).apply()
        runCatching {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private companion object {
        const val NOTIFICATION_PREFS_NAME = "notification_permission_prefs"
        const val KEY_NOTIFICATION_PERMISSION_REQUESTED = "post_notifications_requested"
    }
}
