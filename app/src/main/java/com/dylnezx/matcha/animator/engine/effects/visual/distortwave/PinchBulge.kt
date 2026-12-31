package com.dylnezx.matcha.animator.engine.effects.visual.distortwave

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

class PinchBulge : VisualEffect {
    override val name = "Pinch / Bulge"
    override val type = "PinchBulge"

    private var strength = 0.45f
    private var radius = 0.6f
    private var centerX = 0.5f
    private var centerY = 0.5f
    private var resX = 1080f
    private var resY = 1920f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(AGSL) else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Strength" -> strength = value.coerceIn(-1f, 1f)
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
        val exp = if (strength >= 0f) 1f + strength * 1.4f else 1f / (1f - strength * 1.4f)

        for (y in 0 until h) {
            val dy = y - cy
            for (x in 0 until w) {
                val dx = x - cx
                val dist = hypot(dx, dy)
                if (dist < radPx && dist > 0.001f) {
                    val norm = dist / radPx
                    val factor = norm.pow(exp) / norm
                    val sx = (cx + dx * factor).toInt().coerceIn(0, w - 1)
                    val sy = (cy + dy * factor).toInt().coerceIn(0, h - 1)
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
                if (dist < radPx && dist > 0.001) {
                    float norm = dist / radPx;
                    float expVal = (strength >= 0.0) ? (1.0 + strength * 1.4) : (1.0 / (1.0 - strength * 1.4));
                    float factor = pow(norm, expVal) / norm;
                    return image.eval(cPx + d * factor);
                }
                return image.eval(coord);
            }
        """.trimIndent()
    }
}
