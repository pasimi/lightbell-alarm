package com.pasimi.lightbell

import android.app.KeyguardManager
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

private const val PULSE_PERIOD = 8_000L
private const val FLASHLIGHT_ON_TIME = 1_200L

class AlarmActivity : ComponentActivity() {
    private val alarms by lazy { Alarms(this) }
    private val cameraManager by lazy { getSystemService(CameraManager::class.java) }
    private val flashlightCamera by lazy {
        runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                val camera = cameraManager.getCameraCharacteristics(id)
                camera.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK &&
                    camera.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.onFailure { Log.w(Alarms.LOG, "Could not find a rear flashlight", it) }.getOrNull()
    }
    private var request by mutableIntStateOf(0)
    private var resumed by mutableStateOf(false)
    private var flashlightOn = false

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
            val effect = remember(currentRequest) {
                LightEffect.fromSetting(alarms.prefs.getString(LIGHT_EFFECT, null))
            }
            val seconds = (kind.sunriseDuration + kind.pulseDuration - remaining) / 1_000f
            val sunriseRemaining = remaining - kind.pulseDuration
            val pulseElapsed = -sunriseRemaining
            val pulsePhase = pulseElapsed % PULSE_PERIOD
            val useFlashlight = resumed && remaining > 0L &&
                pulseElapsed >= kind.flashlightAfter && pulsePhase < FLASHLIGHT_ON_TIME
            val level = if (sunriseRemaining > 0L) {
                val progress = 1f - sunriseRemaining.toFloat() / kind.sunriseDuration
                0.03f + 0.97f * progress * progress
            } else {
                val phase = pulsePhase.toDouble() / PULSE_PERIOD
                val wave = ((1.0 + cos(2 * PI * phase)) / 2.0).toFloat()
                val gentle = 0.25f + 0.75f * wave
                val strong = 0.10f + 0.90f * wave.pow(1.8f)
                val transition = ((pulseElapsed - kind.strongerPulsesAfter) / 1_000f)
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
            LaunchedEffect(useFlashlight, currentRequest) {
                setFlashlight(useFlashlight && resumed && !isFinishing && currentRequest == request)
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
                    .background(LightbellCharcoal)
                    .clickable(onClickLabel = "Dismiss alarm", onClick = dismiss),
                contentAlignment = Alignment.BottomCenter
            ) {
                LightField(effect, level, seconds, Modifier.matchParentSize())
                Text(
                    "Tap to dismiss",
                    modifier = Modifier.safeDrawingPadding().padding(bottom = 32.dp)
                        .background(LightbellCharcoal.copy(alpha = 0.88f), CircleShape)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    color = LightbellCream,
                    fontSize = 14.sp
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setFlashlight(false)
        setIntent(intent)
        if (hasActiveAlarm()) request++ else close()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        setFlashlight(false)
        super.onPause()
    }

    override fun onDestroy() {
        setFlashlight(false)
        super.onDestroy()
    }

    private fun setFlashlight(enabled: Boolean) {
        if (enabled == flashlightOn) return
        val camera = flashlightCamera ?: return
        runCatching { cameraManager.setTorchMode(camera, enabled) }
            .onSuccess {
                flashlightOn = enabled
                Log.i(Alarms.LOG, "Alarm flashlight " + if (enabled) "on" else "off")
            }
            .onFailure { Log.w(Alarms.LOG, "Could not change alarm flashlight", it) }
    }

    private fun alarmKind() = AlarmKind.entries.firstOrNull { it.name == intent.getStringExtra("kind") }

    private fun hasActiveAlarm() = alarmKind()?.let {
        alarms.remaining(it, intent.getLongExtra("time", 0L)) > 0L
    } == true

    private fun close() {
        setFlashlight(false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        setTurnScreenOn(false)
        setShowWhenLocked(false)
        finishAndRemoveTask()
    }
}
