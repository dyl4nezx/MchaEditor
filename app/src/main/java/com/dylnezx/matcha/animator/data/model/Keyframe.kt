package com.dylnezx.matcha.animator.data.model

data class Keyframe<T>(
    val timeMs: Long,
    val value: T,
    val curve: SpeedCurve = SpeedCurve(SpeedCurve.Type.LINEAR)
)
