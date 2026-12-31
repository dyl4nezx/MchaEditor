package com.dylnezx.matcha.animator.data.model

data class ExportSettings(
    val width: Int,
    val height: Int,
    val fps: Int,
    val format: String,
    val bitsPerPixel: Float = 0.10f,
    val codec: String = "avc"
)
