package com.dylnezx.matcha.animator.engine.effects.visual.colors

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

/**
 * 3-stop Gradient Map: maps pixel luminance across Shadow -> Midtone -> Highlight colors.
 */
class GradientMap : VisualEffect {
    override val name = "Gradient Map"
    override val type = "GradientMap"

    private var shadowColor: Int = Color.rgb(18, 12, 58)
    private var midColor: Int = Color.rgb(210, 48, 120)
    private var highlightColor: Int = Color.rgb(255, 224, 120)
    private var mix: Float = 1f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader(AGSL)
        } else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Mix" -> mix = value.coerceIn(0f, 1f)
            "ShadowColor" -> shadowColor = value.toLong().toInt()
            "MidColor" -> midColor = value.toLong().toInt()
            "HighlightColor" -> highlightColor = value.toLong().toInt()
        }
    }

    override fun setColorParameter(name: String, colorInt: Int) {
        when (name) {
            "ShadowColor" -> shadowColor = colorInt
            "MidColor" -> midColor = colorInt
            "HighlightColor" -> highlightColor = colorInt
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("shadowCol", Color.red(shadowColor) / 255f, Color.green(shadowColor) / 255f, Color.blue(shadowColor) / 255f)
        s.setFloatUniform("midCol", Color.red(midColor) / 255f, Color.green(midColor) / 255f, Color.blue(midColor) / 255f)
        s.setFloatUniform("highCol", Color.red(highlightColor) / 255f, Color.green(highlightColor) / 255f, Color.blue(highlightColor) / 255f)
        s.setFloatUniform("mixAmount", mix)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val sr = Color.red(shadowColor); val sg = Color.green(shadowColor); val sb = Color.blue(shadowColor)
        val mr = Color.red(midColor); val mg = Color.green(midColor); val mb = Color.blue(midColor)
        val hr = Color.red(highlightColor); val hg = Color.green(highlightColor); val hb = Color.blue(highlightColor)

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
            val gr: Float; val gg: Float; val gb: Float
            if (lum < 0.5f) {
                val t = lum * 2f
                gr = sr + (mr - sr) * t
                gg = sg + (mg - sg) * t
                gb = sb + (mb - sb) * t
            } else {
                val t = (lum - 0.5f) * 2f
                gr = mr + (hr - mr) * t
                gg = mg + (hg - mg) * t
                gb = mb + (hb - mb) * t
            }
            val nr = (r * (1f - mix) + gr * mix).toInt().coerceIn(0, 255)
            val ng = (g * (1f - mix) + gg * mix).toInt().coerceIn(0, 255)
            val nb = (b * (1f - mix) + gb * mix).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float3 shadowCol;
            uniform float3 midCol;
            uniform float3 highCol;
            uniform float mixAmount;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                float3 straight = clamp(float3(c.rgb) / c.a, 0.0, 1.0);
                float lum = dot(straight, float3(0.299, 0.587, 0.114));
                float3 mapped = lum < 0.5
                    ? mix(shadowCol, midCol, lum * 2.0)
                    : mix(midCol, highCol, (lum - 0.5) * 2.0);
                float3 outRgb = mix(straight, mapped, clamp(mixAmount, 0.0, 1.0));
                return half4(outRgb * c.a, c.a);
            }
        """.trimIndent()
    }
}
