package com.pasimi.lightbell

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.sin

internal val LightbellCharcoal = Color(0xFF161419)
internal val LightbellApricot = Color(0xFFFFBD93)
internal val LightbellCream = Color(0xFFFFF4E4)

@Composable
internal fun RadialBloom(
    intensity: Float,
    seconds: Float,
    modifier: Modifier
) {
    val renderer = remember {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { AgslBloom() }
                .onFailure { Log.w(Alarms.LOG, "Using Canvas fallback for Radial Bloom", it) }
                .getOrNull()
        } else null
    }
    Canvas(modifier) {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (Build.VERSION.SDK_INT >= 33 && renderer != null && native.isHardwareAccelerated) {
                renderer.draw(native, size, intensity, seconds)
            } else {
                drawFallback(intensity, seconds)
            }
        }
    }
}

@RequiresApi(33)
private class AgslBloom {
    private val shader = RuntimeShader(BLOOM_SHADER)
    private val paint = Paint().apply { shader = this@AgslBloom.shader }

    fun draw(canvas: android.graphics.Canvas, size: Size, intensity: Float, seconds: Float) {
        shader.setFloatUniform("viewport", size.width, size.height)
        shader.setFloatUniform("level", intensity)
        shader.setFloatUniform("seconds", seconds)
        canvas.drawRect(0f, 0f, size.width, size.height, paint)
    }
}

private const val BLOOM_SHADER = """
    uniform float2 viewport;
    uniform float level;
    uniform float seconds;
    half4 main(float2 xy) {
        float2 p = (xy - viewport * 0.5) / max(min(viewport.x, viewport.y), 1.0);
        // Two concentric fields give the bloom a soft core and a broader glow.
        float r = length(p - float2(0.0, -0.06));
        float spread = 0.62 + level * 0.26 + 0.035 * sin(seconds * 0.35);
        float core = exp(-3.1 * r * r / spread);
        float field = core * 0.72 + exp(-1.2 * r * r) * 0.28;
        float light = clamp(level * (0.57 + 0.48 * field) + 0.022 * field, 0.0, 1.0);
        half3 color = mix(half3(0.086, 0.078, 0.098), half3(1.0, 0.742, 0.576),
                          half(smoothstep(0.0, 0.72, light)));
        color = mix(color, half3(1.0, 0.97, 0.925), half(smoothstep(0.43, 1.0, light)));
        return half4(color, 1.0);
    }
"""

// A gradient approximation preserves the palette and motion on older Android versions.
private fun DrawScope.drawFallback(level: Float, seconds: Float) {
    val center = this.center
    val span = size.maxDimension
    if (span <= 0f) return
    val base = lerp(LightbellCharcoal, LightbellApricot, level * 0.73f)
    val peak = if (level <= 0.55f) {
        lerp(LightbellCharcoal, LightbellApricot, level / 0.55f)
    } else {
        lerp(LightbellApricot, LightbellCream, (level - 0.55f) / 0.45f)
    }
    drawRect(base)
    drawRect(
        Brush.radialGradient(
            listOf(peak, peak.copy(alpha = 0.40f), Color.Transparent),
            center = center - Offset(0f, size.height * 0.045f),
            radius = span * (0.55f + level * 0.20f + sin(seconds * 0.35f) * 0.028f)
        )
    )
}
