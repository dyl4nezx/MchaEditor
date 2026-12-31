package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.dylnezx.matcha.animator.engine.export.OpticalFlowInterpolator
import com.dylnezx.matcha.animator.engine.flow.FlowEngine
import com.dylnezx.matcha.animator.engine.flow.FrameInterpolator
import com.dylnezx.matcha.animator.engine.flow.MotionTracker
import com.dylnezx.matcha.animator.engine.flow.OpenCvRuntime
import com.dylnezx.matcha.animator.engine.flow.Stabilizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowKitOpticalFlowTest {

    private fun whiteCentroidX(bitmap: Bitmap): Float {
        var sumX = 0.0
        var sumW = 0.0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val luma = Color.red(bitmap.getPixel(x, y))
                if (luma > 30) {
                    sumX += x * luma
                    sumW += luma
                }
            }
        }
        return if (sumW > 0.0) (sumX / sumW).toFloat() else 0f
    }

    @Test
    fun openCvRuntime_failsSafeInJvmWithoutCrash() {
        // Under Robolectric without Android native OpenCV .so, returns false cleanly.
        val available = OpenCvRuntime.isAvailable
        assertFalse(available)
    }

    @Test
    fun frameInterpolator_producesSmoothSubPixelProgression() {
        val prev = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val next = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { color = Color.WHITE; isAntiAlias = true }

        // Circle moving smoothly right by +4px
        Canvas(prev).apply {
            drawColor(Color.BLACK)
            drawCircle(24f, 32f, 10f, paint)
        }
        Canvas(next).apply {
            drawColor(Color.BLACK)
            drawCircle(28f, 32f, 10f, paint)
        }

        val cxPrev = whiteCentroidX(prev)
        val f25 = FrameInterpolator.interpolateBitmaps(prev, next, 0.25f)
        val f50 = OpticalFlowInterpolator.interpolate(prev, next, 0.50f)
        val f75 = FrameInterpolator.interpolateBitmaps(prev, next, 0.75f)
        val cxNext = whiteCentroidX(next)

        val cx25 = whiteCentroidX(f25)
        val cx50 = whiteCentroidX(f50)
        val cx75 = whiteCentroidX(f75)

        assertTrue("Expected monotonic centroid progression: $cxPrev < $cx25 < $cx50 < $cx75 < $cxNext",
            cxPrev < cx25 && cx25 < cx50 && cx50 < cx75 && cx75 < cxNext)
        // Midpoint centroid should sit close to halfway (26.0px)
        assertEquals(26.0f, cx50, 0.8f)

        prev.recycle(); next.recycle(); f25.recycle(); f50.recycle(); f75.recycle()
    }

    @Test
    fun denseFallbackFlow_isSmoothWithout16pxBlockSteps() {
        val w = 64
        val h = 64
        val prev = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val next = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { color = Color.WHITE; isAntiAlias = true }

        Canvas(prev).apply {
            drawColor(Color.BLACK)
            drawCircle(30f, 32f, 14f, paint)
        }
        Canvas(next).apply {
            drawColor(Color.BLACK)
            drawCircle(33f, 32f, 14f, paint)
        }

        val prevPx = IntArray(w * h)
        val nextPx = IntArray(w * h)
        prev.getPixels(prevPx, 0, w, 0, 0, w, h)
        next.getPixels(nextPx, 0, w, 0, 0, w, h)

        val biFlow = FlowEngine.computeBidirectionalDenseFallback(prevPx, nextPx, w, h, FlowEngine.Preset.MEDIUM)
        val fwd = biFlow.forward

        // Verify adjacent pixels across old 16px block boundary (x=15->16, x=31->32) vary smoothly
        var maxJump = 0f
        for (y in 22 until 42) {
            val d1 = abs(fwd.dx[y * w + 32] - fwd.dx[y * w + 31])
            if (d1 > maxJump) maxJump = d1
        }
        assertTrue("Expected smooth dense flow across x=31/32, got max jump $maxJump", maxJump < 1.5f)

        // Motion tracker follows shifted box cleanly inside frame bounds
        val tracker = MotionTracker()
        val startBox = MotionTracker.RectBox(16f, 18f, 28f, 28f)
        val tracked = tracker.trackBoxFallback(fwd, startBox)
        assertTrue("Expected box to track right, start=${startBox.x}, tracked=${tracked.x}", tracked.x > startBox.x)
        assertTrue(tracked.x + tracked.width <= w)

        prev.recycle(); next.recycle()
    }

    @Test
    fun stabilizer_smoothsHighFrequencyJitter() {
        val stabilizer = Stabilizer(smoothingRadius = 3)
        // Alternating +/- 6px jitter camera deltas
        val deltas = List(20) { i ->
            Stabilizer.FrameTransform(dx = if (i % 2 == 0) 6.0 else -6.0, dy = 0.0)
        }
        val corrections = stabilizer.computeSmoothCorrections(deltas)
        assertEquals(deltas.size + 1, corrections.size)

        // Compute raw vs stabilized cumulative X variance
        val cumX = DoubleArray(corrections.size)
        for (i in deltas.indices) cumX[i + 1] = cumX[i] + deltas[i].dx
        val rawMean = cumX.average()
        val rawRange = cumX.maxOrNull()!! - cumX.minOrNull()!!

        val stabX = DoubleArray(corrections.size) { i -> cumX[i] + corrections[i].dx }
        val stabRange = stabX.maxOrNull()!! - stabX.minOrNull()!!
        assertTrue("Expected jitter reduction: rawRange=$rawRange, stabRange=$stabRange (mean=$rawMean)", stabRange < rawRange * 0.5)
    }
}
