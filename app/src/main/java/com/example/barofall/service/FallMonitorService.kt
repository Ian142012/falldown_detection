package com.example.barofall.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.barofall.MainActivity
import com.example.barofall.domain.alert.AlertPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service keeping sensor monitoring (with [PowerManager.PARTIAL_WAKE_LOCK])
 * and caregiver LAN socket listening alive when the screen turns off or the app is backgrounded.
 *
 * Also posts a high-priority full-screen intent notification when [AlertPhase.FALL_COUNTDOWN]
 * triggers while the device is locked or in the background.
 */
class FallMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateObserverJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastCountdownNotificationActive = false

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
        val runtime = BaroFallRuntime.getInstance(this)
        runtime.setForegroundServiceActive(true)

        stateObserverJob = serviceScope.launch {
            runtime.uiState
                .map {
                    ServiceSnapshot(
                        isMonitoring = it.isMonitoring,
                        isReceiving = it.receiverStatus.isListening,
                        postureName = it.currentPosture.displayNameZh,
                        deltaHM = it.currentDeltaHM,
                        alertPhase = it.alertStatus.phase,
                        remainingSec = it.alertStatus.remainingSeconds
                    )
                }
                .distinctUntilChanged()
                .collect { snap ->
                    updateWakeLock(snap.isMonitoring)

                    if (!snap.isMonitoring && !snap.isReceiving) {
                        cancelFullScreenFallNotification()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@collect
                    }

                    val notification = buildOngoingNotification(snap)
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.notify(ONGOING_NOTIFICATION_ID, notification)

                    if (snap.alertPhase == AlertPhase.FALL_COUNTDOWN) {
                        showFullScreenFallNotification(snap.remainingSec, snap.deltaHM)
                        lastCountdownNotificationActive = true
                    } else if (lastCountdownNotificationActive) {
                        cancelFullScreenFallNotification()
                        lastCountdownNotificationActive = false
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val runtime = BaroFallRuntime.getInstance(this)
        if (intent?.action == ACTION_STOP_SERVICE) {
            runtime.stopMonitoring()
            runtime.stopCaregiverReceiver()
            cancelFullScreenFallNotification()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val state = runtime.uiState.value
        val snap = ServiceSnapshot(
            isMonitoring = state.isMonitoring,
            isReceiving = state.receiverStatus.isListening,
            postureName = state.currentPosture.displayNameZh,
            deltaHM = state.currentDeltaHM,
            alertPhase = state.alertStatus.phase,
            remainingSec = state.alertStatus.remainingSeconds
        )
        val notification = buildOngoingNotification(snap)
        startForegroundWithType(notification, snap.isMonitoring, snap.isReceiving)
        updateWakeLock(snap.isMonitoring)
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        cancelFullScreenFallNotification()
        BaroFallRuntime.getInstance(this).setForegroundServiceActive(false)
        stateObserverJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundWithType(
        notification: Notification,
        isMonitoring: Boolean,
        isReceiving: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasActivityRec = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED
            val fgsType = when {
                isMonitoring && hasActivityRec && isReceiving ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                isMonitoring && hasActivityRec ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
                else ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            try {
                ServiceCompat.startForeground(this, ONGOING_NOTIFICATION_ID, notification, fgsType)
            } catch (_: SecurityException) {
                ServiceCompat.startForeground(
                    this,
                    ONGOING_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            }
        } else {
            ServiceCompat.startForeground(this, ONGOING_NOTIFICATION_ID, notification, 0)
        }
    }

    private fun updateWakeLock(shouldHold: Boolean) {
        if (shouldHold) {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(MAX_WAKE_LOCK_TIMEOUT_MS)
            }
        } else {
            releaseWakeLock()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun buildOngoingNotification(snap: ServiceSnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FallMonitorService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when {
            snap.isMonitoring && snap.isReceiving -> "跌倒偵測與照顧者待命中"
            snap.isMonitoring -> "跌倒偵測背景監測中"
            else -> "照顧者子網警報待命中"
        }
        val deltaText = snap.deltaHM?.let { "${"%.2f".format(it)} m" } ?: "-- m"
        val body = if (snap.isMonitoring) {
            "目前姿態：${snap.postureName} | 相對高度 Δh：$deltaText"
        } else {
            "正在監聽區域網路跌倒警示"
        }

        return NotificationCompat.Builder(this, CHANNEL_SERVICE_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "停止", stopPending)
            .build()
    }

    private fun showFullScreenFallNotification(remainingSeconds: Int, deltaHM: Float?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val fullScreenIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val fullScreenPending = PendingIntent.getActivity(
            this,
            FULLSCREEN_REQUEST_CODE,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val altText = deltaHM?.let { "${"%.2f".format(it)} m" } ?: "-- m"
        val notification = NotificationCompat.Builder(this, CHANNEL_FULLSCREEN_FALL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("偵測到疑似跌倒！")
            .setContentText("將於 $remainingSeconds 秒後通知照顧者（Δh = $altText），點擊以取消或求救")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setOngoing(true)
            .setContentIntent(fullScreenPending)
            .setFullScreenIntent(fullScreenPending, true)
            .build()

        runCatching {
            NotificationManagerCompat.from(this).notify(FULLSCREEN_NOTIFICATION_ID, notification)
        }
    }

    private fun cancelFullScreenFallNotification() {
        runCatching {
            NotificationManagerCompat.from(this).cancel(FULLSCREEN_NOTIFICATION_ID)
        }
    }

    private fun ensureChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_SERVICE_ID) == null) {
            val serviceChannel = NotificationChannel(
                CHANNEL_SERVICE_ID,
                "背景跌倒監測服務",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "維持鎖屏或背景狀態下的感測器偵測與子網監聽"
            }
            manager.createNotificationChannel(serviceChannel)
        }
        if (manager.getNotificationChannel(CHANNEL_FULLSCREEN_FALL_ID) == null) {
            val fallChannel = NotificationChannel(
                CHANNEL_FULLSCREEN_FALL_ID,
                "跌倒倒數全螢幕警示",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "偵測到跌倒時於鎖屏或背景喚醒倒數取消介面"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(fallChannel)
        }
    }

    private data class ServiceSnapshot(
        val isMonitoring: Boolean,
        val isReceiving: Boolean,
        val postureName: String,
        val deltaHM: Float?,
        val alertPhase: AlertPhase,
        val remainingSec: Int
    )

    companion object {
        private const val CHANNEL_SERVICE_ID = "barofall_monitor_service"
        private const val CHANNEL_FULLSCREEN_FALL_ID = "barofall_fall_fullscreen_alert"
        private const val ONGOING_NOTIFICATION_ID = 2001
        private const val FULLSCREEN_NOTIFICATION_ID = 2002
        private const val FULLSCREEN_REQUEST_CODE = 2003
        private const val ACTION_STOP_SERVICE = "com.example.barofall.action.STOP_MONITOR_SERVICE"
        private const val WAKE_LOCK_TAG = "BaroFall::FallMonitorWakeLock"
        private const val MAX_WAKE_LOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L

        fun syncServiceState(context: Context, isMonitoring: Boolean, isReceiving: Boolean) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, FallMonitorService::class.java)
            if (isMonitoring || isReceiving) {
                runCatching {
                    ContextCompat.startForegroundService(appCtx, intent)
                }
            } else {
                runCatching {
                    appCtx.stopService(intent)
                }
            }
        }
    }
}
