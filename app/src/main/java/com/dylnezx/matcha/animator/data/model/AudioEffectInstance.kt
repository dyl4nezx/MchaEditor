package com.dylnezx.matcha.animator.data.model

data class AudioEffectInstance(
    val effectId: String,
    val parameters: Map<String, List<Keyframe<Float>>>
)
