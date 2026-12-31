package com.dylnezx.matcha.animator.engine.effects.visual.colors

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.pow
import kotlin.math.roundToInt

class SpectralMap : VisualEffect {
    override val type = "colors.spectral_map"
    override val name = "Spectral Map"

    private var phase: Float = 0f
    private var repeatCount: Float = 1f
    private var alphaVal: Float = 1f
    private var squeeze: Float = 0f
    private var saturation: Float = 0f
    private var reverse: Float = 0f
    private var scaleBrightness: Float = 0f

    private var color1R: Float = 1f
    private var color1G: Float = 0f
    private var color1B: Float = 0f

    private var color2R: Float = 0f
    private var color2G: Float = 1f
    private var color2B: Float = 0f

    private var color3R: Float = 0f
    private var color3G: Float = 0f
    private var color3B: Float = 1f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader(AGSL)
        } else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "phase" -> phase = value
            "repeat" -> repeatCount = value
            "alpha" -> alphaVal = value
            "squeeze" -> squeeze = value
            "saturation" -> saturation = value
            "reverse" -> reverse = value
            "scaleBrightness" -> scaleBrightness = value
            "Color1", "redColor" -> setColorParameter("Color1", value.toLong().toInt())
            "Color2", "greenColor" -> setColorParameter("Color2", value.toLong().toInt())
            "Color3", "blueColor" -> setColorParameter("Color3", value.toLong().toInt())
        }
    }

    override fun setColorParameter(name: String, colorInt: Int) {
        val r = Color.red(colorInt) / 255f
        val g = Color.green(colorInt) / 255f
        val b = Color.blue(colorInt) / 255f
        when (name) {
            "Color1", "redColor" -> {
                color1R = r
                color1G = g
                color1B = b
            }
            "Color2", "greenColor" -> {
                color2R = r
                color2G = g
                color2B = b
            }
            "Color3", "blueColor" -> {
                color3R = r
                color3G = g
                color3B = b
            }
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("phase", phase)
        s.setFloatUniform("repeatCount", repeatCount)
        s.setFloatUniform("alphaVal", alphaVal)
        s.setFloatUniform("squeeze", squeeze)
        s.setFloatUniform("sat", saturation)
        s.setFloatUniform("rev", reverse)
        s.setFloatUniform("scaleB", scaleBrightness)
        s.setFloatUniform("color1", color1R, color1G, color1B)
        s.setFloatUniform("color2", color2R, color2G, color2B)
        s.setFloatUniform("color3", color3R, color3G, color3B)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val satScale = (1f + saturation).coerceIn(0f, 2f)
        val amt = alphaVal.coerceIn(0f, 1f)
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
            val luma = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 1f)
            var t = if (reverse > 0.5f) 1f - luma else luma
            t = t.pow(1f + squeeze * 5f)
            val wrapped = ((t * repeatCount + phase) % 1f).let { if (it < 0f) it + 1f else it }
            val pos = wrapped * 3f

            var sr: Float
            var sg: Float
            var sb: Float
            when {
                pos < 1f -> {
                    val u = pos
                    sr = color1R + (color2R - color1R) * u
                    sg = color1G + (color2G - color1G) * u
                    sb = color1B + (color2B - color1B) * u
                }
                pos < 2f -> {
                    val u = pos - 1f
                    sr = color2R + (color3R - color2R) * u
                    sg = color2G + (color3G - color2G) * u
                    sb = color2B + (color3B - color2B) * u
                }
                else -> {
                    val u = (pos - 2f).coerceIn(0f, 1f)
                    sr = color3R + (color1R - color3R) * u
                    sg = color3G + (color1G - color3G) * u
                    sb = color3B + (color1B - color3B) * u
                }
            }

            if (satScale != 1f) {
                val specLuma = 0.299f * sr + 0.587f * sg + 0.114f * sb
                sr = (specLuma + (sr - specLuma) * satScale).coerceIn(0f, 1f)
                sg = (specLuma + (sg - specLuma) * satScale).coerceIn(0f, 1f)
                sb = (specLuma + (sb - specLuma) * satScale).coerceIn(0f, 1f)
            }

            if (scaleBrightness > 0.5f) {
                sr *= luma
                sg *= luma
                sb *= luma
            }

            val fr = ((r * (1f - amt) + sr * amt) * 255f).roundToInt().coerceIn(0, 255)
            val fg = ((g * (1f - amt) + sg * amt) * 255f).roundToInt().coerceIn(0, 255)
            val fb = ((b * (1f - amt) + sb * amt) * 255f).roundToInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (fr shl 16) or (fg shl 8) or fb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float phase, repeatCount, alphaVal, squeeze, sat, rev, scaleB;
            uniform float3 color1;
            uniform float3 color2;
            uniform float3 color3;

            half4 main(float2 fragCoord) {
                half4 color = image.eval(fragCoord);
                if (color.a <= 0.001) return half4(0.0);
                float3 straight = clamp(float3(color.rgb) / float(color.a), 0.0, 1.0);
                float luma = dot(straight, float3(0.299, 0.587, 0.114));

                float t = (rev > 0.5) ? (1.0 - luma) : luma;
                t = pow(max(t, 0.0), 1.0 + squeeze * 5.0);
                t = fract((t * repeatCount) + phase);
                float pos = t * 3.0;

                float3 spec;
                if (pos < 1.0) {
                    spec = mix(color1, color2, pos);
                } else if (pos < 2.0) {
                    spec = mix(color2, color3, pos - 1.0);
                } else {
                    spec = mix(color3, color1, clamp(pos - 2.0, 0.0, 1.0));
                }

                float specLuma = dot(spec, float3(0.299, 0.587, 0.114));
                float satScale = clamp(1.0 + sat, 0.0, 2.0);
                spec = clamp(mix(float3(specLuma), spec, satScale), 0.0, 1.0);

                if (scaleB > 0.5) {
                    spec *= luma;
                }

                float3 finalColor = mix(straight, spec, clamp(alphaVal, 0.0, 1.0));
                return half4(half3(finalColor * float(color.a)), color.a);
            }
        """.trimIndent()
    }
}