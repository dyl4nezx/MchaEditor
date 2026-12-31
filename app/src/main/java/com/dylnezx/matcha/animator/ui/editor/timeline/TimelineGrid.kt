package com.dylnezx.matcha.animator.ui.editor.timeline

import kotlin.math.round
import kotlin.math.roundToLong

const val BEATS_PER_BAR = 4

fun beatMs(bpm: Float): Double = 60000.0 / bpm.coerceAtLeast(1f).toDouble()

enum class GridLevel(
    val label: String,
    val isMusical: Boolean,
    val subBeats: Double?,
    val fixedStepMs: Double?
) {
    BAR("1 bar", true, 4.0, null),
    BEAT("beat", true, 1.0, null),
    EIGHTH("1/8", true, 0.5, null),
    SIXTEENTH("1/16", true, 0.25, null),
    THIRTY_SECOND("1/32", true, 0.125, null),
    MS_100("100ms", false, null, 100.0),
    MS_10("10ms", false, null, 10.0),
    MS_1("1ms", false, null, 1.0)
}

data class ActiveGridLevel(
    val level: GridLevel,
    val stepMs: Double
)

fun activeLevels(
    bpm: Float,
    pxPerMs: Float,
    minLinePx: Float = 14f
): List<ActiveGridLevel> {
    val safeBpm = bpm.coerceAtLeast(1f)
    val safePxPerMs = pxPerMs.coerceAtLeast(MIN_PX_PER_MS)
    val beat = beatMs(safeBpm)
    val thirtySecondStep = beat * (GridLevel.THIRTY_SECOND.subBeats ?: 0.125)
    val levels = mutableListOf<ActiveGridLevel>()

    for (level in GridLevel.entries) {
        if (!level.isMusical) continue
        val step = beat * (level.subBeats ?: 1.0)
        if (step * safePxPerMs >= minLinePx) {
            levels.add(ActiveGridLevel(level, step))
        }
    }

    val thirtySecondActive = levels.any { it.level == GridLevel.THIRTY_SECOND }
    if (thirtySecondActive) {
        for (level in GridLevel.entries) {
            if (level.isMusical) continue
            val step = level.fixedStepMs ?: continue
            if (step < thirtySecondStep && step * safePxPerMs >= minLinePx) {
                levels.add(ActiveGridLevel(level, step))
            }
        }
    }

    if (levels.isEmpty()) {
        levels.add(ActiveGridLevel(GridLevel.BAR, beat * BEATS_PER_BAR))
    }
    return levels
}

fun finestGridLevel(
    bpm: Float,
    pxPerMs: Float,
    minLinePx: Float = 14f
): ActiveGridLevel = activeLevels(bpm, pxPerMs, minLinePx).last()

fun finestGridStepMs(
    bpm: Float,
    pxPerMs: Float,
    minLinePx: Float = 14f
): Double = finestGridLevel(bpm, pxPerMs, minLinePx).stepMs

fun snapToGrid(
    timeMs: Long,
    bpm: Float,
    pxPerMs: Float,
    minLinePx: Float = 14f
): Long {
    val step = finestGridStepMs(bpm, pxPerMs, minLinePx)
    return (round(timeMs.toDouble() / step) * step).roundToLong().coerceAtLeast(0L)
}

fun formatGridTimeLabel(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val minutes = clamped / 60000L
    val seconds = (clamped % 60000L) / 1000L
    val millis = clamped % 1000L
    return String.format("%02d:%02d.%03d", minutes, seconds, millis)
}
