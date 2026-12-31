package com.dylnezx.matcha.animator.engine.effects.visual.keying

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.hypot
import kotlin.math.max

class ChromaKey : VisualEffect {
    override val name = "Chroma Key"
    override val type = "ChromaKey"

    private var keyColor = Color.rgb(0, 210, 60)
    private var threshold = 0.32f
    private var feather = 0.12f
    private var spillSuppression = 0.5f
    private var invert = 0f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(AGSL) else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Threshold" -> threshold = value.coerceIn(0.01f, 1.0f)
            "Feather" -> feather = value.coerceIn(0.0f, 0.6f)
            "SpillSuppression", "Spill" -> spillSuppression = value.coerceIn(0.0f, 1.0f)
            "Invert" -> invert = value.coerceIn(0.0f, 1.0f)
        }
    }

    override fun setColorParameter(name: String, colorInt: Int) {
        if (name == "KeyColor" || name == "Color") {
            keyColor = colorInt
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        val kr = Color.red(keyColor) / 255f
        val kg = Color.green(keyColor) / 255f
        val kb = Color.blue(keyColor) / 255f
        s.setFloatUniform("keyRgb", kr, kg, kb)
        s.setFloatUniform("threshold", threshold)
        s.setFloatUniform("feather", feather)
        s.setFloatUniform("spill", spillSuppression)
        s.setFloatUniform("invert", invert)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val kr = Color.red(keyColor) / 255f
        val kg = Color.green(keyColor) / 255f
        val kb = Color.blue(keyColor) / 255f
        val keyCb = -0.1687f * kr - 0.3313f * kg + 0.5f * kb
        val keyCr = 0.5f * kr - 0.4187f * kg - 0.0813f * kb
        val low = threshold - feather * 0.5f
        val high = threshold + feather * 0.5f
        val span = max(high - low, 0.001f)
        val isInverted = invert > 0.5f

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            if (a == 0) {
                pixels[i] = 0
                continue
            }
            var r = ((c ushr 16) and 0xFF) / 255f
            var g = ((c ushr 8) and 0xFF) / 255f
            var b = (c and 0xFF) / 255f

            val cb = -0.1687f * r - 0.3313f * g + 0.5f * b
            val cr = 0.5f * r - 0.4187f * g - 0.0813f * b
            val dist = hypot(cb - keyCb, cr - keyCr)

            val t = ((dist - low) / span).coerceIn(0f, 1f)
            var matte = t * t * (3f - 2f * t)
            if (isInverted) matte = 1f - matte

            val outA = ((a / 255f) * matte * 255f).toInt().coerceIn(0, 255)
            if (outA == 0) {
                pixels[i] = 0
                continue
            }

            if (!isInverted && spillSuppression > 0.001f) {
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                val spillAmt = (1f - (dist / max(threshold + feather, 0.01f)).coerceIn(0f, 1f)) * spillSuppression
                r = r + (luma - r) * spillAmt
                g = g + (luma - g) * spillAmt
                b = b + (luma - b) * spillAmt
            }

            val ri = (r * 255f).toInt().coerceIn(0, 255)
            val gi = (g * 255f).toInt().coerceIn(0, 255)
            val bi = (b * 255f).toInt().coerceIn(0, 255)
            pixels[i] = (outA shl 24) or (ri shl 16) or (gi shl 8) or bi
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float3 keyRgb;
            uniform float threshold;
            uniform float feather;
            uniform float spill;
            uniform float invert;

            float2 toCbCr(float3 rgb) {
                float cb = -0.1687 * rgb.r - 0.3313 * rgb.g + 0.5 * rgb.b;
                float cr = 0.5 * rgb.r - 0.4187 * rgb.g - 0.0813 * rgb.b;
                return float2(cb, cr);
            }

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                float3 rgb = clamp(float3(c.rgb) / float(c.a), 0.0, 1.0);

                float dist = length(toCbCr(rgb) - toCbCr(keyRgb));
                float low = threshold - feather * 0.5;
                float high = max(low + 0.001, threshold + feather * 0.5);
                float matte = smoothstep(low, high, dist);
                if (invert > 0.5) {
                    matte = 1.0 - matte;
                }

                float outA = float(c.a) * matte;
                if (outA <= 0.001) return half4(0.0);

                if (invert <= 0.5 && spill > 0.001) {
                    float luma = dot(rgb, float3(0.299, 0.587, 0.114));
                    float spillAmt = (1.0 - clamp(dist / max(threshold + feather, 0.01), 0.0, 1.0)) * spill;
                    rgb = mix(rgb, float3(luma), spillAmt);
                }

                return half4(half3(clamp(rgb, 0.0, 1.0) * outA), half(outA));
            }
        """.trimIndent()
    }
}
