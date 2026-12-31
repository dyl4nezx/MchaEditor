package com.dylnezx.matcha.animator.engine.effects.visual.distortwave

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.sin
import kotlin.math.cos

class TurbulentDisplace : VisualEffect {
    override val type = "distortwave.turbulent_displace"
    override val name = "Turbulent Displace"

    private var amount: Float = 20f
    private var scale: Float = 10f
    private var timeSec: Float = 0f

    override fun setParameter(key: String, value: Float) {
        when (key) {
            "amount" -> amount = value
            "scale" -> scale = value
            "time" -> timeSec = value
        }
    }
    
    override fun getRequiredPadding(): Float {
        return amount * 1.5f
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
            setFloatUniform("scale", scale)
            setFloatUniform("time", timeSec)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float amount;
            uniform float scale;
            uniform float time;

            float hash(float2 p) {
                return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
            }

            float noise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                float2 u = f*f*(3.0-2.0*f);
                return mix(mix(hash(i + float2(0.0,0.0)), hash(i + float2(1.0,0.0)), u.x),
                           mix(hash(i + float2(0.0,1.0)), hash(i + float2(1.0,1.0)), u.x), u.y);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / max(scale, 1.0);
                float nx = noise(uv + time * 0.5) * 2.0 - 1.0;
                float ny = noise(uv + float2(5.2, 1.3) - time * 0.5) * 2.0 - 1.0;

                float2 displace = float2(nx, ny) * amount;
                return image.eval(fragCoord + displace);
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        // Fallback: simplified sine displacement
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        val outPixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        
        val actualScale = scale.coerceAtLeast(1f)
        
        for (y in 0 until height) {
            for (x in 0 until width) {
                // simple cheap sine waves
                val nx = sin(y / actualScale + timeSec * 2f) * amount
                val ny = cos(x / actualScale - timeSec * 2f) * amount
                
                val srcX = (x + nx).toInt().coerceIn(0, width - 1)
                val srcY = (y + ny).toInt().coerceIn(0, height - 1)
                outPixels[y * width + x] = pixels[srcY * width + srcX]
            }
        }
        output.setPixels(outPixels, 0, width, 0, 0, width, height)
        return output
    }
}