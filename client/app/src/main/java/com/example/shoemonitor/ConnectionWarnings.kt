package com.example.shoemonitor

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.SystemClock

private const val CHANNEL_ID = "connection_warning"

/** [ShoeService] uses 1, [SprainWarnings] the ones from 100 */
private const val FIRST_NOTIFICATION_ID = 200

/** A weak connection tends to flicker, so it is reported at most this often for each shoe */
private const val WEAK_COOLDOWN_MS = 60_000L

/** Notifies about lost and weak connections while the app is not visible. */
class ConnectionWarnings(private val context: Context) {

    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val lastWeakTimes = mutableMapOf<ShoeSide, Long>()

    /** While the app is visible, the problems are shown on the screen instead. */
    var isAppVisible = false
        set(value) {
            field = value
            if (value) ShoeSide.entries.forEach(::cancel)
        }

    init {
        val channel = NotificationChannel(CHANNEL_ID, "Kapcsolati figyelmeztetés", NotificationManager.IMPORTANCE_HIGH)
        notificationManager.createNotificationChannel(channel)
    }

    fun onShoeChanged(previous: ShoeState, current: ShoeState) {
        val side = current.side
        when {
            // Only an unexpected loss leads here, disconnecting on request doesn't
            previous.status == ConnectionStatus.CONNECTED && current.status == ConnectionStatus.RECONNECTING ->
                show(side, "Kapcsolat megszakadt", "Újracsatlakozás folyamatban…")

            !previous.isWeak && current.isWeak -> {
                val now = SystemClock.elapsedRealtime()
                val last = lastWeakTimes[side]
                if (!isAppVisible && (last == null || now - last >= WEAK_COOLDOWN_MS)) {
                    lastWeakTimes[side] = now
                    show(side, "Gyenge kapcsolat", "Adatok veszhetnek el, vidd közelebb a telefont.")
                }
            }

            // The warning about the loss is outdated after reconnecting
            previous.status != ConnectionStatus.CONNECTED && current.status == ConnectionStatus.CONNECTED ->
                cancel(side)
        }
    }

    @SuppressLint("MissingPermission") // Without the permission the system just doesn't show it
    private fun show(side: ShoeSide, title: String, text: String) {
        if (isAppVisible) return
        val openApp = PendingIntent.getActivity(
            context,
            0,
            context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_foot)
            .setContentTitle("${side.title}: $title")
            .setContentText(text)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        // One notification for each shoe, a newer problem replaces the older one
        notificationManager.notify(FIRST_NOTIFICATION_ID + side.ordinal, notification)
    }

    private fun cancel(side: ShoeSide) {
        notificationManager.cancel(FIRST_NOTIFICATION_ID + side.ordinal)
    }
}
