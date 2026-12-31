package com.dylnezx.matcha.animator.data.model

data class Scene(
    val id: String,
    val durationMs: Long,
    val layers: List<Layer>
)
