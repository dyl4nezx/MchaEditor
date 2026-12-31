package com.dylnezx.matcha.animator.engine.effects.visual.backgroundnoisegrain

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class Vignette : VisualEffect {
    override val name = "Vignette"
    override val type = "Vignette"

    private var radius = 0.75f
    private var softness = 0.45f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Radius" -> radius = value
            "Softness" -> softness = value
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
            setFloatUniform("softness", softness)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float radius;
            uniform float softness;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                float2 uv = (coord / float2(1080.0, 1920.0)) - 0.5;
                float len = length(uv);
                float vig = smoothstep(radius, radius - softness, len);
                return half4(c.rgb * vig, c.a);
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val cx = width / 2f
        val cy = height / 2f
        val maxDist = Math.sqrt((cx * cx + cy * cy).toDouble()).toFloat()
        val r = radius.coerceIn(0.1f, 1.5f) * maxDist
        val s = (softness.coerceIn(0.01f, 1f) * maxDist).coerceAtLeast(1f)

        for (y in 0 until height) {
            val dy = y - cy
            for (x in 0 until width) {
                val dx = x - cx
                val dist = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                val vig = ((r - dist) / s + 0.5f).coerceIn(0f, 1f)
                val idx = y * width + x
                val c = pixels[idx]
                val a = (c ushr 24) and 0xFF
                val red = (((c ushr 16) and 0xFF) * vig).toInt()
                val green = (((c ushr 8) and 0xFF) * vig).toInt()
                val blue = ((c and 0xFF) * vig).toInt()
                pixels[idx] = (a shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }
}
