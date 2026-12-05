package com.example.shoemonitor

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.SystemClock

private const val CHANNEL_ID = "sprain_warning"

/** The persistent notification of [ShoeService] uses 1 */
private const val FIRST_NOTIFICATION_ID = 100

/** Minimum time between two warnings of the same foot, so that walking doesn't flood the user */
private const val COOLDOWN_MS = 5_000L

private const val PREFERENCES = "sprain_warning"
private const val KEY_ENABLED = "enabled"
private const val KEY_THRESHOLD = "threshold"
private const val KEY_MODEL = "model"

/** The common warning setting of both feet. */
data class SprainWarningSettings(
    val isEnabled: Boolean = false,
    /** A warning is sent for loads reaching this outer edge percentage */
    val thresholdPercent: Int = 60,
    /** The model whose numbers are shown, also in the notifications */
    val model: SprainModel = SprainModel.OUTER_EDGE,
) {
    companion object {
        val THRESHOLD_OPTIONS: List<Int> = (50..90 step 10).toList()
    }
}

/** Stores the warning setting and sends the warning notifications. */
class SprainWarnings(private val context: Context) {

    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val lastWarningTimes = mutableMapOf<ShoeSide, Long>()

    init {
        // High importance, so that the warning pops up with sound and vibration
        val channel = NotificationChannel(CHANNEL_ID, "Bokaficam-figyelmeztetés", NotificationManager.IMPORTANCE_HIGH)
            .apply { enableVibration(true) }
        notificationManager.createNotificationChannel(channel)
    }

    fun loadSettings(): SprainWarningSettings {
        val defaults = SprainWarningSettings()
        return SprainWarningSettings(
            isEnabled = preferences.getBoolean(KEY_ENABLED, defaults.isEnabled),
            // An earlier version also offered values which are not selectable anymore
            thresholdPercent = preferences.getInt(KEY_THRESHOLD, defaults.thresholdPercent)
                .coerceAtMost(SprainWarningSettings.THRESHOLD_OPTIONS.last()),
            model = SprainModel.entries.firstOrNull { it.name == preferences.getString(KEY_MODEL, null) }
                ?: defaults.model,
        )
    }

    fun saveSettings(settings: SprainWarningSettings) {
        preferences.edit()
            .putBoolean(KEY_ENABLED, settings.isEnabled)
            .putInt(KEY_THRESHOLD, settings.thresholdPercent)
            .putString(KEY_MODEL, settings.model.name)
            .apply()
    }

    /** Sends a warning if one of the loads reaches the threshold. */
    @SuppressLint("MissingPermission") // Without the permission the system just doesn't show it
    fun check(side: ShoeSide, loads: List<LoadResult>, settings: SprainWarningSettings) {
        if (!settings.isEnabled) return
        // The highest outer edge percentage is also the lowest A2 / A1, so it is the worst in both models
        val worst = loads.maxByOrNull { it.outerEdgePercent } ?: return
        if (worst.outerEdgePercent < settings.thresholdPercent) return
        val model = settings.model

        val now = SystemClock.elapsedRealtime()
        val last = lastWarningTimes[side]
        if (last != null && now - last < COOLDOWN_MS) return
        lastWarningTimes[side] = now

        val foot = "${side.shortTitle} láb"
        val openApp = PendingIntent.getActivity(
            context,
            0,
            context.packageManager.getLaunchIntentForPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_risk)
            .setContentTitle("Bokaficam-veszély: $foot")
            .setContentText(
                "$foot: ${model.formula} = ${model.format(model.value(worst))} " +
                    "(határ: ${model.formatThreshold(settings.thresholdPercent)})"
            )
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        // Each foot has its own notification, so that one doesn't replace the other
        notificationManager.notify(FIRST_NOTIFICATION_ID + side.ordinal, notification)
    }
}
