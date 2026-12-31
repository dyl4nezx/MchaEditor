package com.dylnezx.matcha.animator.engine.effects.visual.distortwave

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

class Swirl : VisualEffect {
    override val name = "Swirl"
    override val type = "Swirl"

    private var strength = 2.5f
    private var radius = 0.7f
    private var centerX = 0.5f
    private var centerY = 0.5f
    private var resX = 1080f
    private var resY = 1920f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(AGSL) else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Strength", "Angle" -> strength = value.coerceIn(-12f, 12f)
            "Radius" -> radius = value.coerceIn(0.05f, 1.5f)
            "CenterX" -> centerX = value.coerceIn(0f, 1f)
            "CenterY" -> centerY = value.coerceIn(0f, 1f)
            "resolutionX" -> resX = value.coerceAtLeast(1f)
            "resolutionY" -> resY = value.coerceAtLeast(1f)
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("strength", strength)
        s.setFloatUniform("radius", radius)
        s.setFloatUniform("center", centerX, centerY)
        s.setFloatUniform("resolution", resX.coerceAtLeast(1f), resY.coerceAtLeast(1f))
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)

        val cx = centerX * w
        val cy = centerY * h
        val radPx = max(minOf(w, h) * radius * 0.5f, 1f)

        for (y in 0 until h) {
            val dy = y - cy
            for (x in 0 until w) {
                val dx = x - cx
                val dist = hypot(dx, dy)
                if (dist < radPx) {
                    val t = 1f - dist / radPx
                    val theta = t * t * strength
                    val cs = cos(theta.toDouble()).toFloat()
                    val sn = sin(theta.toDouble()).toFloat()
                    val sx = (cx + dx * cs - dy * sn).toInt().coerceIn(0, w - 1)
                    val sy = (cy + dx * sn + dy * cs).toInt().coerceIn(0, h - 1)
                    dst[y * w + x] = src[sy * w + sx]
                } else {
                    dst[y * w + x] = src[y * w + x]
                }
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float strength;
            uniform float radius;
            uniform float2 center;
            uniform float2 resolution;

            half4 main(float2 coord) {
                float2 cPx = center * resolution;
                float radPx = max(min(resolution.x, resolution.y) * radius * 0.5, 1.0);
                float2 d = coord - cPx;
                float dist = length(d);
                if (dist < radPx) {
                    float t = 1.0 - dist / radPx;
                    float theta = t * t * strength;
                    float cs = cos(theta);
                    float sn = sin(theta);
                    float2 rot = float2(d.x * cs - d.y * sn, d.x * sn + d.y * cs);
                    return image.eval(cPx + rot);
                }
                return image.eval(coord);
            }
        """.trimIndent()
    }
}
