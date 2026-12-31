package com.dylnezx.matcha.animator.data.model

data class Transform(
    val positionX: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val positionY: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val pivotX: List<Keyframe<Float>> = listOf(Keyframe(0L, 0.5f)),
    val pivotY: List<Keyframe<Float>> = listOf(Keyframe(0L, 0.5f)),
    val scaleX: List<Keyframe<Float>> = listOf(Keyframe(0L, 1f)),
    val scaleY: List<Keyframe<Float>> = listOf(Keyframe(0L, 1f)),
    val rotation: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val opacity: List<Keyframe<Float>> = listOf(Keyframe(0L, 1f)),
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropLeft: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val cropTop: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val cropRight: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val cropBottom: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val animatedProperties: Set<String> = emptySet()
) {
    fun isPropertyAnimated(propName: String): Boolean {
        if (animatedProperties.contains(propName)) return true
        val kfs = when (propName) {
            "positionX" -> positionX
            "positionY" -> positionY
            "position" -> if (positionX.size > 1 || positionY.size > 1) return true else emptyList()
            "pivotX" -> pivotX
            "pivotY" -> pivotY
            "pivot" -> if (pivotX.size > 1 || pivotY.size > 1) return true else emptyList()
            "scaleX" -> scaleX
            "scaleY" -> scaleY
            "scale" -> if (scaleX.size > 1 || scaleY.size > 1) return true else emptyList()
            "rotation" -> rotation
            "opacity" -> opacity
            "cropLeft" -> cropLeft
            "cropTop" -> cropTop
            "cropRight" -> cropRight
            "cropBottom" -> cropBottom
            "crop" -> if (cropLeft.size > 1 || cropTop.size > 1 || cropRight.size > 1 || cropBottom.size > 1) return true else emptyList()
            else -> emptyList()
        }
        return kfs.size > 1
    }

    fun togglePropertyAnimated(propName: String, val1: Float = 0f, val2: Float? = null): Transform {
        val currentlyAnimated = isPropertyAnimated(propName)
        val newSet = if (currentlyAnimated) animatedProperties - propName else animatedProperties + propName
        return when (propName) {
            "position" -> {
                if (currentlyAnimated) {
                    copy(
                        positionX = listOf(Keyframe(0L, val1)),
                        positionY = listOf(Keyframe(0L, val2 ?: 0f)),
                        animatedProperties = newSet
                    )
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "pivot" -> {
                if (currentlyAnimated) {
                    copy(
                        pivotX = listOf(Keyframe(0L, val1)),
                        pivotY = listOf(Keyframe(0L, val2 ?: 0.5f)),
                        animatedProperties = newSet
                    )
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "scale" -> {
                if (currentlyAnimated) {
                    copy(
                        scaleX = listOf(Keyframe(0L, val1)),
                        scaleY = listOf(Keyframe(0L, val2 ?: 1f)),
                        animatedProperties = newSet
                    )
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "rotation" -> {
                if (currentlyAnimated) {
                    copy(
                        rotation = listOf(Keyframe(0L, val1)),
                        animatedProperties = newSet
                    )
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "opacity" -> {
                if (currentlyAnimated) {
                    copy(
                        opacity = listOf(Keyframe(0L, val1)),
                        animatedProperties = newSet
                    )
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "cropLeft" -> {
                if (currentlyAnimated) {
                    copy(cropLeft = listOf(Keyframe(0L, val1)), animatedProperties = newSet)
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "cropTop" -> {
                if (currentlyAnimated) {
                    copy(cropTop = listOf(Keyframe(0L, val1)), animatedProperties = newSet)
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "cropRight" -> {
                if (currentlyAnimated) {
                    copy(cropRight = listOf(Keyframe(0L, val1)), animatedProperties = newSet)
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "cropBottom" -> {
                if (currentlyAnimated) {
                    copy(cropBottom = listOf(Keyframe(0L, val1)), animatedProperties = newSet)
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            "crop" -> {
                if (currentlyAnimated) {
                    copy(
                        cropLeft = listOf(Keyframe(0L, val1)),
                        cropTop = listOf(Keyframe(0L, val2 ?: 0f)),
                        cropRight = listOf(Keyframe(0L, 0f)),
                        cropBottom = listOf(Keyframe(0L, 0f)),
                        animatedProperties = newSet
                    )
                } else {
                    copy(animatedProperties = newSet)
                }
            }
            else -> copy(animatedProperties = newSet)
        }
    }
}
