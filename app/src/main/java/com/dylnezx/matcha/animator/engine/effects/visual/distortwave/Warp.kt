package com.dylnezx.matcha.animator.engine.effects.visual.distortwave

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect

class Warp : VisualEffect {
    override val name = "Warp"
    override val type = "Warp"

    private var bend = 0.3f
    private var distortion = 0.5f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Bend" -> bend = value
            "Distortion" -> distortion = value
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
            setFloatUniform("bend", bend)
            setFloatUniform("distortion", distortion)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float bend;
            uniform float distortion;

            half4 main(float2 coord) {
                float2 norm = coord / float2(1080.0, 1920.0) - 0.5;
                float r2 = dot(norm, norm);
                float2 warpedNorm = norm * (1.0 + distortion * r2) + float2(0.0, bend * norm.x * norm.x);
                float2 warpedCoord = (warpedNorm + 0.5) * float2(1080.0, 1920.0);
                return image.eval(warpedCoord);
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

        for (y in 0 until height) {
            val ny = (y - cy) / cy
            for (x in 0 until width) {
                val nx = (x - cx) / cx
                val r2 = nx * nx + ny * ny
                val wnx = nx * (1.0 + distortion * r2)
                val wny = ny * (1.0 + distortion * r2) + bend * nx * nx
                val sx = (wnx * cx + cx).toInt().coerceIn(0, width - 1)
                val sy = (wny * cy + cy).toInt().coerceIn(0, height - 1)
                outPixels[y * width + x] = pixels[sy * width + sx]
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}
