package com.dylnezx.matcha.animator.engine.effects.visual.keying

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class MatteChoker : VisualEffect {
    override val name = "Matte Choker"
    override val type = "MatteChoker"

    private var choke = 0.35f // -1..1 (positive erodes, negative dilates)
    private var softness = 0.25f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(AGSL) else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Choke" -> choke = value.coerceIn(-1f, 1f)
            "Softness" -> softness = value.coerceIn(0f, 1f)
        }
    }

    override fun getRequiredPadding(): Float {
        return if (choke < 0f) abs(choke) * 10f else 0f
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("choke", choke)
        s.setFloatUniform("softness", softness)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val blend = abs(choke).coerceIn(0f, 1f)
        if (blend < 0.001f) return bitmap

        val pixels = IntArray(w * h)
        val outPixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val rad = (blend * 6f).roundToInt().coerceIn(1, 8)
        val step = max(1, rad / 2)
        val erode = choke >= 0f
        val edgeLow = 0.5f * (1f - softness)
        val edgeHigh = max(edgeLow + 0.001f, 1f - edgeLow)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val centerPx = pixels[y * w + x]
                val centerA = ((centerPx ushr 24) and 0xFF) / 255f
                var extA = centerA
                var sumA = 0f
                var count = 0
                var bestDilatePx = centerPx

                for (dy in -rad..rad step step) {
                    val sy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -rad..rad step step) {
                        val sx = (x + dx).coerceIn(0, w - 1)
                        val px = pixels[sy * w + sx]
                        val a = ((px ushr 24) and 0xFF) / 255f
                        sumA += a
                        count++
                        if (erode) {
                            if (a < extA) extA = a
                        } else if (a > extA) {
                            extA = a
                            bestDilatePx = px
                        }
                    }
                }

                val avgA = sumA / max(count, 1)
                val chokedA = avgA + (extA - avgA) * blend
                val finalA = if (chokedA <= 0.001f) {
                    0f
                } else if (chokedA >= 0.999f) {
                    1f
                } else {
                    val t = ((chokedA - edgeLow) / (edgeHigh - edgeLow)).coerceIn(0f, 1f)
                    t * t * (3f - 2f * t)
                }

                val srcColor = if (!erode && centerA < 0.05f) bestDilatePx else centerPx
                val outAi = (finalA * 255f).toInt().coerceIn(0, 255)
                outPixels[y * w + x] = if (outAi == 0) 0 else (outAi shl 24) or (srcColor and 0x00FFFFFF)
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float choke;
            uniform float softness;

            half4 main(float2 coord) {
                half4 center = image.eval(coord);
                float blend = clamp(abs(choke), 0.0, 1.0);
                if (blend < 0.001) return center;
                float rad = max(1.0, blend * 6.0);
                float extA = float(center.a);
                float sumA = float(center.a);
                half4 bestSample = center;

                for (int i = 0; i < 8; i++) {
                    float angle = float(i) * 0.785398;
                    half4 s = image.eval(coord + float2(cos(angle), sin(angle)) * rad);
                    float sa = float(s.a);
                    sumA += sa;
                    if (choke >= 0.0) {
                        extA = min(extA, sa);
                    } else if (sa > extA) {
                        extA = sa;
                        bestSample = s;
                    }
                }

                float avgA = sumA / 9.0;
                float chokedA = mix(avgA, extA, blend);
                float edgeLow = 0.5 * (1.0 - softness);
                float edgeHigh = max(edgeLow + 0.001, 1.0 - edgeLow);
                float finalA = (chokedA <= 0.001) ? 0.0 : ((chokedA >= 0.999) ? 1.0 : smoothstep(edgeLow, edgeHigh, chokedA));

                half4 base = (choke < 0.0 && center.a < 0.05 && bestSample.a > 0.01) ? bestSample : center;
                if (base.a <= 0.001 || finalA <= 0.001) return half4(0.0);
                float3 rgb = float3(base.rgb) / float(base.a);
                return half4(half3(rgb * finalA), half(finalA));
            }
        """.trimIndent()
    }
}
