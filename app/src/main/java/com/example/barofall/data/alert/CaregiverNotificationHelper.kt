package com.example.barofall.data.alert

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
import com.example.barofall.MainActivity
import com.example.barofall.data.network.IncomingFallAlert
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Displays high-priority Android notifications on the caregiver device when a LAN [IncomingFallAlert] arrives.
 */
class CaregiverNotificationHelper(private val context: Context) {

    init {
        ensureChannel()
    }

    fun showIncomingFallAlert(incoming: IncomingFallAlert) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val timeText = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            .format(Date(incoming.alert.timestampMs))
        val altText = "%.2f m".format(incoming.alert.relativeAltitudeM)
        val confPct = (incoming.alert.confidence * 100).toInt()

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("跌倒警示：${incoming.alert.senderName}")
            .setContentText("時間 $timeText | 相對高度 $altText | 信心度 $confPct%")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "收到來自 ${incoming.alert.senderName} (${incoming.senderIp}) 的跌倒警示！\n" +
                        "時間：$timeText\n" +
                        "相對地面高度 Δh：$altText\n" +
                        "信心度：$confPct%"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "照顧者跌倒警示通知",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "接收來自受照顧者端區域網路的即時跌倒警報"
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "barofall_caregiver_alerts"
        private const val NOTIFICATION_ID = 3001
    }
}
