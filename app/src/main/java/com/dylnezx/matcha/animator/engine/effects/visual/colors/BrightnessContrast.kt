package com.dylnezx.matcha.animator.engine.effects.visual.colors

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class BrightnessContrast : VisualEffect {
    override val name = "Brightness & Contrast"
    override val type = "BrightnessContrast"

    private var brightness = 0.0f
    private var contrast = 1.0f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader(AGSL)
        } else null
    }

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Brightness" -> brightness = value
            "Contrast" -> contrast = value
        }
    }

    override fun getColorMatrix(): ColorMatrix {
        val c = contrast
        val bOff = brightness * 255f + (1f - c) * 128f
        return ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, bOff,
                0f, c, 0f, 0f, bOff,
                0f, 0f, c, 0f, bOff,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("brightness", brightness)
        s.setFloatUniform("contrast", contrast)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val bShift = brightness * 255f
        for (i in pixels.indices) {
            val color = pixels[i]
            val a = (color ushr 24) and 0xFF
            if (a == 0) {
                pixels[i] = 0
                continue
            }
            val r = (color ushr 16) and 0xFF
            val g = (color ushr 8) and 0xFF
            val b = color and 0xFF
            val nr = (((r - 128f) * contrast + 128f) + bShift).toInt().coerceIn(0, 255)
            val ng = (((g - 128f) * contrast + 128f) + bShift).toInt().coerceIn(0, 255)
            val nb = (((b - 128f) * contrast + 128f) + bShift).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float brightness;
            uniform float contrast;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                half3 straight = clamp(c.rgb / c.a, 0.0, 1.0);
                half3 adjusted = clamp((straight - 0.5) * contrast + 0.5 + brightness, 0.0, 1.0);
                return half4(adjusted * c.a, c.a);
            }
        """.trimIndent()
    }
}
