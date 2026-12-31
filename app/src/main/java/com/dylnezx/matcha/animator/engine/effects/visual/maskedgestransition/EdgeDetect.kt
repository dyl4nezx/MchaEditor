package com.dylnezx.matcha.animator.engine.effects.visual.maskedgestransition

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class EdgeDetect : VisualEffect {
    override val name = "Edge Detect"
    override val type = "EdgeDetect"

    private var sensitivity = 1.5f

    override fun setParameter(name: String, value: Float) {
        if (name == "Sensitivity") {
            sensitivity = value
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
            setFloatUniform("sensitivity", sensitivity)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float sensitivity;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                half4 left = image.eval(coord - float2(2.0, 0.0));
                half4 right = image.eval(coord + float2(2.0, 0.0));
                half4 top = image.eval(coord - float2(0.0, 2.0));
                half4 bottom = image.eval(coord + float2(0.0, 2.0));

                half3 gx = (right.rgb - left.rgb);
                half3 gy = (bottom.rgb - top.rgb);
                half3 edge = sqrt(gx * gx + gy * gy) * sensitivity;
                return half4(clamp(edge, 0.0, c.a), c.a);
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

        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val idx = y * width + x
                val orig = pixels[idx]
                val a = (orig ushr 24) and 0xFF

                val cLeft = pixels[y * width + (x - 1)]
                val cRight = pixels[y * width + (x + 1)]
                val cTop = pixels[(y - 1) * width + x]
                val cBottom = pixels[(y + 1) * width + x]

                val gxR = ((cRight ushr 16) and 0xFF) - ((cLeft ushr 16) and 0xFF)
                val gyR = ((cBottom ushr 16) and 0xFF) - ((cTop ushr 16) and 0xFF)
                val r = (Math.sqrt((gxR * gxR + gyR * gyR).toDouble()) * sensitivity).toInt().coerceIn(0, 255)

                val gxG = ((cRight ushr 8) and 0xFF) - ((cLeft ushr 8) and 0xFF)
                val gyG = ((cBottom ushr 8) and 0xFF) - ((cTop ushr 8) and 0xFF)
                val g = (Math.sqrt((gxG * gxG + gyG * gyG).toDouble()) * sensitivity).toInt().coerceIn(0, 255)

                val gxB = (cRight and 0xFF) - (cLeft and 0xFF)
                val gyB = (cBottom and 0xFF) - (cTop and 0xFF)
                val b = (Math.sqrt((gxB * gxB + gyB * gyB).toDouble()) * sensitivity).toInt().coerceIn(0, 255)

                outPixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}
