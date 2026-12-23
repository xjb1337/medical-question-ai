package com.xjb.medicalquestionai.background

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xjb.medicalquestionai.MainActivity
import com.xjb.medicalquestionai.R

data class ActiveNotificationState(
    val questionId: String,
    val requestId: String,
    val title: String,
    val content: String,
    val isCancelling: Boolean = false
)

object AnalysisNotifications {
    const val EXTRA_QUESTION_ID = "com.xjb.medicalquestionai.extra.QUESTION_ID"
    const val ACTION_STOP = "com.xjb.medicalquestionai.action.STOP_TASK"
    const val EXTRA_STOP_REQUEST_ID = "com.xjb.medicalquestionai.extra.STOP_REQUEST_ID"
    const val EXTRA_STOP_QUESTION_ID = "com.xjb.medicalquestionai.extra.STOP_QUESTION_ID"
    const val CHANNEL_PROGRESS_ID = "analysis_progress"
    const val CHANNEL_RESULT_ID = "analysis_result"
    const val PROGRESS_NOTIFICATION_ID = 1001

    private const val TAG = "AnalysisNotifications"
    private const val RESULT_NOTIFICATION_BASE_ID = 2000
    private const val STOP_REQUEST_CODE = 1002

    fun resultNotificationId(questionId: String): Int =
        RESULT_NOTIFICATION_BASE_ID + ((questionId.hashCode() and Int.MAX_VALUE) % 100_000)

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS_ID,
            context.getString(R.string.notif_channel_progress_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notif_channel_progress_desc)
            setShowBadge(false)
            enableVibration(false)
            enableLights(false)
            setSound(null, null)
        }
        val resultChannel = NotificationChannel(
            CHANNEL_RESULT_ID,
            context.getString(R.string.notif_channel_result_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notif_channel_result_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(progressChannel)
        manager.createNotificationChannel(resultChannel)
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(false)
    }

    fun buildContentPendingIntent(
        context: Context,
        questionId: String?,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!questionId.isNullOrBlank()) {
                putExtra(EXTRA_QUESTION_ID, questionId)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun buildStopPendingIntent(
        context: Context,
        questionId: String,
        requestId: String
    ): PendingIntent {
        val intent = Intent(context, AnalysisForegroundService::class.java).apply {
            action = ACTION_STOP
            putExtra(EXTRA_STOP_QUESTION_ID, questionId)
            putExtra(EXTRA_STOP_REQUEST_ID, requestId)
        }
        return PendingIntent.getService(
            context,
            STOP_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun buildProgressNotification(
        context: Context,
        state: ActiveNotificationState
    ): Notification {
        ensureChannels(context)
        val contentIntent = buildContentPendingIntent(
            context = context,
            questionId = state.questionId.takeIf { it.isNotBlank() },
            requestCode = PROGRESS_NOTIFICATION_ID
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(state.title)
            .setContentText(state.content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(state.content))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(0, 0, true)
            .setContentIntent(contentIntent)

        if (!state.isCancelling && state.questionId.isNotBlank() && state.requestId.isNotBlank()) {
            builder.addAction(
                0,
                context.getString(R.string.notif_action_stop),
                buildStopPendingIntent(context, state.questionId, state.requestId)
            )
        }
        return builder.build()
    }

    fun updateProgress(context: Context, state: ActiveNotificationState) {
        if (!canPostNotifications(context)) return
        safeNotify(context, PROGRESS_NOTIFICATION_ID, buildProgressNotification(context, state))
    }

    fun notifyResult(
        context: Context,
        questionId: String,
        title: String,
        content: String,
        isError: Boolean
    ) {
        ensureChannels(context)
        if (!canPostNotifications(context)) return
        val notificationId = resultNotificationId(questionId)
        val icon = if (isError) {
            android.R.drawable.stat_notify_error
        } else {
            android.R.drawable.ic_dialog_info
        }
        val category = if (isError) {
            NotificationCompat.CATEGORY_ERROR
        } else {
            NotificationCompat.CATEGORY_STATUS
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_RESULT_ID)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(category)
            .setContentIntent(buildContentPendingIntent(context, questionId, notificationId))
            .build()
        safeNotify(context, notificationId, notification)
    }

    fun cancelResultNotification(context: Context, questionId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(resultNotificationId(questionId))
        }.onFailure { error ->
            Log.w(TAG, "cancelResultNotification failed", error)
        }
    }

    fun cancelProgressNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(PROGRESS_NOTIFICATION_ID)
        }.onFailure { error ->
            Log.w(TAG, "cancelProgressNotification failed", error)
        }
    }

    private fun safeNotify(context: Context, notificationId: Int, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "POST_NOTIFICATIONS denied while notifying id=$notificationId", e)
        } catch (e: Exception) {
            Log.w(TAG, "notify failed id=$notificationId", e)
        }
    }
}
