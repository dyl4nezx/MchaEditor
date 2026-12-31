package com.dylnezx.matcha.animator.engine.effects.visual.moveshake

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.sin

class PulseOpacity : VisualEffect {
    override val type = "moveshake.pulse_opacity"
    override val name = "Pulse Opacity"

    private var frequency: Float = 1f
    private var depth: Float = 0.5f
    private var timeSec: Float = 0f

    override fun setParameter(key: String, value: Float) {
        when (key) {
            "frequency" -> frequency = value
            "depth" -> depth = value
            "time" -> timeSec = value
        }
    }

    override fun getRuntimeShader(): RuntimeShader? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val agsl = """
                uniform shader image;
                uniform float frequency;
                uniform float depth;
                uniform float time;
                
                half4 main(float2 fragCoord) {
                    half4 color = image.eval(fragCoord);
                    float pulse = sin(time * frequency * 6.28318);
                    // Map -1..1 to 1-depth..1
                    float alphaMult = 1.0 - (depth * 0.5 * (1.0 - pulse));
                    return half4(color.rgb * alphaMult, color.a * alphaMult);
                }
            """
            return RuntimeShader(agsl).apply {
                setFloatUniform("frequency", frequency)
                setFloatUniform("depth", depth)
                setFloatUniform("time", timeSec)
            }
        }
        return null
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        if (depth <= 0f) return bitmap
        
        val pulse = sin(timeSec * frequency * 2 * Math.PI).toFloat()
        val alphaMult = 1.0f - (depth * 0.5f * (1.0f - pulse))
        val intAlpha = (alphaMult * 255).toInt().coerceIn(0, 255)
        
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint().apply {
            alpha = intAlpha
            isFilterBitmap = true
        }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return output
    }
}