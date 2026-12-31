package com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class Scanlines : VisualEffect {
    override val name = "Scanlines"
    override val type = "Scanlines"

    private var count = 150.0f
    private var opacity = 0.4f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Count" -> count = value
            "Opacity" -> opacity = value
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
            setFloatUniform("count", count)
            setFloatUniform("opacity", opacity)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float count;
            uniform float opacity;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                float line = sin((coord.y / 1920.0) * count * 6.28) * 0.5 + 0.5;
                half3 scanned = c.rgb * (1.0 - line * opacity);
                return half4(scanned, c.a);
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
        val lineSpacing = (height / count.coerceAtLeast(10f)).toInt().coerceAtLeast(2)

        for (y in 0 until height) {
            val isDarkLine = (y % lineSpacing) == 0
            val darkFactor = if (isDarkLine) 1f - opacity.coerceIn(0f, 1f) else 1f
            for (x in 0 until width) {
                val idx = y * width + x
                val c = pixels[idx]
                val a = (c ushr 24) and 0xFF
                val r = (((c ushr 16) and 0xFF) * darkFactor).toInt()
                val g = (((c ushr 8) and 0xFF) * darkFactor).toInt()
                val b = ((c and 0xFF) * darkFactor).toInt()
                outPixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}
