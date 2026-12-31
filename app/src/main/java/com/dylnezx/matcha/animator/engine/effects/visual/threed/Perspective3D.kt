package com.dylnezx.matcha.animator.engine.effects.visual.threed

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import com.dylnezx.matcha.animator.engine.effects.visual.EffectTransform
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect

class Perspective3D : TransformEffect {
    override val type = "Perspective3D"
    override val name = "Perspective 3D"
    
    private var tiltX = 0f
    private var tiltY = 0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "tiltX", "TiltX" -> tiltX = value
            "tiltY", "TiltY" -> tiltY = value
        }
    }

    override fun getTransform(timeSec: Float): EffectTransform {
        return EffectTransform(skewX = tiltX, skewY = tiltY)
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun applyCpu(bitmap: Bitmap): Bitmap = bitmap
}
