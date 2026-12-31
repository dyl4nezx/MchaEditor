package com.dylnezx.matcha.animator.engine.effects

data class EffectDescriptor(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val defaultParams: Map<String, Float> = emptyMap(),
    val paramRanges: Map<String, ClosedFloatingPointRange<Float>> = emptyMap(),
    val colorParams: List<String> = emptyList(),
    val toggleParams: List<String> = emptyList()
)
