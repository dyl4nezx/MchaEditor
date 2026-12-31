package com.dylnezx.matcha.animator.engine.effects.visual.colors

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

/**
 * Editable 2-color Duotone building block with customizable shadow & highlight colors.
 */
class Duotone : VisualEffect {
    override val name = "Duotone"
    override val type = "Duotone"

    private var darkColor: Int = Color.rgb(16, 24, 68)
    private var lightColor: Int = Color.rgb(255, 190, 85)
    private var mix: Float = 1f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader(AGSL)
        } else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Mix" -> mix = value.coerceIn(0f, 1f)
            "DarkColor" -> darkColor = value.toLong().toInt()
            "LightColor" -> lightColor = value.toLong().toInt()
        }
    }

    override fun setColorParameter(name: String, colorInt: Int) {
        when (name) {
            "DarkColor" -> darkColor = colorInt
            "LightColor" -> lightColor = colorInt
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("darkCol", Color.red(darkColor) / 255f, Color.green(darkColor) / 255f, Color.blue(darkColor) / 255f)
        s.setFloatUniform("lightCol", Color.red(lightColor) / 255f, Color.green(lightColor) / 255f, Color.blue(lightColor) / 255f)
        s.setFloatUniform("mixAmount", mix)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val dr = Color.red(darkColor); val dg = Color.green(darkColor); val db = Color.blue(darkColor)
        val lr = Color.red(lightColor); val lg = Color.green(lightColor); val lb = Color.blue(lightColor)

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            if (a == 0) {
                pixels[i] = 0
                continue
            }
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val lum = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 255f) / 255f
            val tr = dr + (lr - dr) * lum
            val tg = dg + (lg - dg) * lum
            val tb = db + (lb - db) * lum
            val nr = (r * (1f - mix) + tr * mix).toInt().coerceIn(0, 255)
            val ng = (g * (1f - mix) + tg * mix).toInt().coerceIn(0, 255)
            val nb = (b * (1f - mix) + tb * mix).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float3 darkCol;
            uniform float3 lightCol;
            uniform float mixAmount;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                float3 straight = clamp(float3(c.rgb) / c.a, 0.0, 1.0);
                float lum = dot(straight, float3(0.299, 0.587, 0.114));
                float3 mapped = mix(darkCol, lightCol, lum);
                float3 outRgb = mix(straight, mapped, clamp(mixAmount, 0.0, 1.0));
                return half4(outRgb * c.a, c.a);
            }
        """.trimIndent()
    }
}
