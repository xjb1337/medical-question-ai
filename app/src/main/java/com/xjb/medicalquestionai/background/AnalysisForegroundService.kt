package com.xjb.medicalquestionai.background

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.xjb.medicalquestionai.MedicalQuestionApplication
import java.lang.ref.WeakReference

/**
 * Keeps the process alive with a dataSync foreground notification while analysis or follow-up work
 * is running in the background. Safe against Android 12+ start restrictions and Android 15 timeouts.
 */
class AnalysisForegroundService : Service() {

    private val runtime: AnalysisRuntime
        get() = (application as MedicalQuestionApplication).analysisRuntime

    override fun onCreate() {
        super.onCreate()
        activeInstance = WeakReference(this)
    }

    override fun onDestroy() {
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        (application as? MedicalQuestionApplication)?.analysisRuntime?.onForegroundServiceDestroyed()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == AnalysisNotifications.ACTION_STOP) {
            val questionId = intent.getStringExtra(AnalysisNotifications.EXTRA_STOP_QUESTION_ID)
            val requestId = intent.getStringExtra(AnalysisNotifications.EXTRA_STOP_REQUEST_ID)
            runtime.stopFromNotification(questionId = questionId, requestId = requestId)
            if (!runtime.hasActiveWork) {
                stopForegroundAndSelf(startId)
            }
            return START_NOT_STICKY
        }

        val state = runtime.buildActiveNotificationState() ?: ActiveNotificationState(
            questionId = "",
            requestId = "",
            title = "正在解析题目",
            content = "正在同步解析状态…"
        )
        val started = promoteToForeground(state)
        if (!started || !runtime.hasActiveWork) {
            stopForegroundAndSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout reached (startId=$startId, fgsType=$fgsType)")
        runtime.onForegroundServiceTimeout()
        stopForegroundAndSelf(startId)
    }

    private fun promoteToForeground(state: ActiveNotificationState): Boolean {
        val notification = AnalysisNotifications.buildProgressNotification(this, state)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    AnalysisNotifications.PROGRESS_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(AnalysisNotifications.PROGRESS_NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            if (isStartNotAllowed(e)) {
                Log.w(TAG, "Foreground service start not allowed; continuing in application scope", e)
            } else {
                Log.w(TAG, "startForeground failed; continuing in application scope", e)
            }
            false
        }
    }

    internal fun stopForegroundAndSelf(startId: Int? = null) {
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }.onFailure { error ->
            Log.w(TAG, "stopForeground failed", error)
        }
        AnalysisNotifications.cancelProgressNotification(this)
        if (startId != null) {
            stopSelf(startId)
        } else {
            stopSelf()
        }
    }

    companion object {
        private const val TAG = "AnalysisFgService"
        @Volatile
        private var activeInstance: WeakReference<AnalysisForegroundService>? = null

        private fun isStartNotAllowed(error: Throwable): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                error.javaClass.name == ForegroundServiceStartNotAllowedException::class.java.name

        fun isRunning(): Boolean = activeInstance?.get() != null

        fun start(context: Context): Boolean {
            val appContext = context.applicationContext
            val intent = Intent(appContext, AnalysisForegroundService::class.java)
            return try {
                ContextCompat.startForegroundService(appContext, intent)
                true
            } catch (e: Exception) {
                if (isStartNotAllowed(e)) {
                    Log.w(TAG, "startForegroundService not allowed in current state; coroutine keeps running", e)
                } else {
                    Log.w(TAG, "startForegroundService failed; coroutine keeps running", e)
                }
                false
            }
        }

        fun stop(context: Context) {
            val instance = activeInstance?.get()
            if (instance != null) {
                instance.stopForegroundAndSelf()
                return
            }
            // If startForegroundService was just called and onStartCommand hasn't executed yet,
            // let onStartCommand call startForeground() first and immediately stop itself to avoid
            // ForegroundServiceDidNotStartInTimeException.
            AnalysisNotifications.cancelProgressNotification(context.applicationContext)
        }
    }
}
