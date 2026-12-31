package com.dylnezx.matcha.animator.engine.effects.visual.backgroundnoisegrain

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import java.util.Random

class StaticNoise : VisualEffect {
    override val name = "Static Noise"
    override val type = "StaticNoise"

    private var intensity = 0.2f

    override fun setParameter(name: String, value: Float) {
        if (name == "Intensity") {
            intensity = value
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
            setFloatUniform("intensity", intensity)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float intensity;

            float rand(float2 co) {
                return fract(sin(dot(co, float2(12.9898, 78.233))) * 43758.5453);
            }

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                float n = rand(coord) * intensity * c.a;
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
        val random = Random(99)
        val nRange = (intensity * 255f).toInt()

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            val n = if (nRange > 0) random.nextInt(nRange) else 0
            val r = (((c ushr 16) and 0xFF) + n).coerceIn(0, 255)
            val g = (((c ushr 8) and 0xFF) + n).coerceIn(0, 255)
            val b = ((c and 0xFF) + n).coerceIn(0, 255)
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }
}
