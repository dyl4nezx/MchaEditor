package com.dylnezx.matcha.animator.data.model

data class SpeedCurve(
    val type: Type,
    val cp1x: Float = 0f,
    val cp1y: Float = 0f,
    val cp2x: Float = 1f,
    val cp2y: Float = 1f,
    val param1: Float = 0f,
    val param2: Float = 0f
) {
    enum class Type {
        LINEAR,
        EASE_IN,
        EASE_OUT,
        EASE_IN_OUT,
        ELASTIC,
        WAVE,
        STEPS,
        CUSTOM
    }

    companion object {
        fun defaultFor(type: Type): SpeedCurve = when (type) {
            Type.LINEAR -> SpeedCurve(Type.LINEAR, 0f, 0f, 1f, 1f)
            Type.EASE_IN -> SpeedCurve(Type.EASE_IN, 0.42f, 0f, 1f, 1f)
            Type.EASE_OUT -> SpeedCurve(Type.EASE_OUT, 0f, 0f, 0.58f, 1f)
            Type.EASE_IN_OUT -> SpeedCurve(Type.EASE_IN_OUT, 0.42f, 0f, 0.58f, 1f)
            Type.ELASTIC -> SpeedCurve(Type.ELASTIC, param1 = 1.0f, param2 = 3.0f)
            Type.WAVE -> SpeedCurve(Type.WAVE, param1 = 0.30f, param2 = 3.0f)
            Type.STEPS -> SpeedCurve(Type.STEPS, param1 = 4f)
            Type.CUSTOM -> SpeedCurve(Type.CUSTOM, 0.25f, 0.1f, 0.25f, 1.0f)
        }
    }
}
