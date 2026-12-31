package com.dylnezx.matcha.animator.engine.effects.visual.distort

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class StretchAxis : VisualEffect {
    override val type = "distort.stretch_axis"
    override val name = "Stretch Axis"

    private var amount: Float = 0f // 0 to 1
    private var angle: Float = 0f  // in degrees
    private var timeSec: Float = 0f

    override fun setParameter(key: String, value: Float) {
        when (key) {
            "amount" -> amount = value
            "angle" -> angle = value
            "time" -> timeSec = value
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
            setFloatUniform("amount", amount)
            setFloatUniform("angle", angle)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float amount;
            uniform float angle;

            half4 main(float2 fragCoord) {
                float rad = radians(angle);
                float2 center = float2(150.0, 150.0);
                float2 p = fragCoord - center;

                float cosA = cos(rad);
                float sinA = sin(rad);

                float2 rotated = float2(
                    p.x * cosA - p.y * sinA,
                    p.x * sinA + p.y * cosA
                );

                rotated.x = rotated.x / (1.0 + amount);

                float2 outP = float2(
                    rotated.x * cosA + rotated.y * sinA,
                    -rotated.x * sinA + rotated.y * cosA
                );

                return image.eval(outP + center);
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        // CPU fallback using canvas transforms
        if (amount <= 0f) return bitmap
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val cx = width / 2f
        val cy = height / 2f
        
        canvas.translate(cx, cy)
        canvas.rotate(angle)
        canvas.scale(1f + amount, 1f)
        canvas.rotate(-angle)
        canvas.translate(-cx, -cy)
        
        val paint = Paint().apply { isFilterBitmap = true }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return output
    }
}