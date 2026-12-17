package com.apktrial.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.apktrial.app.data.I18n

class BuildForegroundService : Service() {
    private val channelId = "build_progress"
    private val notificationId = 7001

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "APK build progress",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        startForeground(notificationId, notification(I18n.get("build_notification_title"), I18n.get("build_preparing"), -1))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UPDATE -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: I18n.get("build_notification_title")
                val message = intent.getStringExtra(EXTRA_MESSAGE) ?: I18n.get("build_running")
                val progress = intent.getIntExtra(EXTRA_PROGRESS, -1)
                getSystemService(NotificationManager::class.java).notify(notificationId, notification(title, message, progress))
            }
            ACTION_STOP -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(title: String, message: String, progress: Int): Notification {
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), progress < 0)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.apktrial.app.BUILD_START"
        const val ACTION_UPDATE = "com.apktrial.app.BUILD_UPDATE"
        const val ACTION_STOP = "com.apktrial.app.BUILD_STOP"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_PROGRESS = "progress"
    }
}

fun Intent.updateBuildNotification(title: String, message: String, progress: Int = -1): Intent =
    putExtra(BuildForegroundService.EXTRA_TITLE, title)
        .putExtra(BuildForegroundService.EXTRA_MESSAGE, message)
        .putExtra(BuildForegroundService.EXTRA_PROGRESS, progress)
        .setAction(BuildForegroundService.ACTION_UPDATE)
