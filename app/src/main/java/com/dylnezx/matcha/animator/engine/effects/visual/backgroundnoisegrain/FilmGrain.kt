package com.dylnezx.matcha.animator.engine.effects.visual.backgroundnoisegrain

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import java.util.Random

class FilmGrain : VisualEffect {
    override val name = "Film Grain"
    override val type = "FilmGrain"

    private var amount = 0.25f
    private var size = 1.5f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Amount" -> amount = value
            "Size" -> size = value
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
            setFloatUniform("amount", amount)
            setFloatUniform("size", size)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float amount;
            uniform float size;

            float hash(float2 p) {
                return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
            }

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                float noise = (hash(floor(coord / max(size, 0.5))) - 0.5) * 2.0;
                half3 grained = c.rgb + half3(noise * amount) * c.a;
                return half4(clamp(grained, 0.0, c.a), c.a);
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val random = Random(42)
        val grainRange = (amount * 128f).toInt().coerceAtLeast(1)

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            val g = random.nextInt(grainRange * 2 + 1) - grainRange
            val r = (((c ushr 16) and 0xFF) + g).coerceIn(0, 255)
            val gr = (((c ushr 8) and 0xFF) + g).coerceIn(0, 255)
            val b = ((c and 0xFF) + g).coerceIn(0, 255)
            pixels[i] = (a shl 24) or (r shl 16) or (gr shl 8) or b
        }
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }
}
