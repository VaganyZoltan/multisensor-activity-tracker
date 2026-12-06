package com.example.shoemonitor

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val CHANNEL_ID = "connection"
private const val NOTIFICATION_ID = 1

/**
 * Foreground service which keeps the connections of [ShoeController] alive in the background.
 * It runs while a shoe is connected or being connected, or a recording is active.
 */
class ShoeService : Service() {

    private val scope = MainScope()
    private var watchJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var controller: ShoeController

    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        controller = ShoeController.get(this)
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Cipőkapcsolat", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val notification = buildNotification(describe(controller.uiState.value))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: SecurityException) {
            // The Bluetooth permission has been revoked
            stopSelf()
            return START_NOT_STICKY
        } catch (e: IllegalStateException) {
            // Android 12 and newer don't allow starting a foreground service from the background
            stopSelf()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        // Without an intent the system has restarted the service after killing the process
        if (intent == null) controller.reconnectAll()

        watchJob?.cancel()
        watchJob = scope.launch {
            controller.uiState
                .map { it.isBackgroundNeeded to describe(it) }
                .distinctUntilChanged()
                .collect { (isNeeded, text) ->
                    if (isNeeded) {
                        notificationManager.notify(NOTIFICATION_ID, buildNotification(text))
                    } else {
                        // Does nothing if a newer start request is already waiting
                        stopSelf(startId)
                    }
                }
        }
        return START_STICKY
    }

    /** The user has swiped the app away from the recent apps. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        controller.shutdown()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    /** Keeps the processor awake, so that processing and reconnecting continue with the screen off. */
    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShoeMonitor:connection")
            .apply { acquire() }
    }

    private fun describe(state: BleUiState): String {
        val shoes = state.shoes.joinToString(" · ") { shoe ->
            val status = when (shoe.status) {
                ConnectionStatus.CONNECTED -> "csatlakozva"
                ConnectionStatus.DISCONNECTED -> "nincs kapcsolat"
                ConnectionStatus.RECONNECTING -> "újracsatlakozás"
                else -> "csatlakozás"
            }
            "${shoe.side.shortTitle}: $status"
        }
        return if (state.recording.isActive) "$shoes · felvétel" else shoes
    }

    private fun buildNotification(text: String): Notification {
        // The launch intent brings the existing screen to the front
        val openApp = PendingIntent.getActivity(
            this,
            0,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_foot)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ShoeService::class.java))
            } catch (e: IllegalStateException) {
                // Not allowed from the background, the connections work until the process is alive
            }
        }
    }
}
