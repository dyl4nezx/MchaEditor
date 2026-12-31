package com.dylnezx.matcha.animator.engine.effects.visual.colors

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class Invert : VisualEffect {
    override val name = "Invert"
    override val type = "colors"

    private var intensity = 1.0f

    private val shader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RuntimeShader(AGSL)
        } else null
    }

    override fun setParameter(name: String, value: Float) {
        if (name == "Intensity") {
            intensity = value
        }
    }

    override fun getColorMatrix(): ColorMatrix {
        val k = intensity.coerceIn(0f, 1f)
        val diag = 1f - 2f * k
        val off = 255f * k
        return ColorMatrix(
            floatArrayOf(
                diag, 0f, 0f, 0f, off,
                0f, diag, 0f, 0f, off,
                0f, 0f, diag, 0f, off,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    override fun getRuntimeShader(): RuntimeShader? {
        val s = shader ?: return null
        s.setFloatUniform("intensity", intensity)
        return s
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val invWeight = intensity
        val origWeight = 1f - intensity
        for (i in pixels.indices) {
            val color = pixels[i]
            val a = (color ushr 24) and 0xFF
            val r = (color ushr 16) and 0xFF
            val g = (color ushr 8) and 0xFF
            val b = color and 0xFF
            val nr = (r * origWeight + (255 - r) * invWeight).toInt().coerceIn(0, 255)
            val ng = (g * origWeight + (255 - g) * invWeight).toInt().coerceIn(0, 255)
            val nb = (b * origWeight + (255 - b) * invWeight).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float intensity;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                if (c.a <= 0.001) return half4(0.0);
                half3 straight = clamp(c.rgb / c.a, 0.0, 1.0);
                half3 inverted = half3(1.0) - straight;
                half3 finalColor = mix(straight, inverted, intensity);
                return half4(finalColor * c.a, c.a);
            }
        """.trimIndent()
    }
}
