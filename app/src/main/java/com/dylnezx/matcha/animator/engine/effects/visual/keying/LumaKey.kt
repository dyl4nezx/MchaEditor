package com.dylnezx.matcha.animator.engine.effects.visual.keying

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.max
import kotlin.math.min

class LumaKey : VisualEffect {
    override val name = "Luma Key"
    override val type = "LumaKey"

    private var low = 0.0f
    private var high = 0.35f
    private var feather = 0.08f
    private var invert = 0.0f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(AGSL) else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Low" -> low = value.coerceIn(0f, 1f)
            "High" -> high = value.coerceIn(0f, 1f)
            "Feather" -> feather = value.coerceIn(0f, 0.5f)
            "Invert" -> invert = value.coerceIn(0f, 1f)
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        val lo = min(low, high)
        val hi = max(low, high)
        s.setFloatUniform("low", lo)
        s.setFloatUniform("high", hi)
        s.setFloatUniform("feather", feather)
        s.setFloatUniform("invert", invert)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val lo = min(low, high)
        val hi = max(low, high)
        val f = max(feather, 0.001f)
        val isInverted = invert > 0.5f

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            if (a == 0) {
                pixels[i] = 0
                continue
            }
            val r = ((c ushr 16) and 0xFF) / 255f
            val g = ((c ushr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val luma = 0.299f * r + 0.587f * g + 0.114f * b

            // Distance inside [lo, hi] -> keyed out (matte = 0)
            val tLow = if (lo <= 0.0001f) 0f else smoothstep(lo - f, lo + f * 0.25f, luma)
            val tHigh = if (hi >= 0.9999f) 0f else 1f - smoothstep(hi - f * 0.25f, hi + f, luma)
            val inRange = if (lo <= 0.0001f) tHigh else if (hi >= 0.9999f) tLow else min(tLow, tHigh)
            var matte = 1f - inRange
            if (isInverted) matte = 1f - matte

            val outA = (a * matte).toInt().coerceIn(0, 255)
            pixels[i] = if (outA == 0) 0 else (outA shl 24) or (c and 0x00FFFFFF)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val span = max(edge1 - edge0, 0.0001f)
        val t = ((x - edge0) / span).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float low;
            uniform float high;
            uniform float feather;
            uniform float invert;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                float3 rgb = clamp(float3(c.rgb) / float(c.a), 0.0, 1.0);
                float luma = dot(rgb, float3(0.299, 0.587, 0.114));

                float f = max(feather, 0.001);
                float tLow = (low <= 0.0001) ? 0.0 : smoothstep(low - f, low + f * 0.25, luma);
                float tHigh = (high >= 0.9999) ? 0.0 : (1.0 - smoothstep(high - f * 0.25, high + f, luma));
                float inRange = (low <= 0.0001) ? tHigh : ((high >= 0.9999) ? tLow : min(tLow, tHigh));
                float matte = 1.0 - inRange;
                if (invert > 0.5) matte = 1.0 - matte;

                return c * half(matte);
            }
        """.trimIndent()
    }
}
