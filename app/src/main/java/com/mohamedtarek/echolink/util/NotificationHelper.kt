package com.mohamedtarek.echolink.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.mohamedtarek.echolink.MainActivity
import com.mohamedtarek.echolink.R

object NotificationHelper {
    const val CHANNEL_ID = "echolink_audio_channel"
    const val HOST_NOTIF_ID = 4101
    const val LISTENER_NOTIF_ID = 4102

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "بث واستماع الصوت الأوفلاين",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "يعرض حالة بث واستقبال الصوت المباشر عبر إيكو لينك"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun buildServiceNotification(
        context: Context,
        title: String,
        subtitle: String,
        stopAction: String,
        serviceClass: Class<*>
    ): Notification {
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, serviceClass).apply {
            action = stopAction
        }
        val stopPending = PendingIntent.getService(
            context,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_wave)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, "إيقاف", stopPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }
}
