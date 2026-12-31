package com.dylnezx.matcha.animator.engine.effects.visual.glow

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.cos
import kotlin.math.sin

class InnerGlow : VisualEffect {
    override val name = "Inner Glow"
    override val type = "InnerGlow"

    private var radius = 14.0f
    private var intensity = 1.0f
    private var glowColor = Color.rgb(255, 220, 120)

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(AGSL) else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Radius" -> radius = value.coerceIn(1f, 80f)
            "Intensity" -> intensity = value.coerceIn(0f, 3f)
        }
    }

    override fun setColorParameter(name: String, colorInt: Int) {
        if (name == "GlowColor" || name == "Color") {
            glowColor = colorInt
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("radius", radius)
        s.setFloatUniform("intensity", intensity)
        s.setFloatUniform(
            "glowCol",
            Color.red(glowColor) / 255f,
            Color.green(glowColor) / 255f,
            Color.blue(glowColor) / 255f
        )
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)

        val gr = Color.red(glowColor) / 255f
        val gg = Color.green(glowColor) / 255f
        val gb = Color.blue(glowColor) / 255f
        val offsets = Array(8) { i ->
            val a = i * (Math.PI / 4.0)
            Pair((cos(a) * radius).toInt(), (sin(a) * radius).toInt())
        }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = src[y * w + x]
                val a = (c ushr 24) and 0xFF
                if (a == 0) {
                    dst[y * w + x] = 0
                    continue
                }
                var minAlpha = 1f
                for (ring in 1..2) {
                    val scale = ring * 0.5f
                    for ((ox, oy) in offsets) {
                        val sx = x + (ox * scale).toInt()
                        val sy = y + (oy * scale).toInt()
                        val sa = if (sx in 0 until w && sy in 0 until h) {
                            ((src[sy * w + sx] ushr 24) and 0xFF) / 255f
                        } else {
                            0f
                        }
                        if (sa < minAlpha) minAlpha = sa
                    }
                }
                val edgeFactor = ((1f - minAlpha) * intensity).coerceIn(0f, 1f)
                val r = ((c ushr 16) and 0xFF) / 255f
                val g = ((c ushr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f

                val nr = ((r + gr * edgeFactor).coerceIn(0f, 1f) * 255f).toInt()
                val ng = ((g + gg * edgeFactor).coerceIn(0f, 1f) * 255f).toInt()
                val nb = ((b + gb * edgeFactor).coerceIn(0f, 1f) * 255f).toInt()
                dst[y * w + x] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float radius;
            uniform float intensity;
            uniform float3 glowCol;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                float minA = 1.0;
                for (int r = 1; r <= 2; r++) {
                    float rad = radius * (float(r) * 0.5);
                    for (int i = 0; i < 8; i++) {
                        float ang = float(i) * 0.785398;
                        half4 s = image.eval(coord + float2(cos(ang), sin(ang)) * rad);
                        minA = min(minA, float(s.a));
                    }
                }
                float edge = clamp((1.0 - minA) * intensity, 0.0, 1.0);
                float3 rgb = float3(c.rgb) / float(c.a);
                float3 outRgb = clamp(rgb + glowCol * edge, 0.0, 1.0);
                return half4(half3(outRgb * float(c.a)), c.a);
            }
        """.trimIndent()
    }
}
