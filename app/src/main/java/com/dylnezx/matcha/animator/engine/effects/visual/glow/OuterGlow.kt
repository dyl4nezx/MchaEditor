package com.dylnezx.matcha.animator.engine.effects.visual.glow

import android.graphics.*
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class OuterGlow : VisualEffect {
    override val name = "Outer Glow"
    override val type = "OuterGlow"

    private var radius = 15.0f
    private var intensity = 1.0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Radius" -> radius = value
            "Intensity" -> intensity = value
        }
    }

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader(AGSL)
        } else {
            null
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        return shader?.apply {
            setFloatUniform("radius", radius)
            setFloatUniform("intensity", intensity)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float radius;
            uniform float intensity;

            half4 main(float2 coord) {
                half4 center = image.eval(coord);
                half4 glow = half4(0.0);
                float samples = 8.0;
                for (float i = 0.0; i < 8.0; i += 1.0) {
                    float angle = i * 0.785398;
                    float2 offset = float2(cos(angle), sin(angle)) * radius;
                    glow += image.eval(coord + offset);
                }
                glow /= samples;
                half outA = max(center.a, glow.a * intensity * 0.5);
                half3 combined = center.rgb + glow.rgb * intensity * (1.0 - center.a);
                return half4(clamp(combined, 0.0, outA), outA);
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        
        val rad = radius.coerceAtLeast(1f)
        val glowPaint = Paint().apply {
            isAntiAlias = true
            isFilterBitmap = true
            alpha = (intensity * 120).toInt().coerceIn(0, 255)
        }
        val scaled = Bitmap.createScaledBitmap(bitmap, (width / rad.toInt().coerceAtLeast(1)).coerceAtLeast(4), (height / rad.toInt().coerceAtLeast(1)).coerceAtLeast(4), true)
        canvas.drawBitmap(scaled, null, RectF(-rad, -rad, width + rad, height + rad), glowPaint)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        return output
    }

    override fun getRequiredPadding(): Float = radius * 1.5f
}
