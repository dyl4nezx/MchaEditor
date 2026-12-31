package com.dylnezx.matcha.animator.engine.effects.visual.moveshake

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import com.dylnezx.matcha.animator.engine.effects.visual.EffectTransform
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
import kotlin.math.abs
import kotlin.math.sin

class Bounce : TransformEffect {
    override val name = "Bounce"
    override val type = "Bounce"

    private var height = 20.0f
    private var phase = 0.0f
    private var freq = 2.0f
    private var timeSec = 0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Height", "height" -> height = value
            "Phase", "phase" -> phase = value
            "Frequency", "freq" -> freq = value
            "time", "Time" -> timeSec = value
        }
    }

    override fun getTransform(timeSec: Float): EffectTransform {
        val curPhase = (timeSec * freq * 2.0 * Math.PI + phase).toFloat()
        val yOffset = -abs(sin(curPhase)) * height
        return EffectTransform(translationY = yOffset)
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun applyCpu(bitmap: Bitmap): Bitmap = bitmap
}
