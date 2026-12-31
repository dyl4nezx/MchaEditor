package com.dylnezx.matcha.animator.data.model

data class EffectModel(
    val id: String,
    val type: String, // e.g. "ColorBalance", "Invert", "Wavy"
    val params: Map<String, List<Keyframe<Float>>> = emptyMap(),
    val stringParams: Map<String, String> = emptyMap()
)
