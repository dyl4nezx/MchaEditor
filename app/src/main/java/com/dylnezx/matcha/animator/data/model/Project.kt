package com.dylnezx.matcha.animator.data.model

data class TimelineMarker(
    val id: String,
    val timeMs: Long,
    val durationMs: Long = 0L,
    val label: String = ""
)

data class Project(
    val id: String,
    val name: String,
    val lastEdited: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val scenes: List<Scene>,
    val bpm: Float = 120f,
    val beatsAndMeasuresEnabled: Boolean = false,
    val backgroundColor: Int = 0xFF141416.toInt(),
    val markers: List<TimelineMarker> = emptyList()
)
