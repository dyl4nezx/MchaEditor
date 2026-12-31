package com.dylnezx.matcha.animator.engine.effects.visual.moveshake

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import com.dylnezx.matcha.animator.engine.effects.visual.EffectTransform
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect
import kotlin.math.sin

class CameraShake : TransformEffect {
    override val type = "CameraShake"
    override val name = "Camera Shake"
    
    private var offsetX = 0f
    private var offsetY = 0f
    private var speed = 12f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "offsetX", "OffsetX" -> offsetX = value
            "offsetY", "OffsetY" -> offsetY = value
            "Speed", "speed" -> speed = value
        }
    }

    override fun getTransform(timeSec: Float): EffectTransform {
        // High frequency shake oscillation modulated by offsetX and offsetY
        val shakeX = if (offsetX != 0f) offsetX else sin(timeSec * speed * 1.7f) * 15f
        val shakeY = if (offsetY != 0f) offsetY else sin(timeSec * speed * 2.3f) * 15f
        return EffectTransform(translationX = shakeX, translationY = shakeY)
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun applyCpu(bitmap: Bitmap): Bitmap = bitmap
}
