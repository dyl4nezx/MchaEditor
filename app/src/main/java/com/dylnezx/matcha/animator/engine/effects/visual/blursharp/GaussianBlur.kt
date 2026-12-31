package com.dylnezx.matcha.animator.engine.effects.visual.blursharp

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import kotlin.math.max
import kotlin.math.roundToInt

class GaussianBlur : VisualEffect {
    override val name = "Gaussian Blur"
    override val type = "GaussianBlur"

    private var radius = 10.0f

    override fun setParameter(name: String, value: Float) {
        if (name == "Radius") {
            radius = value.coerceIn(0f, 150f)
        }
    }

    private val horizShader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(HORIZ_AGSL) else null
    }

    private val vertShader: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(VERT_AGSL) else null
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun getRenderEffect(): android.graphics.RenderEffect? {
        if (radius <= 0.1f) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return android.graphics.RenderEffect.createBlurEffect(
                radius,
                radius,
                Shader.TileMode.CLAMP
            )
        }
        return null
    }

    override fun applyCustom(bitmap: Bitmap, useGpu: Boolean): Bitmap? {
        if (radius <= 0.1f) return bitmap
        if (useGpu && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return applyGpuSeparable(bitmap)
        }
        return applyCpu(bitmap)
    }

    private fun applyGpuSeparable(bitmap: Bitmap): Bitmap {
        val hShader = horizShader ?: return applyCpu(bitmap)
        val vShader = vertShader ?: return applyCpu(bitmap)
        val width = bitmap.width.coerceAtLeast(1)
        val height = bitmap.height.coerceAtLeast(1)

        val desiredScale = when {
            radius > 24f -> 4
            radius > 10f -> 2
            else -> 1
        }
        val scale = if (width / desiredScale >= 16 && height / desiredScale >= 16) desiredScale else 1
        val sw = (width / scale).coerceAtLeast(1)
        val sh = (height / scale).coerceAtLeast(1)
        val sr = radius / scale.toFloat()
        val step = max(0.15f, sr / 8.0f)

        val workIn = if (scale > 1) Bitmap.createScaledBitmap(bitmap, sw, sh, true) else bitmap
        val temp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        val blurredSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)

        val inShader = BitmapShader(workIn, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        hShader.setInputShader("image", inShader)
        hShader.setFloatUniform("stepSize", step)
        Canvas(temp).drawRect(0f, 0f, sw.toFloat(), sh.toFloat(), Paint().apply { shader = hShader })

        val midShader = BitmapShader(temp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        vShader.setInputShader("image", midShader)
        vShader.setFloatUniform("stepSize", step)
        Canvas(blurredSmall).drawRect(0f, 0f, sw.toFloat(), sh.toFloat(), Paint().apply { shader = vShader })

        if (workIn !== bitmap) workIn.recycle()
        temp.recycle()

        return if (scale > 1) {
            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val paint = Paint().apply {
                isFilterBitmap = true
                isAntiAlias = true
            }
            Canvas(out).drawBitmap(blurredSmall, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), paint)
            blurredSmall.recycle()
            out
        } else {
            blurredSmall
        }
    }

    override fun applyCpu(bitmap: Bitmap): Bitmap {
        if (radius <= 0.1f) return bitmap
        val width = bitmap.width.coerceAtLeast(1)
        val height = bitmap.height.coerceAtLeast(1)
        val scale = when {
            radius > 24f && width > 96 && height > 96 -> 4
            radius > 16f && width > 64 && height > 64 -> 2
            else -> 1
        }
        val sw = (width / scale).coerceAtLeast(1)
        val sh = (height / scale).coerceAtLeast(1)
        val sr = radius / scale.toFloat()
        val boxR = (sr * 0.55f).roundToInt().coerceIn(1, 32)

        val workBmp = if (scale > 1) Bitmap.createScaledBitmap(bitmap, sw, sh, true) else bitmap
        val pixels = IntArray(sw * sh)
        workBmp.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        if (workBmp !== bitmap) workBmp.recycle()

        // Premultiply RGB before blurring so transparent borders don't bleed dark fringes
        val len = sw * sh
        val aBuf = IntArray(len)
        val rBuf = IntArray(len)
        val gBuf = IntArray(len)
        val bBuf = IntArray(len)
        for (i in 0 until len) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            aBuf[i] = a
            rBuf[i] = (((c ushr 16) and 0xFF) * a + 127) / 255
            gBuf[i] = (((c ushr 8) and 0xFF) * a + 127) / 255
            bBuf[i] = ((c and 0xFF) * a + 127) / 255
        }

        val aTmp = IntArray(len)
        val rTmp = IntArray(len)
        val gTmp = IntArray(len)
        val bTmp = IntArray(len)

        repeat(3) {
            boxBlurHorizontal(aBuf, rBuf, gBuf, bBuf, aTmp, rTmp, gTmp, bTmp, sw, sh, boxR)
            boxBlurVertical(aTmp, rTmp, gTmp, bTmp, aBuf, rBuf, gBuf, bBuf, sw, sh, boxR)
        }

        for (i in 0 until len) {
            val a = aBuf[i].coerceIn(0, 255)
            if (a == 0) {
                pixels[i] = 0
            } else {
                val r = ((rBuf[i] * 255) / a).coerceIn(0, 255)
                val g = ((gBuf[i] * 255) / a).coerceIn(0, 255)
                val b = ((bBuf[i] * 255) / a).coerceIn(0, 255)
                pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val blurredSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        blurredSmall.setPixels(pixels, 0, sw, 0, 0, sw, sh)

        return if (scale > 1) {
            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val paint = Paint().apply {
                isFilterBitmap = true
                isAntiAlias = true
            }
            Canvas(out).drawBitmap(blurredSmall, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), paint)
            blurredSmall.recycle()
            out
        } else {
            blurredSmall
        }
    }

    override fun getRequiredPadding(): Float = radius * 2.5f

    private companion object {
        val HORIZ_AGSL = """
            uniform shader image;
            uniform float stepSize;

            half4 main(float2 coord) {
                half4 sum = half4(0.0);
                float totalWeight = 0.0;
                for (float i = -12.0; i <= 12.0; i += 1.0) {
                    float w = exp(-0.5 * (i * i) / 16.0);
                    sum += image.eval(coord + float2(i * stepSize, 0.0)) * w;
                    totalWeight += w;
                }
                return sum / totalWeight;
            }
        """.trimIndent()

        val VERT_AGSL = """
            uniform shader image;
            uniform float stepSize;

            half4 main(float2 coord) {
                half4 sum = half4(0.0);
                float totalWeight = 0.0;
                for (float i = -12.0; i <= 12.0; i += 1.0) {
                    float w = exp(-0.5 * (i * i) / 16.0);
                    sum += image.eval(coord + float2(0.0, i * stepSize)) * w;
                    totalWeight += w;
                }
                return sum / totalWeight;
            }
        """.trimIndent()

        fun boxBlurHorizontal(
            aIn: IntArray, rIn: IntArray, gIn: IntArray, bIn: IntArray,
            aOut: IntArray, rOut: IntArray, gOut: IntArray, bOut: IntArray,
            w: Int, h: Int, radius: Int
        ) {
            val div = radius * 2 + 1
            val wm1 = w - 1
            for (y in 0 until h) {
                val row = y * w
                var sumA = aIn[row] * (radius + 1)
                var sumR = rIn[row] * (radius + 1)
                var sumG = gIn[row] * (radius + 1)
                var sumB = bIn[row] * (radius + 1)
                for (i in 1..radius) {
                    val idx = row + i.coerceAtMost(wm1)
                    sumA += aIn[idx]
                    sumR += rIn[idx]
                    sumG += gIn[idx]
                    sumB += bIn[idx]
                }
                for (x in 0 until w) {
                    val outIdx = row + x
                    aOut[outIdx] = sumA / div
                    rOut[outIdx] = sumR / div
                    gOut[outIdx] = sumG / div
                    bOut[outIdx] = sumB / div

                    val addIdx = row + (x + radius + 1).coerceAtMost(wm1)
                    val remIdx = row + (x - radius).coerceAtLeast(0)
                    sumA += aIn[addIdx] - aIn[remIdx]
                    sumR += rIn[addIdx] - rIn[remIdx]
                    sumG += gIn[addIdx] - gIn[remIdx]
                    sumB += bIn[addIdx] - bIn[remIdx]
                }
            }
        }

        fun boxBlurVertical(
            aIn: IntArray, rIn: IntArray, gIn: IntArray, bIn: IntArray,
            aOut: IntArray, rOut: IntArray, gOut: IntArray, bOut: IntArray,
            w: Int, h: Int, radius: Int
        ) {
            val div = radius * 2 + 1
            val hm1 = h - 1
            for (x in 0 until w) {
                var sumA = aIn[x] * (radius + 1)
                var sumR = rIn[x] * (radius + 1)
                var sumG = gIn[x] * (radius + 1)
                var sumB = bIn[x] * (radius + 1)
                for (i in 1..radius) {
                    val idx = i.coerceAtMost(hm1) * w + x
                    sumA += aIn[idx]
                    sumR += rIn[idx]
                    sumG += gIn[idx]
                    sumB += bIn[idx]
                }
                for (y in 0 until h) {
                    val outIdx = y * w + x
                    aOut[outIdx] = sumA / div
                    rOut[outIdx] = sumR / div
                    gOut[outIdx] = sumG / div
                    bOut[outIdx] = sumB / div

                    val addIdx = (y + radius + 1).coerceAtMost(hm1) * w + x
                    val remIdx = (y - radius).coerceAtLeast(0) * w + x
                    sumA += aIn[addIdx] - aIn[remIdx]
                    sumR += rIn[addIdx] - rIn[remIdx]
                    sumG += gIn[addIdx] - gIn[remIdx]
                    sumB += bIn[addIdx] - bIn[remIdx]
                }
            }
        }
    }
}
