package com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import java.util.Random

class VhsTracking : VisualEffect {
    override val name = "VHS Tracking"
    override val type = "VhsTracking"

    private var noise = 0.3f
    private var jitter = 5.0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Noise" -> noise = value
            "Jitter" -> jitter = value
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
            setFloatUniform("noise", noise)
            setFloatUniform("jitter", jitter)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float noise;
            uniform float jitter;

            float rand(float2 co) {
                return fract(sin(dot(co, float2(12.9898, 78.233))) * 43758.5453);
            }

            half4 main(float2 coord) {
                float j = (rand(float2(coord.y, 1.0)) - 0.5) * jitter;
                half4 c = image.eval(float2(coord.x + j, coord.y));
                float n = (rand(coord) - 0.5) * noise * c.a;
                return half4(clamp(c.rgb + half3(n), 0.0, c.a), c.a);
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val outPixels = IntArray(width * height)
        val random = Random(1337)

        val jFactor = jitter.toInt().coerceAtLeast(1)
        val nFactor = (noise * 255f).toInt()

        for (y in 0 until height) {
            val lineJitter = if (y % 8 < 2) (random.nextInt(jFactor * 2 + 1) - jFactor) else 0
            for (x in 0 until width) {
                val sampleX = (x + lineJitter).coerceIn(0, width - 1)
                val c = pixels[y * width + sampleX]
                val a = (c ushr 24) and 0xFF
                val n = if (nFactor > 0) random.nextInt(nFactor * 2 + 1) - nFactor else 0
                val r = (((c ushr 16) and 0xFF) + n).coerceIn(0, 255)
                val g = (((c ushr 8) and 0xFF) + n).coerceIn(0, 255)
                val b = ((c and 0xFF) + n).coerceIn(0, 255)
                outPixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}
