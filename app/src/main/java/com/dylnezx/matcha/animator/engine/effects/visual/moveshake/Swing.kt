package com.dylnezx.matcha.animator.engine.effects.visual.moveshake

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import com.dylnezx.matcha.animator.engine.effects.visual.EffectTransform
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/**
 * Rotates the layer back and forth between two angles, producing a swinging/rocking motion.
 * Ported from Alight Motion's Swing effect (angle1/angle2/frequency/wave-type/phase model).
 * Params: "angle1", "angle2" (degrees), "freq" (Hz), "phase" (0..1), "waveType" (0=sine,1=triangle),
 * plus the implicit "time" param (seconds) that RenderThread supplies to every effect each frame.
 */
class Swing : TransformEffect {
    override val type = "Swing"
    override val name = "Swing"

    private var angle1 = -30f
    private var angle2 = 30f
    private var freqHz = 2f
    private var phase = 0f
    private var waveType = 0f // 0 = sine, 1 = triangle
    private var timeSec = 0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "angle1", "Angle1", "a1", "A1" -> angle1 = value
            "angle2", "Angle2", "a2", "A2" -> angle2 = value
            "freq", "Freq", "Frequency" -> freqHz = value
            "phase", "Phase" -> phase = value
            "waveType", "WaveType", "type", "Type" -> waveType = value
            "time", "Time" -> timeSec = value
        }
    }

    private fun triangleWave(t: Float): Float {
        val x = t
        return 4f * abs(x - floor(x + 0.5f)) - 1f
    }

    private fun computeAngle(tSec: Float): Float {
        val p = freqHz * tSec + phase
        val m = if (waveType < 0.5f) sin((p * 2.0 * PI)).toFloat() else triangleWave(p)
        // m is -1..1; map to angle1..angle2
        return angle1 + (angle2 - angle1) * ((m + 1f) / 2f)
    }

    override fun getTransform(timeSec: Float): EffectTransform {
        val angle = computeAngle(timeSec)
        return EffectTransform(rotation = angle)
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun applyCpu(bitmap: Bitmap): Bitmap = bitmap
}
