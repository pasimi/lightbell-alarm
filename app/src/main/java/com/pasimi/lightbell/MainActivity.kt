package com.pasimi.lightbell

import android.Manifest
import android.app.KeyguardManager
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val alarms by lazy { Alarms(this) }
    private var revision by mutableIntStateOf(0)
    private var message by mutableStateOf<String?>(null)
    private var access by mutableStateOf<Access?>(null)
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        access = alarms.missingAccess()
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alarms.prefs.registerOnSharedPreferenceChangeListener(listener)
        setContent {
            val prefs = alarms.prefs
            val wake = alarms.pending(AlarmKind.WAKE)
            val wakeActive = alarms.isActive(AlarmKind.WAKE)
            val weeklyEnabled = alarms.isWeeklyEnabled()
            val wakeEnabled = wake > 0L || wakeActive || weeklyEnabled
            val repeatDays = alarms.repeatDays()
            val preview = alarms.pending(AlarmKind.PREVIEW)
            val previewActive = alarms.isActive(AlarmKind.PREVIEW)
            LaunchedEffect(revision) {
                if (wakeActive || previewActive) {
                    delay(1_000)
                    revision++
                }
            }
            val hour = prefs.getInt("hour", 7)
            val minute = prefs.getInt("minute", 0)
            val brightness = prefs.getInt("brightness", 85)
            val effect = LightEffect.fromSetting(prefs.getString(LIGHT_EFFECT, null))
            val time = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
            }.time
            val formatted = DateFormat.getTimeFormat(this).format(time)
            val scheduled = wake.takeIf { it > 0L }?.let {
                java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(Date(it)) +
                    " at " + DateFormat.getTimeFormat(this).format(Date(it))
            }

            MaterialTheme(colorScheme = darkColorScheme(
                primary = LightbellApricot, onPrimary = Color(0xFF382417),
                background = LightbellCharcoal, onBackground = LightbellCream,
                onSurface = LightbellCream, onSurfaceVariant = Color(0xFFD2C6C3)
            )) {
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                        .safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Spacer(Modifier.height(16.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_foreground),
                            contentDescription = null,
                            // The launcher vector includes padding for adaptive icon masks.
                            modifier = Modifier.size(32.dp).graphicsLayer {
                                scaleX = 1.5f
                                scaleY = 1.5f
                            }
                        )
                        Text(
                            "Lightbell Alarm",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(formatted, style = MaterialTheme.typography.displayLarge,
                        color = MaterialTheme.colorScheme.onBackground)
                    Text(when {
                        wakeActive && scheduled != null -> "Alarm in progress. Next wake-up $scheduled"
                        wakeActive -> "Alarm in progress"
                        weeklyEnabled && access == Access.EXACT -> "Weekly schedule needs exact alarm access"
                        weeklyEnabled && scheduled != null -> "Next wake-up $scheduled"
                        weeklyEnabled -> "Weekly schedule has no upcoming alarm"
                        scheduled != null -> "Armed for $scheduled"
                        else -> "Alarm off"
                    }, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    Text(
                        if (repeatDays.isEmpty()) "Repeat · Once" else "Repeat weekly",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DayOfWeek.entries.forEach { day ->
                            FilterChip(
                                selected = day in repeatDays,
                                enabled = !wakeEnabled,
                                onClick = { alarms.toggleRepeatDay(day) },
                                label = { Text(day.getDisplayName(TextStyle.SHORT, Locale.getDefault())) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(enabled = !wakeEnabled, onClick = {
                            TimePickerDialog(this@MainActivity, { _, h, m ->
                                prefs.edit().putInt("hour", h).putInt("minute", m).apply()
                            }, hour, minute, DateFormat.is24HourFormat(this@MainActivity)).show()
                        }) { Text("Set time") }
                        Button(onClick = {
                            if (wakeEnabled) alarms.cancel(AlarmKind.WAKE)
                            else withAccess { alarms.armWake(hour, minute) }
                        }) {
                            Text(when {
                                weeklyEnabled -> "Turn off schedule"
                                wakeEnabled -> "Cancel alarm"
                                repeatDays.isNotEmpty() -> "Enable schedule"
                                else -> "Enable alarm"
                            })
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Maximum brightness", color = MaterialTheme.colorScheme.onBackground)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LightField(
                                LightEffect.RADIAL_BLOOM, brightness / 200f, 0f,
                                Modifier.size(14.dp).clip(CircleShape)
                            )
                            Text("$brightness%", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Slider(value = brightness.toFloat(), onValueChange = {
                        prefs.edit().putInt("brightness", it.roundToInt()).apply()
                    }, valueRange = 5f..100f, modifier = Modifier.fillMaxWidth())

                    Text("Light effect", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LightEffect.entries.forEach { option ->
                            FilterChip(
                                selected = effect == option,
                                onClick = { prefs.edit().putString(LIGHT_EFFECT, option.name).apply() },
                                label = { Text(option.label) }
                            )
                        }
                    }

                    OutlinedButton(enabled = !wakeActive, onClick = {
                        if (preview > 0L || previewActive) {
                            alarms.cancel(AlarmKind.PREVIEW)
                        } else if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
                            message = "Set a PIN, pattern or password before trying the locked-screen preview."
                        } else {
                            withAccess { alarms.armPreview() }
                        }
                    }) { Text(if (preview > 0L || previewActive) "Cancel preview" else "Preview") }

                    val status = message ?: prefs.getString(PREVIEW_STATUS, null)
                        ?: prefs.getString("delivery_error", null)
                    if (status != null) {
                        Text(status, color = MaterialTheme.colorScheme.onBackground)
                    }
                    access?.let { missing ->
                        OutlinedButton(onClick = { requestAccess(missing) }) { Text(missing.label) }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        access = alarms.missingAccess()
        revision++
    }

    override fun onDestroy() {
        alarms.prefs.unregisterOnSharedPreferenceChangeListener(listener)
        super.onDestroy()
    }

    private fun withAccess(schedule: () -> Unit) {
        message = null
        val missing = alarms.missingAccess()
        access = missing
        if (missing != null) {
            requestAccess(missing)
            return
        }
        try {
            schedule()
            alarms.prefs.edit().remove("delivery_error").apply()
        } catch (_: SecurityException) {
            access = alarms.missingAccess()
            message = "Android blocked scheduling. Check alarm access and try again."
        }
    }

    private fun requestAccess(missing: Access) {
        if (missing == Access.NOTIFICATIONS && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !alarms.prefs.getBoolean("asked_notifications", false)
        ) {
            alarms.prefs.edit().putBoolean("asked_notifications", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openAccess(missing)
        }
    }

    private fun openAccess(missing: Access) {
        val settings = Intent(missing.settingsAction)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        when (missing) {
            Access.EXACT, Access.FULL_SCREEN -> settings.data = Uri.parse("package:$packageName")
            Access.CHANNEL -> settings.putExtra(Settings.EXTRA_CHANNEL_ID, Alarms.CHANNEL)
            Access.NOTIFICATIONS -> Unit
        }
        try {
            startActivity(settings)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
}
