package com.dylnezx.matcha.animator.engine.effects.visual.glitchretrovhs

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class RgbSplit : VisualEffect {
    override val name = "RGB Split"
    override val type = "RgbSplit"

    private var distance = 10.0f

    override fun setParameter(name: String, value: Float) {
        if (name == "Distance") {
            distance = value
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
            setFloatUniform("distance", distance)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float distance;

            half4 main(float2 coord) {
                half r = image.eval(float2(coord.x - distance, coord.y)).r;
                half g = image.eval(coord).g;
                half b = image.eval(float2(coord.x + distance, coord.y)).b;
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
        val d = distance.toInt()

        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
                val orig = pixels[idx]
                val a = (orig ushr 24) and 0xFF
                val g = (orig ushr 8) and 0xFF

                val rx = (x - d).coerceIn(0, width - 1)
                val r = (pixels[y * width + rx] ushr 16) and 0xFF

                val bx = (x + d).coerceIn(0, width - 1)
                val b = pixels[y * width + bx] and 0xFF

                outPixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}
