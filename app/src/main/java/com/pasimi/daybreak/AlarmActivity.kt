package com.pasimi.daybreak

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

class AlarmActivity : ComponentActivity() {
    private val alarms by lazy { Alarms(this) }
    private var request by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!hasActiveAlarm()) {
            finishAndRemoveTask()
            return
        }

        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
        window.attributes = window.attributes.apply { screenBrightness = 0.01f }

        setContent {
            val currentRequest = request
            val kind = alarmKind()
            val time = intent.getLongExtra("time", 0L)
            if (kind == null) {
                LaunchedEffect(currentRequest) { close() }
                return@setContent
            }
            var remaining by remember(currentRequest) { mutableLongStateOf(alarms.remaining(kind, time)) }
            val maxBrightness = alarms.prefs.getInt("brightness", 85) / 100f
            val sunriseRemaining = remaining - kind.pulses
            val level = if (sunriseRemaining > 0L) {
                val progress = 1f - sunriseRemaining.toFloat() / kind.sunrise
                0.03f + 0.97f * progress * progress
            } else {
                val elapsed = kind.pulses - remaining
                val phase = elapsed % 8_000L / 8_000.0
                val wave = ((1.0 + cos(2 * PI * phase)) / 2.0).toFloat()
                val gentle = 0.25f + 0.75f * wave
                val strong = 0.03f + 0.97f * wave.pow(3)
                val transition = ((elapsed - kind.strongerPulsesAfter) / 1_000f)
                    .coerceIn(0f, 1f)
                gentle + (strong - gentle) * transition
            }
            LaunchedEffect(currentRequest) {
                val locked = getSystemService(KeyguardManager::class.java).isDeviceLocked
                Log.i(Alarms.LOG, "Showing $kind deviceLocked=$locked")
                while (remaining > 0L) {
                    delay(80)
                    remaining = alarms.remaining(kind, time)
                }
                alarms.dismiss(kind, time)
                close()
            }
            LaunchedEffect(level, currentRequest) {
                window.attributes = window.attributes.apply {
                    screenBrightness = (maxBrightness * level).coerceAtLeast(0.01f)
                }
            }

            val dismiss = {
                alarms.dismiss(kind, time)
                Log.i(Alarms.LOG, "Dismissed $kind deviceLocked=${
                    getSystemService(KeyguardManager::class.java).isDeviceLocked
                }")
                close()
            }
            BackHandler(onBack = dismiss)
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(lerp(Color(0xFF4B2015), Color(0xFFFFE4BA), level))
                    .clickable(onClickLabel = "Dismiss alarm", onClick = dismiss),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Tap to dismiss",
                    color = if (level > 0.52f) Color(0xFF412719) else Color(0xFFFFE4BA),
                    fontSize = 18.sp
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (hasActiveAlarm()) request++ else close()
    }

    private fun alarmKind() = AlarmKind.entries.firstOrNull { it.name == intent.getStringExtra("kind") }

    private fun hasActiveAlarm() = alarmKind()?.let {
        alarms.remaining(it, intent.getLongExtra("time", 0L)) > 0L
    } == true

    private fun close() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        setTurnScreenOn(false)
        setShowWhenLocked(false)
        finishAndRemoveTask()
    }
}
