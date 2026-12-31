package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodecInfo
import com.dylnezx.matcha.animator.engine.export.Mp4Exporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Mp4ExportResolutionTest {

    @Test
    fun alignDimension_alignsPortraitPresetSizesAndClampsToEncoderRange() {
        // Alignment 2 keeps exact even dimensions
        assertEquals(202, Mp4Exporter.alignDimension(202, alignment = 2))
        assertEquals(270, Mp4Exporter.alignDimension(270, alignment = 2))
        assertEquals(404, Mp4Exporter.alignDimension(404, alignment = 2))
        assertEquals(606, Mp4Exporter.alignDimension(606, alignment = 2))
        assertEquals(810, Mp4Exporter.alignDimension(810, alignment = 2))
        assertEquals(1214, Mp4Exporter.alignDimension(1214, alignment = 2))

        // Alignment 16 rounds portrait widths to nearest multiple of 16
        assertEquals(208, Mp4Exporter.alignDimension(202, alignment = 16))
        assertEquals(272, Mp4Exporter.alignDimension(270, alignment = 16))
        assertEquals(400, Mp4Exporter.alignDimension(404, alignment = 16))
        assertEquals(608, Mp4Exporter.alignDimension(606, alignment = 16))
        assertEquals(816, Mp4Exporter.alignDimension(810, alignment = 16))
        assertEquals(1216, Mp4Exporter.alignDimension(1214, alignment = 16))
        assertEquals(1088, Mp4Exporter.alignDimension(1080, alignment = 16))

        // Alignment 4 and 8
        assertEquals(608, Mp4Exporter.alignDimension(606, alignment = 4))
        assertEquals(408, Mp4Exporter.alignDimension(404, alignment = 8))

        // Range clamping respects step alignment
        assertEquals(320, Mp4Exporter.alignDimension(202, alignment = 16, minVal = 310, maxVal = 1920))
        assertEquals(1200, Mp4Exporter.alignDimension(1214, alignment = 16, minVal = 16, maxVal = 1210))
    }

    @Test
    fun computeMinYuvFrameBytes_accountsForStrideAndSliceHeightPadding() {
        val tight = Mp4Exporter.computeMinYuvFrameBytes(
            width = 606,
            height = 1080,
            inputStride = 606,
            inputSliceHeight = 1080,
            yRowStride = 606,
            uRowStride = 303,
            uPixelStride = 1,
            vRowStride = 303
        )
        assertEquals(606 * 1080 * 3 / 2, tight)

        // Stride-padded NV12 (640 x 1088) must not be truncated to 606 * 1080 * 3 / 2
        val paddedNv12 = Mp4Exporter.computeMinYuvFrameBytes(
            width = 606,
            height = 1080,
            inputStride = 640,
            inputSliceHeight = 1088,
            yRowStride = 640,
            uRowStride = 640,
            uPixelStride = 2,
            vRowStride = 640
        )
        assertEquals(640 * 1088 * 3 / 2, paddedNv12)
        assertTrue(paddedNv12 > 606 * 1080 * 3 / 2)
    }

    @Test
    fun writeBitmapToYuvPlanes_clampsToMaxImageDimensionsWithoutOverrunning() {
        val bmp = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val yBuf = ByteBuffer.allocate(16 * 4)
        val uBuf = ByteBuffer.allocate(16 * 2)
        val vBuf = ByteBuffer.allocate(16 * 2)

        // Image smaller than bitmap (4x4 inside padded stride=16) must not throw IndexOutOfBoundsException
        Mp4Exporter.writeBitmapToYuvPlanes(
            bitmap = bmp,
            yB = yBuf,
            yRowStride = 16,
            yPixelStride = 1,
            uB = uBuf,
            uRowStride = 8,
            uPixelStride = 1,
            vB = vBuf,
            vRowStride = 8,
            vPixelStride = 1,
            maxWidth = 4,
            maxHeight = 4
        )
        // White in BT.709 limited range => Y=235, U=127..128 (fixed-point rounding), V=128
        assertEquals(235, yBuf.get(0).toInt() and 0xFF)
        assertEquals(235, yBuf.get(3 * 16 + 3).toInt() and 0xFF)
        val uWhite = uBuf.get(0).toInt() and 0xFF
        assertTrue("Expected white U in 127..128, got $uWhite", uWhite in 127..128)
        assertEquals(128, vBuf.get(0).toInt() and 0xFF)
        // Column 4 beyond maxWidth remains untouched (0)
        assertEquals(0, yBuf.get(4).toInt() and 0xFF)
        bmp.recycle()
    }

    @Test
    fun writeBitmapToYuvBuffer_supportsPlanarAndSemiPlanarWithStridePadding() {
        val bmp = Bitmap.createBitmap(6, 4, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(255, 0, 0)) // Pure red

        // Semi-planar NV12 with stride=16, sliceHeight=8
        val nv12Buf = ByteBuffer.allocate(16 * 8 * 3 / 2)
        val (nv12Bytes, _) = Mp4Exporter.writeBitmapToYuvBuffer(
            bitmap = bmp,
            buffer = nv12Buf,
            colorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            inputStride = 16,
            inputSliceHeight = 8
        )
        assertEquals(16 * 8 * 3 / 2, nv12Bytes)
        val yNv12 = nv12Buf.get(0).toInt() and 0xFF
        val uNv12 = nv12Buf.get(16 * 8).toInt() and 0xFF
        val vNv12 = nv12Buf.get(16 * 8 + 1).toInt() and 0xFF
        assertTrue("Expected red Y around 63, got $yNv12", yNv12 in 55..70)
        assertTrue("Expected red U around 102, got $uNv12", uNv12 in 95..110)
        assertTrue("Expected red V around 240, got $vNv12", vNv12 in 230..240)

        // Planar I420 with stride=16, sliceHeight=8
        val i420Buf = ByteBuffer.allocate(16 * 8 * 3 / 2)
        val (i420Bytes, _) = Mp4Exporter.writeBitmapToYuvBuffer(
            bitmap = bmp,
            buffer = i420Buf,
            colorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
            inputStride = 16,
            inputSliceHeight = 8
        )
        assertEquals(16 * 8 * 3 / 2, i420Bytes)
        val yI420 = i420Buf.get(0).toInt() and 0xFF
        val uI420 = i420Buf.get(16 * 8).toInt() and 0xFF
        val vI420 = i420Buf.get(16 * 8 + 8 * 4).toInt() and 0xFF
        assertEquals(yNv12, yI420)
        assertEquals(uNv12, uI420)
        assertEquals(vNv12, vI420)
        bmp.recycle()
    }
}
