package com.dylnezx.matcha.animator.data.model

data class EffectInstance(
    val effectId: String,
    val parameters: Map<String, List<Keyframe<Float>>>
)
