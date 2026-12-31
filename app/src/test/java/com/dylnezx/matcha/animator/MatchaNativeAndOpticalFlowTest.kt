package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.dylnezx.matcha.animator.engine.export.OpticalFlowInterpolator
import com.dylnezx.matcha.animator.engine.native.MatchaNative
import com.dylnezx.matcha.animator.engine.native.NativeDspSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MatchaNativeAndOpticalFlowTest {

    @Test
    fun nativeBridgeAndSessionFailSafeInJvm() {
        // Under Robolectric without bundled host .so, isAvailable is safely false and must not throw.
        assertFalse(MatchaNative.isAvailable)

        NativeDspSession(48000, 2).use { session ->
            assertFalse(session.isReady)
            session.setGain(1.5f)
            session.reset()
            val samples = floatArrayOf(0.25f, -0.25f, 0.5f, -0.5f)
            assertFalse(session.processInPlace(samples, 2))
            assertEquals(0.25f, samples[0], 1e-6f)
        }
    }

    @Test
    fun opticalFlowInterpolatesWithKotlinFallback() {
        val prev = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val next = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { color = Color.WHITE }

        Canvas(prev).apply {
            drawColor(Color.BLACK)
            drawRect(24f, 24f, 36f, 36f, paint)
        }
        Canvas(next).apply {
            drawColor(Color.BLACK)
            drawRect(28f, 26f, 40f, 38f, paint)
        }

        val mid = OpticalFlowInterpolator.interpolate(prev, next, 0.5f)
        assertEquals(64, mid.width)
        assertEquals(64, mid.height)
        assertFalse(mid.isRecycled)

        // Ensure overlapping center region stays bright in the interpolated frame.
        val centerLuma = Color.red(mid.getPixel(32, 32))
        assertTrue("Expected bright interpolated center pixel, got $centerLuma", centerLuma > 180)

        prev.recycle()
        next.recycle()
        mid.recycle()
    }

    @Test
    fun opticalFlowHandlesFramesSmallerThanBlockSize() {
        val prev = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val next = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        prev.eraseColor(Color.RED)
        next.eraseColor(Color.BLUE)

        val mid = OpticalFlowInterpolator.interpolate(prev, next, 0.5f)
        assertEquals(8, mid.width)
        assertEquals(8, mid.height)
        assertFalse(prev.isRecycled)
        assertFalse(next.isRecycled)

        prev.recycle()
        next.recycle()
        mid.recycle()
    }
}
