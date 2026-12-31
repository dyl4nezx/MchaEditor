package com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class ChromaticAberration : VisualEffect {
    override val name = "Chromatic Aberration"
    override val type = "ChromaticAberration"

    private var offset = 8.0f
    private var angle = 0.0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Offset" -> offset = value
            "Angle" -> angle = value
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
            setFloatUniform("offset", offset)
            setFloatUniform("angle", angle)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float offset;
            uniform float angle;

            half4 main(float2 coord) {
                float rad = angle * 0.0174533;
                float2 dir = float2(cos(rad), sin(rad)) * offset;
                half r = image.eval(coord - dir).r;
                half g = image.eval(coord).g;
                half b = image.eval(coord + dir).b;
                half a = image.eval(coord).a;
                return half4(r, g, b, a);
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
        val rad = angle * (Math.PI / 180.0)
        val dx = (Math.cos(rad) * offset).toInt()
        val dy = (Math.sin(rad) * offset).toInt()

        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
                val orig = pixels[idx]
                val a = (orig ushr 24) and 0xFF
                val g = (orig ushr 8) and 0xFF

                val rx = (x - dx).coerceIn(0, width - 1)
                val ry = (y - dy).coerceIn(0, height - 1)
                val r = (pixels[ry * width + rx] ushr 16) and 0xFF

                val bx = (x + dx).coerceIn(0, width - 1)
                val by = (y + dy).coerceIn(0, height - 1)
                val b = pixels[by * width + bx] and 0xFF

                outPixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}
