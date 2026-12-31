package com.dylnezx.matcha.animator.engine.effects.visual.threed

import android.graphics.Bitmap
import android.graphics.RuntimeShader
import com.dylnezx.matcha.animator.engine.effects.visual.EffectTransform
import com.dylnezx.matcha.animator.engine.effects.visual.TransformEffect

class Rotate3D : TransformEffect {
    override val name = "Rotate 3D"
    override val type = "Rotate3D"

    private var angleX = 20.0f
    private var angleY = 20.0f

    override fun setParameter(name: String, value: Float) {
        when (name) {
            "AngleX", "angleX" -> angleX = value
            "AngleY", "angleY" -> angleY = value
        }
    }

    override fun getTransform(timeSec: Float): EffectTransform {
        return EffectTransform(cameraRotateX = angleX, cameraRotateY = angleY)
    }

    override fun getRuntimeShader(): RuntimeShader? = null

    override fun applyCpu(bitmap: Bitmap): Bitmap = bitmap
}
