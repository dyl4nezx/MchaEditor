package com.dylnezx.matcha.animator.engine.effects.visual.moveshake

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RuntimeShader
import com.dylnezx.matcha.animator.engine.effects.visual.EffectTransform
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Moves the layer back and forth repeatedly along a direction defined by [angleDeg].
 * Ported from Alight Motion's Oscillate effect (angle/frequency/magnitude/wave-type model).
 * Params: "angle" (degrees, direction of travel), "freq" (Hz), "mag" (px), "waveType" (0=sine,1=triangle),
 * plus the implicit "time" param (seconds) that RenderThread supplies to every effect each frame.
 */
class Oscillate : TransformEffect {
    override val type = "Oscillate"
    override val name = "Oscillate"

    private var angleDeg = 45f
    private var freqHz = 2f
    private var magPx = 25f
    private var waveType = 0f // 0 = sine, 1 = triangle
    private var timeSec = 0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "angle", "Angle" -> angleDeg = value
            "freq", "Freq", "Frequency" -> freqHz = value
            "mag", "Mag", "Magnitude" -> magPx = value
            "waveType", "WaveType", "type", "Type" -> waveType = value
            "time", "Time" -> timeSec = value
        }
    }

    private fun triangleWave(t: Float): Float {
        val x = t
        return 4f * abs(x - floor(x + 0.5f)) - 1f
    }

    private fun computeOffset(tSec: Float): Pair<Float, Float> {
        val angleRad = Math.toRadians(angleDeg.toDouble())
        val dirX = sin(angleRad).toFloat()
        val dirY = -cos(angleRad).toFloat()

        val phase = freqHz * tSec
        val m = if (waveType < 0.5f) sin((phase * 2.0 * PI)).toFloat() else triangleWave(phase)

        return (dirX * magPx * m) to (dirY * magPx * m)
    }

    override fun getTransform(timeSec: Float): EffectTransform {
        val (dx, dy) = computeOffset(timeSec)
        return EffectTransform(translationX = dx, translationY = dy)
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun applyCpu(bitmap: Bitmap): Bitmap = bitmap
}
