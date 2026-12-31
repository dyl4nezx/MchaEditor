package com.dylnezx.matcha.animator.engine.effects.visual

data class EffectTransform(
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val rotation: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val skewX: Float = 0f,
    val skewY: Float = 0f,
    val cameraRotateX: Float = 0f,
    val cameraRotateY: Float = 0f
)

interface TransformEffect : VisualEffect {
    fun getTransform(timeSec: Float): EffectTransform
}
