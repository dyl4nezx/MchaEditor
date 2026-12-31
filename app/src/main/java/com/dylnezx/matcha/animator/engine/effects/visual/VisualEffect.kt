package com.dylnezx.matcha.animator.engine.effects.visual

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.RuntimeShader

interface VisualEffect {
    val name: String
    val type: String

    // Returns a RuntimeShader if supported (Android 13+).
    // The shader expects a uniform shader called "image" which is the layer content.
    fun getRuntimeShader(): RuntimeShader?

    // Returns a 4x5 ColorMatrix if this effect is a purely linear color transform, enabling pass fusion.
    fun getColorMatrix(): ColorMatrix? = null

    // Returns a native android.graphics.RenderEffect on Android 12+ (API 31+) if supported
    fun getRenderEffect(): android.graphics.RenderEffect? = null

    // Set parameter values based on a 0..1 scale or specific named params
    fun setParameter(name: String, value: Float)

    // Set parameter values that are colors (packed ARGB int)
    fun setColorParameter(name: String, colorInt: Int) {}

    // Set string parameters (e.g., MapLayerId, LutUri)
    fun setStringParameter(name: String, value: String) {}

    // Auxiliary bitmap input support (e.g., "map" for DisplacementMap)
    fun needsMapLayer(): Boolean = false
    fun setInputBitmap(name: String, bitmap: Bitmap?) {}

    // Optional multi-pass / custom raster execution (e.g., separable 2-pass blur)
    fun applyCustom(bitmap: Bitmap, useGpu: Boolean): Bitmap? = null

    // CPU fallback for rendering when RuntimeShader is not available (< API 33) or on software pipelines
    fun applyCpu(bitmap: Bitmap): Bitmap {
        return bitmap
    }

    // Required pixel padding around content for raster effects that bleed outward (blur, glow, ripple, etc.)
    fun getRequiredPadding(): Float {
        return 0f
    }
}
