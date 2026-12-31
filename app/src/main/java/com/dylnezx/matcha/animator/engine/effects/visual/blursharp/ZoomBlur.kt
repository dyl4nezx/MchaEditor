package com.dylnezx.matcha.animator.engine.effects.visual.blursharp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class ZoomBlur : VisualEffect {
    override val name = "Zoom Blur"
    override val type = "ZoomBlur"

    private var strength = 10.0f

    override fun setParameter(name: String, value: Float) {
        if (name == "Strength") {
            strength = value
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
            setFloatUniform("strength", strength)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float strength;

            half4 main(float2 coord) {
                float2 center = float2(540.0, 960.0);
                float2 toCenter = center - coord;
                half4 sum = half4(0.0);
                for (float i = 0.0; i < 8.0; i += 1.0) {
                    float scale = 1.0 - (i / 7.0) * (strength * 0.01);
                    sum += image.eval(center - toCenter * scale);
                }
                return sum / 8.0;
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val cx = width / 2f
        val cy = height / 2f
        val steps = 8
        val paint = Paint().apply {
            alpha = (255 / steps).coerceIn(1, 255)
            isFilterBitmap = true
        }
        for (i in 0 until steps) {
            val scale = 1.0f + (i.toFloat() / steps.toFloat()) * (strength * 0.03f)
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(scale, scale)
            canvas.translate(-cx, -cy)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            canvas.restore()
        }
        return output
    }

    override fun getRequiredPadding(): Float = strength * 1.5f
}
