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

internal enum class LightEffect(val label: String) {
    RADIAL_BLOOM("Radial Bloom"),
    AURORA_GLOW("Aurora Glow"),
    LIQUID_GLASS("Liquid Glass");

    companion object {
        val Default = RADIAL_BLOOM

        fun fromSetting(name: String?) = entries.firstOrNull { it.name == name } ?: Default
    }
}

@Composable
internal fun LightField(
    effect: LightEffect,
    intensity: Float,
    seconds: Float,
    modifier: Modifier
) {
    val renderer = remember(effect) {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { AgslLight(effect) }
                .onFailure { Log.w(Alarms.LOG, "Using Canvas fallback for ${effect.label}", it) }
                .getOrNull()
        } else null
    }
    Canvas(modifier) {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (Build.VERSION.SDK_INT >= 33 && renderer != null && native.isHardwareAccelerated) {
                renderer.draw(native, size, intensity, seconds)
            } else {
                drawFallback(effect, intensity, seconds)
            }
        }
    }
}

@RequiresApi(33)
private class AgslLight(effect: LightEffect) {
    private val shader = RuntimeShader(shaderSource(effect))
    private val paint = Paint().apply { shader = this@AgslLight.shader }

    fun draw(canvas: android.graphics.Canvas, size: Size, intensity: Float, seconds: Float) {
        shader.setFloatUniform("viewport", size.width, size.height)
        shader.setFloatUniform("level", intensity)
        shader.setFloatUniform("seconds", seconds)
        canvas.drawRect(0f, 0f, size.width, size.height, paint)
    }
}

private fun shaderSource(effect: LightEffect): String {
    val field = when (effect) {
        // Two concentric light fields give the bloom a soft core and a much wider glow.
        LightEffect.RADIAL_BLOOM -> """
            float r = length(p - float2(0.0, -0.06));
            float spread = 0.62 + level * 0.26 + 0.035 * sin(seconds * 0.35);
            float core = exp(-3.1 * r * r / spread);
            field = core * 0.72 + exp(-1.2 * r * r) * 0.28;
        """
        // Broad bands drift on different phases. Their widths keep the gradient soft.
        LightEffect.AURORA_GLOW -> """
            float upper = p.y + 0.23 - 0.15 * sin(p.x * 2.4 + seconds * 0.29);
            float lower = p.y - 0.30 - 0.20 * sin(p.x * 1.8 - seconds * 0.21);
            field = exp(-4.0 * upper * upper) * 0.65
                    + exp(-2.9 * lower * lower) * 0.35;
        """
        // A shallow oval lens bends a procedural light field. A broad rim suggests glass
        // without sampling screen content or creating fine highlights.
        LightEffect.LIQUID_GLASS -> """
            float2 q = p - float2(0.0, -0.04);
            float shape = length(q * float2(1.24, 0.87));
            float lens = exp(-3.4 * shape * shape);
            q += 0.17 * lens * float2(sin(q.y * 4.2 + seconds * 0.23),
                                      cos(q.x * 4.1 - seconds * 0.19));
            float ridge = shape - 0.49 - 0.025 * sin(seconds * 0.25);
            float rim = exp(-85.0 * ridge * ridge);
            field = min(1.0, exp(-3.0 * dot(q, q)) * 0.87 + rim * 0.21);
        """
    }
    return """
        uniform float2 viewport;
        uniform float level;
        uniform float seconds;
        half4 main(float2 xy) {
            float2 p = (xy - viewport * 0.5) / max(min(viewport.x, viewport.y), 1.0);
            float field;
            $field
            float light = clamp(level * (0.57 + 0.48 * field) + 0.022 * field, 0.0, 1.0);
            half3 color = mix(half3(0.086, 0.078, 0.098), half3(1.0, 0.742, 0.576),
                              half(smoothstep(0.0, 0.72, light)));
            color = mix(color, half3(1.0, 0.97, 0.925), half(smoothstep(0.43, 1.0, light)));
            return half4(color, 1.0);
        }
    """.trimIndent()
}

// A gradient approximation preserves the palette and motion on older Android versions.
private fun DrawScope.drawFallback(effect: LightEffect, level: Float, seconds: Float) {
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
    when (effect) {
        LightEffect.RADIAL_BLOOM -> drawRect(
            Brush.radialGradient(
                listOf(peak, peak.copy(alpha = 0.40f), Color.Transparent),
                center = center - Offset(0f, size.height * 0.045f),
                radius = span * (0.55f + level * 0.20f + sin(seconds * 0.35f) * 0.028f)
            )
        )
        LightEffect.AURORA_GLOW -> {
            val drift = sin(seconds * 0.26f)
            drawRect(
                Brush.radialGradient(
                    listOf(peak, peak.copy(alpha = 0.50f), Color.Transparent),
                    center + Offset(size.width * (-0.22f + drift * 0.10f), -size.height * 0.22f),
                    span * 0.66f
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(peak.copy(alpha = 0.80f), Color.Transparent),
                    center + Offset(size.width * 0.30f, size.height * (0.21f + drift * 0.08f)),
                    span * 0.60f
                )
            )
        }
        LightEffect.LIQUID_GLASS -> drawRect(
            Brush.radialGradient(
                0f to peak, 0.30f to peak.copy(alpha = 0.35f),
                0.55f to peak.copy(alpha = 0.58f), 1f to Color.Transparent,
                center = center + Offset(sin(seconds * 0.23f) * size.width * 0.07f, 0f),
                radius = span * 0.60f
            )
        )
    }
}
