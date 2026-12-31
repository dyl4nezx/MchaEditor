package com.dylnezx.matcha.animator.engine.effects.visual.distortwave

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class Ripple : VisualEffect {
    override val name = "Ripple"
    override val type = "Ripple"

    private var amplitude = 20.0f
    private var wavelength = 30.0f
    private var phase = 0.0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Amplitude" -> amplitude = value
            "Wavelength" -> wavelength = value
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
            setFloatUniform("wavelength", wavelength)
            setFloatUniform("phase", phase)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float amplitude;
            uniform float wavelength;
            uniform float phase;

            half4 main(float2 coord) {
                float2 center = float2(540.0, 960.0);
                float dist = length(coord - center);
                float wave = sin((dist / max(wavelength, 1.0)) * 6.28 + phase);
                float2 offset = normalize(coord - center + float2(0.001, 0.001)) * (wave * amplitude);
                return image.eval(coord + offset);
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
        val cx = width / 2.0
        val cy = height / 2.0
        val wl = wavelength.toDouble().coerceAtLeast(1.0)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val dx = x - cx
                val dy = y - cy
                val dist = Math.sqrt(dx * dx + dy * dy)
                val wave = Math.sin((dist / wl) * 6.28 + phase.toDouble())
                val factor = (wave * amplitude) / (dist + 0.001)
                val sx = (x + dx * factor).toInt().coerceIn(0, width - 1)
                val sy = (y + dy * factor).toInt().coerceIn(0, height - 1)
                outPixels[y * width + x] = pixels[sy * width + sx]
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }

    override fun getRequiredPadding(): Float = amplitude * 1.5f
}
