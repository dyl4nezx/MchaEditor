package com.dylnezx.matcha.animator.engine.effects.visual.glow

import android.graphics.*
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class DropShadow : VisualEffect {
    override val name = "Drop Shadow"
    override val type = "DropShadow"

    private var offsetX = 8f
    private var offsetY = 8f
    private var blur = 12f
    private var opacity = 0.6f
    private var shadowColor = Color.BLACK

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "offsetX" -> offsetX = value.coerceIn(-200f, 200f)
            "offsetY" -> offsetY = value.coerceIn(-200f, 200f)
            "blur" -> blur = value.coerceIn(0f, 100f)
            "opacity" -> opacity = value.coerceIn(0f, 1f)
            "color" -> shadowColor = value.toLong().toInt()
        }
    }

    override fun setColorParameter(name: String, colorInt: Int) {
        if (name == "color") {
            shadowColor = colorInt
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
        val r = Color.red(shadowColor) / 255f
        val g = Color.green(shadowColor) / 255f
        val b = Color.blue(shadowColor) / 255f
        val a = (Color.alpha(shadowColor) / 255f) * opacity.coerceIn(0f, 1f)
        return shader?.apply {
            setFloatUniform("offset", offsetX, offsetY)
            setFloatUniform("blur", blur.coerceAtLeast(0f))
            setFloatUniform("shadowColor", r, g, b, a)
        }
    }

    private companion object {
        val AGSL = """
            uniform shader image;
            uniform float2 offset;
            uniform float blur;
            uniform float4 shadowColor;

            half4 main(float2 coord) {
                half4 center = image.eval(coord);
                float2 baseCoord = coord - offset;
                half shadowAlpha = 0.0;
                if (blur <= 0.5) {
                    shadowAlpha = image.eval(baseCoord).a;
                } else {
                    float totalWeight = 0.0;
                    float accumAlpha = 0.0;
                    // 13-tap 2-ring radial gaussian approximation
                    accumAlpha += image.eval(baseCoord).a * 1.0;
                    totalWeight += 1.0;
                    float r1 = blur * 0.45;
                    float r2 = blur;
                    for (int i = 0; i < 6; i++) {
                        float angle = float(i) * 1.0471975;
                        float2 dir = float2(cos(angle), sin(angle));
                        accumAlpha += image.eval(baseCoord + dir * r1).a * 0.65;
                        totalWeight += 0.65;
                        accumAlpha += image.eval(baseCoord + dir * r2).a * 0.35;
                        totalWeight += 0.35;
                    }
                    shadowAlpha = clamp(accumAlpha / totalWeight, 0.0, 1.0);
                }

                half outShadowA = shadowAlpha * half(shadowColor.a);
                half3 shadowPremul = half3(shadowColor.rgb) * outShadowA;
                // Porter-Duff SRC_OVER: center over shadow
                half3 outRgb = center.rgb + shadowPremul * (1.0 - center.a);
                half outA = center.a + outShadowA * (1.0 - center.a);
                return half4(clamp(outRgb, 0.0, outA), outA);
            }
        """.trimIndent()
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        val width = bitmap.width.coerceAtLeast(1)
        val height = bitmap.height.coerceAtLeast(1)
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        val effectiveAlpha = ((Color.alpha(shadowColor) / 255f) * opacity.coerceIn(0f, 1f) * 255f)
            .roundToInt()
            .coerceIn(0, 255)
        val opaqueRgbColor = Color.rgb(
            Color.red(shadowColor),
            Color.green(shadowColor),
            Color.blue(shadowColor)
        )

        if (effectiveAlpha > 0) {
            val blurRadius = blur.coerceAtLeast(0f)
            val drawnWithExtract = try {
                val extractPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    if (blurRadius >= 0.5f) {
                        maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
                    }
                }
                val offsets = IntArray(2)
                val alphaBmp = bitmap.extractAlpha(extractPaint, offsets)
                try {
                    val drawShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        color = opaqueRgbColor
                        alpha = effectiveAlpha
                    }
                    canvas.drawBitmap(
                        alphaBmp,
                        offsetX + offsets[0].toFloat(),
                        offsetY + offsets[1].toFloat(),
                        drawShadowPaint
                    )
                    true
                } finally {
                    if (!alphaBmp.isRecycled) alphaBmp.recycle()
                }
            } catch (_: Throwable) {
                false
            }

            if (!drawnWithExtract) {
                val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = PorterDuffColorFilter(opaqueRgbColor, PorterDuff.Mode.SRC_IN)
                    alpha = effectiveAlpha
                    if (blurRadius >= 0.5f) {
                        maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
                    }
                }
                canvas.drawBitmap(bitmap, offsetX, offsetY, fallbackPaint)
            }
        }

        canvas.drawBitmap(bitmap, 0f, 0f, null)
        return output
    }

    override fun getRequiredPadding(): Float {
        return blur.coerceAtLeast(0f) * 2f + max(abs(offsetX), abs(offsetY))
    }
}
