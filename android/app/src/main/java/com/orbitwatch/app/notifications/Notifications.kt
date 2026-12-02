package com.orbitwatch.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.orbitwatch.app.MainActivity
import com.orbitwatch.app.R

object Notifications {
    const val CHANNEL_PASSES = "pass_alerts"
    const val CHANNEL_WEATHER = "space_weather"
    const val EXTRA_PASS_ID = "passId"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PASSES, context.getString(R.string.channel_pass_alerts), NotificationManager.IMPORTANCE_HIGH)
                .apply { description = context.getString(R.string.channel_pass_alerts_desc) },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_WEATHER, context.getString(R.string.channel_space_weather), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = context.getString(R.string.channel_space_weather_desc) },
        )
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Shows a notification that opens the app (on the pass detail screen when [passId] is given). */
    fun show(context: Context, notificationId: Int, channel: String, title: String, text: String, passId: String? = null) {
        if (!canPost(context)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            passId?.let { putExtra(EXTRA_PASS_ID, it) }
        }
        val pending = PendingIntent.getActivity(
            context, notificationId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        @Suppress("MissingPermission") // checked by canPost() above
        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }
}
