package com.dylnezx.matcha.animator.engine.effects.visual.threed

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import com.dylnezx.matcha.animator.engine.effects.visual.EffectTransform
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
import kotlin.math.sin

class Parallax : TransformEffect {
    override val name = "Parallax"
    override val type = "Parallax"

    private var depth = 10.0f
    private var timeSec = 0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "Depth", "depth" -> depth = value
            "time", "Time" -> timeSec = value
        }
    }

    override fun getTransform(timeSec: Float): EffectTransform {
        // Multi-axis orbital shift simulating camera parallax
        val px = sin(timeSec * 1.5f) * depth * 2.0f
        val py = sin(timeSec * 1.2f + 0.5f) * depth * 1.5f
        return EffectTransform(translationX = px, translationY = py)
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun applyCpu(bitmap: Bitmap): Bitmap = bitmap
}
