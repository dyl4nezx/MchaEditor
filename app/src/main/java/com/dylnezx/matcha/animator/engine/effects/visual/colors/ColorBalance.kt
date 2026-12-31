package com.dylnezx.matcha.animator.engine.effects.visual.colors

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class ColorBalance : VisualEffect {
    override val name = "Color Balance"
    override val type = "colors"

    private var redShift = 1.0f
    private var greenShift = 1.0f
    private var blueShift = 1.0f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader(AGSL)
        } else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Red" -> redShift = value
            "Green" -> greenShift = value
            "Blue" -> blueShift = value
        }
    }

    override fun getColorMatrix(): ColorMatrix {
        return ColorMatrix().apply {
            setScale(redShift, greenShift, blueShift, 1f)
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("redShift", redShift)
        s.setFloatUniform("greenShift", greenShift)
        s.setFloatUniform("blueShift", blueShift)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            val color = pixels[i]
            val a = (color ushr 24) and 0xFF
            val r = (((color ushr 16) and 0xFF) * redShift).toInt().coerceIn(0, 255)
            val g = (((color ushr 8) and 0xFF) * greenShift).toInt().coerceIn(0, 255)
            val b = ((color and 0xFF) * blueShift).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float redShift;
            uniform float greenShift;
            uniform float blueShift;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                half3 straight = clamp(c.rgb / c.a, 0.0, 1.0);
                half3 balanced = clamp(half3(straight.r * redShift, straight.g * greenShift, straight.b * blueShift), 0.0, 1.0);
                return half4(balanced * c.a, c.a);
            }
        """.trimIndent()
    }
}
