package com.pasimi.daybreak

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.time.ZonedDateTime
import kotlin.math.max

internal const val SUNRISE_DURATION = 5 * 60_000L
internal const val PULSE_DURATION = 10 * 60_000L
internal const val STRONGER_PULSES_AFTER = 3 * 60_000L
internal const val FLASHLIGHT_AFTER = 4 * 60_000L

internal enum class AlarmKind(val id: Int) {
    WAKE(1),
    PREVIEW(2);

    val pendingKey get() = "pending_$name"
    val activeKey get() = "active_$name"
    val endKey get() = "end_$name"
}

internal const val PREVIEW_STATUS = "preview_status"

internal enum class Access(val label: String, val settingsAction: String) {
    EXACT("Allow exact alarms", Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM),
    NOTIFICATIONS("Allow notifications", Settings.ACTION_APP_NOTIFICATION_SETTINGS),
    CHANNEL("Enable the alarm notification channel", Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS),
    FULL_SCREEN("Allow full-screen alarms", Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
}

internal class Alarms(private val context: Context) {
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    val prefs = context.getSharedPreferences("lightbell", Context.MODE_PRIVATE)

    companion object {
        const val CHANNEL = "visual_alarm"
        const val LOG = "LightbellAlarm"
    }

    fun missingAccess(): Access? {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Visual alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        return when {
            Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms() -> Access.EXACT
            !notifications.areNotificationsEnabled() ||
                (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED) -> Access.NOTIFICATIONS
            notifications.getNotificationChannel(CHANNEL).importance <
                NotificationManager.IMPORTANCE_HIGH -> Access.CHANNEL
            Build.VERSION.SDK_INT >= 34 && !notifications.canUseFullScreenIntent() -> Access.FULL_SCREEN
            else -> null
        }
    }

    fun armWake(hour: Int, minute: Int) {
        val now = ZonedDateTime.now()
        var wake = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
        if (!wake.isAfter(now)) {
            wake = now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(now.zone)
        }
        arm(AlarmKind.WAKE, wake.toInstant().toEpochMilli())
    }

    fun armPreview() {
        arm(AlarmKind.PREVIEW, System.currentTimeMillis() + 15_000L)
        prefs.edit().putString(
            PREVIEW_STATUS,
            "Lock your phone now. The full 15-minute alarm starts in 15 seconds."
        ).apply()
    }

    private fun arm(kind: AlarmKind, time: Long) {
        val now = System.currentTimeMillis()
        val trigger = when (kind) {
            AlarmKind.WAKE -> max(now + 1_000L, time - SUNRISE_DURATION)
            AlarmKind.PREVIEW -> time
        }
        val operation = delivery(kind, time, PendingIntent.FLAG_UPDATE_CURRENT)!!
        val show = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, show), operation)
        prefs.edit().putLong(kind.pendingKey, time).apply()
    }

    private fun delivery(kind: AlarmKind, time: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context, kind.id,
            Intent(context, AlarmReceiver::class.java)
                .setAction("com.pasimi.daybreak.DELIVER")
                .setData(Uri.parse("lightbell://delivery/${kind.name}/$time"))
                .putExtra("kind", kind.name).putExtra("time", time),
            flags or PendingIntent.FLAG_IMMUTABLE
        )

    fun pending(kind: AlarmKind): Long = prefs.getLong(kind.pendingKey, 0L)

    fun remaining(kind: AlarmKind, time: Long): Long {
        if (time == 0L || prefs.getLong(kind.activeKey, 0L) != time) return 0L
        return (prefs.getLong(kind.endKey, 0L) - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    }

    fun isActive(kind: AlarmKind): Boolean = remaining(kind, prefs.getLong(kind.activeKey, 0L)) > 0L

    fun cancel(kind: AlarmKind) {
        delivery(kind, pending(kind), PendingIntent.FLAG_NO_CREATE)?.let {
            manager.cancel(it)
            it.cancel()
        }
        prefs.edit().remove(kind.pendingKey).apply()
        dismiss(kind, prefs.getLong(kind.activeKey, 0L))
        if (kind == AlarmKind.PREVIEW) prefs.edit().remove(PREVIEW_STATUS).apply()
    }

    fun restore() {
        val wake = pending(AlarmKind.WAKE)
        if (wake == 0L) return
        if (wake <= System.currentTimeMillis()) {
            cancel(AlarmKind.WAKE)
        } else if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            runCatching { arm(AlarmKind.WAKE, wake) }
                .onFailure { Log.w(LOG, "Could not restore alarm", it) }
        }
    }

    fun dismiss(kind: AlarmKind, time: Long) {
        if (prefs.getLong(kind.activeKey, 0L) != time) return
        prefs.edit().remove(kind.activeKey).remove(kind.endKey).apply()
        notifications.cancel(kind.id)
    }

    fun deliver(kind: AlarmKind, time: Long) {
        if (time == 0L || pending(kind) != time) return
        prefs.edit().remove(kind.pendingKey).apply()
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val locked = keyguard.isDeviceLocked
        val interactive = power.isInteractive
        Log.i(LOG, "Delivered $kind interactive=$interactive deviceLocked=$locked")
        if (kind == AlarmKind.PREVIEW && (interactive || !locked || isActive(AlarmKind.WAKE))) {
            prefs.edit().putString(
                PREVIEW_STATUS,
                "Preview skipped. Retry with a secure screen lock and turn the screen off immediately."
            ).apply()
            return
        }

        val missing = missingAccess()
        if (missing != null) {
            prefs.edit().putString("delivery_error", "Alarm could not open. ${missing.label}.").apply()
            if (kind == AlarmKind.PREVIEW) prefs.edit().remove(PREVIEW_STATUS).apply()
            return
        }

        val duration = PULSE_DURATION + when (kind) {
            AlarmKind.WAKE -> (time - System.currentTimeMillis()).coerceAtMost(SUNRISE_DURATION)
            AlarmKind.PREVIEW -> SUNRISE_DURATION
        }
        if (duration <= 0L) return
        if (kind == AlarmKind.WAKE) cancel(AlarmKind.PREVIEW)
        prefs.edit().putLong(kind.activeKey, time)
            .putLong(kind.endKey, SystemClock.elapsedRealtime() + duration)
            .remove("delivery_error").remove(PREVIEW_STATUS).apply()

        val open = PendingIntent.getActivity(
            context, kind.id,
            Intent(context, AlarmActivity::class.java)
                .setData(Uri.parse("lightbell://display/${kind.name}/$time"))
                .putExtra("kind", kind.name).putExtra("time", time),
            PendingIntent.FLAG_IMMUTABLE
        )
        notifications.notify(kind.id, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sun)
            .setContentTitle(if (kind == AlarmKind.PREVIEW) "Lightbell preview" else "Lightbell alarm")
            .setContentText("Tap to open the visual alarm")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setTimeoutAfter(duration)
            .build())
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarms = Alarms(context)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                alarms.cancel(AlarmKind.PREVIEW)
                alarms.dismiss(AlarmKind.WAKE, alarms.prefs.getLong(AlarmKind.WAKE.activeKey, 0L))
                alarms.restore()
            }
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> alarms.restore()
            "com.pasimi.daybreak.DELIVER" -> {
                val kind = AlarmKind.entries.firstOrNull { it.name == intent.getStringExtra("kind") }
                    ?: return
                alarms.deliver(kind, intent.getLongExtra("time", 0L))
            }
        }
    }
}
