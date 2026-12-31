package com.dylnezx.matcha.animator.engine.effects.visual.distortwave

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class Wavy : VisualEffect {
    override val name = "Wavy"
    override val type = "distortwave"
    
    private var amplitude = 10.0f
    private var frequency = 0.05f
    private var phase = 0.0f

    override fun setParameter(name: String, value: Float) {
        when(name) {
            "Amplitude" -> amplitude = value
            "Frequency" -> frequency = value
            "Phase" -> phase = value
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
            setFloatUniform("amplitude", amplitude)
            setFloatUniform("frequency", frequency)
            setFloatUniform("phase", phase)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float amplitude;
            uniform float frequency;
            uniform float phase;

            half4 main(float2 coord) {
                float offset = sin(coord.y * frequency + phase) * amplitude;
                float2 newCoord = float2(coord.x + offset, coord.y);
                return image.eval(newCoord);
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

        for (y in 0 until height) {
            val offset = (Math.sin(y * frequency.toDouble() + phase.toDouble()) * amplitude).toInt()
            for (x in 0 until width) {
                val sampleX = (x + offset).coerceIn(0, width - 1)
                outPixels[y * width + x] = pixels[y * width + sampleX]
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }

    override fun getRequiredPadding(): Float = amplitude * 1.5f
}
