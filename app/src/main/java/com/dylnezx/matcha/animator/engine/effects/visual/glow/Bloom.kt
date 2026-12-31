package com.dylnezx.matcha.animator.engine.effects.visual.glow

import android.graphics.*
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class Bloom : VisualEffect {
    override val name = "Bloom"
    override val type = "Bloom"

    private var threshold = 0.6f
    private var intensity = 1.5f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Threshold" -> threshold = value
            "Intensity" -> intensity = value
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
            setFloatUniform("threshold", threshold)
            setFloatUniform("intensity", intensity)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float threshold;
            uniform float intensity;

            half4 main(float2 coord) {
                half4 c = image.eval(coord);
                half4 blur = half4(0.0);
                for (float x = -2.0; x <= 2.0; x += 1.0) {
                    for (float y = -2.0; y <= 2.0; y += 1.0) {
                        blur += image.eval(coord + float2(x * 6.0, y * 6.0));
                    }
                }
                blur /= 25.0;
                half3 bloomGlow = max(blur.rgb - threshold * blur.a, half3(0.0)) * intensity;
                return half4(clamp(c.rgb + bloomGlow, 0.0, max(c.a, blur.a)), max(c.a, blur.a * min(intensity, 1.0)));
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawBitmap(bitmap, 0f, 0f, null)

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val threshInt = (threshold * 255f).toInt()
        val bloomPixels = IntArray(width * height)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val luma = (0.299f * r + 0.587f * g + 0.114f * b).toInt()
            if (luma > threshInt) {
                val factor = intensity
                val nr = ((r - threshInt) * factor).toInt().coerceIn(0, 255)
                val ng = ((g - threshInt) * factor).toInt().coerceIn(0, 255)
                val nb = ((b - threshInt) * factor).toInt().coerceIn(0, 255)
                bloomPixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            } else {
                bloomPixels[i] = 0
            }
        }
        val bloomBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bloomBmp.setPixels(bloomPixels, 0, width, 0, 0, width, height)
        val bloomScaled = Bitmap.createScaledBitmap(bloomBmp, (width / 4).coerceAtLeast(4), (height / 4).coerceAtLeast(4), true)
        val paint = Paint().apply {
            isFilterBitmap = true
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        canvas.drawBitmap(bloomScaled, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), paint)
        return output
    }
}
