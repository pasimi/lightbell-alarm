package com.pasimi.lightbell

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
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.max

internal enum class AlarmKind(
    val id: Int,
    val sunriseDuration: Long,
    val pulseDuration: Long,
    val strongerPulsesAfter: Long,
    val flashlightAfter: Long
) {
    WAKE(1, 5 * 60_000L, 10 * 60_000L, 3 * 60_000L, 4 * 60_000L),
    PREVIEW(2, 12_000L, 24_000L, 8_000L, 16_000L);

    val pendingKey get() = "pending_$name"
    val activeKey get() = "active_$name"
    val endKey get() = "end_$name"
}

internal const val PREVIEW_STATUS = "preview_status"
internal const val LIGHT_EFFECT = "light_effect"
private const val DELIVER_ACTION = "com.pasimi.daybreak.DELIVER"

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
        private const val REPEAT_DAYS = "repeat_days"
        private const val WEEKLY_ENABLED = "weekly_enabled"
        private const val LAST_RUN_DATE = "last_run_date"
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
        val days = repeatDays()
        val wake = nextWakeTime(ZonedDateTime.now(), hour, minute, days)
        arm(AlarmKind.WAKE, wake.toInstant().toEpochMilli())
        prefs.edit().putBoolean(WEEKLY_ENABLED, days.isNotEmpty()).remove(LAST_RUN_DATE).apply()
    }

    fun repeatDays(): Set<DayOfWeek> {
        val saved = prefs.getStringSet(REPEAT_DAYS, emptySet()).orEmpty()
        return DayOfWeek.entries.filterTo(mutableSetOf()) { it.name in saved }
    }

    fun toggleRepeatDay(day: DayOfWeek) {
        val days = repeatDays()
        val updated = if (day in days) days - day else days + day
        prefs.edit().putStringSet(REPEAT_DAYS, updated.map { it.name }.toSet()).apply()
    }

    fun isWeeklyEnabled() = prefs.getBoolean(WEEKLY_ENABLED, false)

    fun armPreview() {
        arm(AlarmKind.PREVIEW, System.currentTimeMillis() + 15_000L)
        prefs.edit().putString(
            PREVIEW_STATUS,
            "Lock your phone now. The 36-second preview starts in 15 seconds."
        ).apply()
    }

    private fun arm(kind: AlarmKind, time: Long) {
        val previous = pending(kind)
        val now = System.currentTimeMillis()
        val trigger = when (kind) {
            AlarmKind.WAKE -> max(now + 1_000L, time - kind.sunriseDuration)
            AlarmKind.PREVIEW -> time
        }
        val operation = delivery(kind, time, PendingIntent.FLAG_UPDATE_CURRENT)!!
        val show = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, show), operation)
        prefs.edit().putLong(kind.pendingKey, time).apply()
        if (previous != time) cancelDelivery(kind, previous)
    }

    private fun delivery(kind: AlarmKind, time: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context, kind.id,
            Intent(context, AlarmReceiver::class.java)
                .setAction(DELIVER_ACTION)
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

    private fun cancelDelivery(kind: AlarmKind, time: Long) {
        if (time == 0L) return
        delivery(kind, time, PendingIntent.FLAG_NO_CREATE)?.let {
            manager.cancel(it)
            it.cancel()
        }
    }

    fun cancel(kind: AlarmKind) {
        cancelDelivery(kind, pending(kind))
        val edit = prefs.edit().remove(kind.pendingKey)
        if (kind == AlarmKind.WAKE) edit.remove(WEEKLY_ENABLED).remove(LAST_RUN_DATE)
        if (kind == AlarmKind.PREVIEW) edit.remove(PREVIEW_STATUS)
        edit.apply()
        dismiss(kind, prefs.getLong(kind.activeKey, 0L))
    }

    fun restore(weeklyOnly: Boolean = false) {
        if (isWeeklyEnabled()) {
            scheduleNextWeekly()
            return
        }
        if (weeklyOnly) return
        val wake = pending(AlarmKind.WAKE)
        if (wake == 0L) return
        if (wake <= System.currentTimeMillis()) {
            cancel(AlarmKind.WAKE)
        } else if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
            runCatching { arm(AlarmKind.WAKE, wake) }
                .onFailure { Log.w(LOG, "Could not restore alarm", it) }
        }
    }

    private fun scheduleNextWeekly() {
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) return
        val wake = nextWakeTime(
            ZonedDateTime.now(),
            prefs.getInt("hour", 7),
            prefs.getInt("minute", 0),
            repeatDays(),
            prefs.getString(LAST_RUN_DATE, null)?.let(LocalDate::parse)
        )
        try {
            arm(AlarmKind.WAKE, wake.toInstant().toEpochMilli())
        } catch (error: SecurityException) {
            Log.w(LOG, "Could not schedule the next weekly alarm", error)
        }
    }

    fun dismiss(kind: AlarmKind, time: Long) {
        if (prefs.getLong(kind.activeKey, 0L) != time) return
        prefs.edit().remove(kind.activeKey).remove(kind.endKey).apply()
        notifications.cancel(kind.id)
    }

    fun deliver(kind: AlarmKind, time: Long) {
        if (time == 0L || pending(kind) != time) return
        val edit = prefs.edit().remove(kind.pendingKey)
        val repeats = kind == AlarmKind.WAKE && isWeeklyEnabled()
        if (repeats) {
            val date = Instant.ofEpochMilli(time).atZone(ZonedDateTime.now().zone).toLocalDate()
            edit.putString(LAST_RUN_DATE, date.toString())
        }
        edit.apply()
        if (repeats) scheduleNextWeekly()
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

        val duration = kind.pulseDuration + when (kind) {
            AlarmKind.WAKE -> (time - System.currentTimeMillis()).coerceAtMost(kind.sunriseDuration)
            AlarmKind.PREVIEW -> kind.sunriseDuration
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
            Intent.ACTION_MY_PACKAGE_REPLACED -> alarms.restore()
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> alarms.restore(weeklyOnly = true)
            DELIVER_ACTION -> {
                val kind = AlarmKind.entries.firstOrNull { it.name == intent.getStringExtra("kind") }
                    ?: return
                alarms.deliver(kind, intent.getLongExtra("time", 0L))
            }
        }
    }
}
