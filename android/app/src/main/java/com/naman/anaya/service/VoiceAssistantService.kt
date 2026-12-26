package com.naman.anaya.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.naman.anaya.MainActivity
import com.naman.anaya.R
import com.naman.anaya.logging.AnayaLogger
import com.naman.anaya.logging.LogCategory
import com.naman.anaya.logging.LogLevel

/**
 * Foreground service started ONLY when Naman explicitly connects a Live voice session.
 * Displays a persistent notification with an explicit Stop Listening action button.
 */
class VoiceAssistantService : Service() {
    companion object {
        const val CHANNEL_ID = "anaya_voice_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.naman.anaya.ACTION_START"
        const val ACTION_STOP = "com.naman.anaya.ACTION_STOP"
        const val BROADCAST_STOP = "com.naman.anaya.BROADCAST_STOP"
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AnayaLogger.log(LogLevel.INFO, LogCategory.SYSTEM, "User stopped listening via notification")
            sendBroadcast(Intent(BROADCAST_STOP).setPackage(packageName))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        AnayaLogger.log(LogLevel.OK, LogCategory.SYSTEM, "Microphone foreground service started")
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        AnayaLogger.log(LogLevel.INFO, LogCategory.SYSTEM, "Microphone foreground service stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.voice_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.voice_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VoiceAssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_listening_title))
            .setContentText(getString(R.string.notification_listening_text))
            .setSmallIcon(R.drawable.ic_stat_anaya)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.notification_stop_action),
                stopIntent
            )
            .build()
    }
}
