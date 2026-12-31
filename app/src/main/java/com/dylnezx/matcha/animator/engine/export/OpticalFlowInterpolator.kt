package com.dylnezx.matcha.animator.engine.export

import android.graphics.Bitmap
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.engine.flow.FrameInterpolator

/**
 * Optical flow frame interpolation entry point backed by FlowKit
 * (OpenCV DIS dense optical flow with bidirectional bilinear warping and
 * occlusion-aware pure-Kotlin multi-scale dense fallback when native OpenCV is unavailable).
 */
object OpticalFlowInterpolator {

    /** Returns true when a MediaLayer video clip is slowed down and opted into optical flow. */
    fun shouldUseOpticalFlowForLayer(layer: Layer): Boolean {
        return layer is MediaLayer &&
            !layer.isStillImage &&
            layer.opticalFlow &&
            layer.speedMultiplier in 0.01f..<0.99f
    }

    /**
     * Computes the fractional interpolation ratio between two bounding source frame timestamps,
     * returning null if targetMs is already essentially aligned with either frame or span is invalid.
     */
    fun computeInterpolationRatio(targetMs: Long, prevPtsMs: Long, nextPtsMs: Long): Float? {
        val span = nextPtsMs - prevPtsMs
        if (span <= 1L) return null
        val raw = (targetMs - prevPtsMs).toFloat() / span.toFloat()
        if (raw <= 0.03f || raw >= 0.97f) return null
        return raw.coerceIn(0f, 1f)
    }

    /**
     * Produces the interpolated frame at fractional position [ratio] (`0..1`) between [prev] and [next]
     * using FlowKit's dense DIS optical flow and smooth bidirectional warping.
     */
    fun interpolate(prev: Bitmap, next: Bitmap, ratio: Float): Bitmap {
        return FrameInterpolator.interpolateBitmaps(prev, next, ratio)
    }
}
