package com.dylnezx.matcha.animator.engine.effects.visual.maskedgestransition

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class WipeTransition : VisualEffect {
    override val name = "Wipe Transition"
    override val type = "WipeTransition"

    private var progress = 0.5f
    private var feather = 0.1f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Progress" -> progress = value
            "Feather" -> feather = value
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
            setFloatUniform("progress", progress)
            setFloatUniform("feather", feather)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float progress;
            uniform float feather;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                float normX = coord.x / 1080.0;
                float edge = progress;
                float alphaMult = smoothstep(edge - feather, edge + feather, normX);
                return c * (1.0 - alphaMult);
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

        val splitX = (progress * width)
        val fPx = (feather * width).coerceAtLeast(1f)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
                val c = pixels[idx]
                val a = (c ushr 24) and 0xFF
                val mult = ((splitX - x) / fPx + 0.5f).coerceIn(0f, 1f)
                val newA = (a * mult).toInt()
                outPixels[idx] = (newA shl 24) or (c and 0x00FFFFFF)
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}
