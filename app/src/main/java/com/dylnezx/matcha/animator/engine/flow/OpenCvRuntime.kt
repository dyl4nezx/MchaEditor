package com.dylnezx.matcha.animator.engine.flow

import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * Thread-safe OpenCV native runtime bootstrap with graceful JVM/Robolectric fallback.
 */
object OpenCvRuntime {

    @Volatile
    private var initialized: Boolean? = null

    val isAvailable: Boolean
        get() = ensureInitialized()

    fun ensureInitialized(): Boolean {
        initialized?.let { return it }
        return synchronized(this) {
            initialized?.let { return@synchronized it }
            val ok = try {
                OpenCVLoader.initLocal()
            } catch (_: Throwable) {
                false
            }
            initialized = ok
            ok
        }
    }

    /** Converts an Android ARGB Bitmap into an OpenCV 3-channel RGB Mat. */
    fun bitmapToRgbMat(bitmap: Bitmap): Mat {
        val rgba = Mat()
        val rgb = Mat()
        try {
            val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) {
                bitmap
            } else {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }
            try {
                Utils.bitmapToMat(argb, rgba)
            } finally {
                if (argb !== bitmap) argb.recycle()
            }
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            return rgb
        } catch (t: Throwable) {
            rgb.release()
            throw t
        } finally {
            rgba.release()
        }
    }

    /** Converts an OpenCV 3-channel RGB Mat into a fresh ARGB_8888 Android Bitmap. */
    fun rgbMatToBitmap(rgb: Mat): Bitmap {
        val rgba = Mat()
        try {
            Imgproc.cvtColor(rgb, rgba, Imgproc.COLOR_RGB2RGBA)
            val bmp = Bitmap.createBitmap(rgb.cols(), rgb.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(rgba, bmp)
            return bmp
        } finally {
            rgba.release()
        }
    }
}
