package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.PitchCorrectionRegion
import com.dylnezx.matcha.animator.engine.audio.effects.pitch.MusicalScaleHelper
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class PitchSnapMode(val label: String) {
    SCALE("Scale"),
    SEMITONE("Semitone"),
    OFF("Off")
}

/**
 * Pure MIDI-style editing operations for PitchCorrectionRegions:
 * - Pitch Shift Snapping (Scale / Semitone / Off)
 * - Legato (connects each region's endMs cleanly to the next region's startMs)
 * - Copy & Paste (preserving relative timing and pitch/drift parameters)
 * - Stretch Region Length (adjusts endMs duration)
 * - Stretch Region Speed (scales startMs offsets and durations around an anchor)
 * - Marquee Rect Selection
 */
object PitchCorrectionOps {

    private val idCounter = AtomicLong(1L)

    /**
     * Snaps a raw MIDI pitch value according to [snapMode], clamped to valid roll bounds.
     */
    fun snapPitchMidi(
        rawMidi: Float,
        snapMode: PitchSnapMode,
        keyIndex: Int,
        scaleIndex: Int
    ): Float {
        val clamped = rawMidi.coerceIn(24f, 96f)
        return when (snapMode) {
            PitchSnapMode.OFF -> clamped
            PitchSnapMode.SEMITONE -> clamped.roundToInt().toFloat().coerceIn(24f, 96f)
            PitchSnapMode.SCALE -> MusicalScaleHelper.snapMidiToScale(clamped, keyIndex, scaleIndex).coerceIn(24f, 96f)
        }
    }

    /**
     * Steps [currentMidi] up or down by one degree in the selected scale (when [scaleIndex] != 0
     * and [snapMode] == SCALE), or by exactly [direction] semitones otherwise.
     */
    fun stepPitch(
        currentMidi: Float,
        direction: Int,
        snapMode: PitchSnapMode,
        keyIndex: Int,
        scaleIndex: Int
    ): Float {
        val dir = if (direction >= 0) 1 else -1
        if (snapMode == PitchSnapMode.SCALE && scaleIndex != 0) {
            val intervals = MusicalScaleHelper.scaleIntervals(scaleIndex).toSet()
            var candidate = currentMidi.roundToInt() + dir
            while (candidate in 24..96) {
                val rel = (((candidate - keyIndex) % 12) + 12) % 12
                if (rel in intervals) {
                    return candidate.toFloat()
                }
                candidate += dir
            }
        }
        return (currentMidi + dir).coerceIn(24f, 96f)
    }

    /**
     * Magnetically snaps a candidate note [rawEndMs] to neighboring note edges (startMs/endMs)
     * or BPM beat subdivisions (when [beatsEnabled] is true), falling back to [quantumMs].
     * Returns (snappedEndMs, didMagneticSnap).
     */
    fun snapNoteEndMs(
        rawEndMs: Long,
        minEndMs: Long,
        otherRegions: List<PitchCorrectionRegion>,
        bpm: Float = 120f,
        beatsEnabled: Boolean = false,
        snapEnabled: Boolean = true,
        quantumMs: Long = 10L,
        snapToleranceMs: Long = 45L
    ): Pair<Long, Boolean> {
        val clamped = rawEndMs.coerceAtLeast(minEndMs)
        if (!snapEnabled) return clamped to false

        var bestSnapMs: Long? = null
        var bestDist = snapToleranceMs + 1L

        // Neighboring note start/end edges
        for (other in otherRegions) {
            for (edge in longArrayOf(other.startMs, other.endMs)) {
                if (edge < minEndMs) continue
                val d = kotlin.math.abs(edge - clamped)
                if (d <= snapToleranceMs && d < bestDist) {
                    bestDist = d
                    bestSnapMs = edge
                }
            }
        }

        // Optional BPM quarter-beat grid snap
        if (beatsEnabled && bpm > 0f) {
            val subdivisionMs = (60_000.0 / bpm.toDouble()) / 4.0
            if (subdivisionMs >= 10.0) {
                val nearestGrid = (kotlin.math.round(clamped / subdivisionMs) * subdivisionMs).roundToLong()
                if (nearestGrid >= minEndMs) {
                    val d = kotlin.math.abs(nearestGrid - clamped)
                    if (d <= snapToleranceMs && d < bestDist) {
                        bestDist = d
                        bestSnapMs = nearestGrid
                    }
                }
            }
        }

        if (bestSnapMs != null) {
            return bestSnapMs to true
        }
        val quantized = if (quantumMs > 0L) snapMs(clamped, quantumMs).coerceAtLeast(minEndMs) else clamped
        return quantized to false
    }

    private fun nextId(prefix: String): String {
        return "${prefix}_${System.currentTimeMillis()}_${idCounter.getAndIncrement()}"
    }

    private fun snapMs(ms: Long, quantumMs: Long): Long {
        if (quantumMs <= 0L) return ms
        return ((ms.toDouble() / quantumMs).roundToLong()) * quantumMs
    }

    /**
     * Extends or trims each targeted pitch region's endMs to meet the startMs of the
     * following region onset, removing gaps cleanly.
     */
    fun applyLegato(
        regions: List<PitchCorrectionRegion>,
        selectedIds: Set<String> = emptySet(),
        minDurationMs: Long = 40L
    ): List<PitchCorrectionRegion> {
        if (regions.isEmpty()) return regions
        val activeIds = if (selectedIds.isNotEmpty()) selectedIds else regions.map { it.id }.toSet()
        val targetStarts = regions
            .filter { it.id in activeIds }
            .map { it.startMs }
            .sorted()
        val allStarts = regions.map { it.startMs }.sorted()
        val lookupStarts = if (activeIds.size <= 1) allStarts else targetStarts

        return regions.map { reg ->
            if (reg.id !in activeIds) {
                reg
            } else {
                val nextStart = lookupStarts.firstOrNull { it > reg.startMs + 5L }
                if (nextStart != null) {
                    val newEnd = nextStart.coerceAtLeast(reg.startMs + minDurationMs)
                    reg.copy(endMs = newEnd)
                } else {
                    reg
                }
            }
        }
    }

    /**
     * Copies selected pitch regions (or all regions if none selected), sorted chronologically.
     */
    fun copyRegions(
        regions: List<PitchCorrectionRegion>,
        selectedIds: Set<String> = emptySet()
    ): List<PitchCorrectionRegion> {
        if (regions.isEmpty()) return emptyList()
        val source = if (selectedIds.isNotEmpty()) {
            regions.filter { it.id in selectedIds }
        } else {
            regions
        }
        return source.sortedWith(compareBy<PitchCorrectionRegion> { it.startMs }.thenBy { it.targetMidiNote })
    }

    /**
     * Pastes [clipboard] immediately after the end of [existingRegions], preserving relative
     * timing and returning (updatedRegions, newlyPastedIds).
     */
    fun pasteRegions(
        existingRegions: List<PitchCorrectionRegion>,
        clipboard: List<PitchCorrectionRegion>,
        minDurationMs: Long = 40L
    ): Pair<List<PitchCorrectionRegion>, Set<String>> {
        if (clipboard.isEmpty()) return existingRegions to emptySet()
        val clipStart = clipboard.minOf { it.startMs }
        val anchorMs = existingRegions.maxOfOrNull { it.endMs } ?: 0L
        val pasted = clipboard.map { src ->
            val relStart = (src.startMs - clipStart).coerceAtLeast(0L)
            val dur = (src.endMs - src.startMs).coerceAtLeast(minDurationMs)
            val newStart = (anchorMs + relStart).coerceAtLeast(0L)
            src.copy(
                id = nextId("pitch_paste"),
                startMs = newStart,
                endMs = newStart + dur
            )
        }
        return (existingRegions + pasted) to pasted.map { it.id }.toSet()
    }

    /**
     * Stretches duration (endMs - startMs) of targeted pitch regions by [deltaMs] from [origDurationsMs].
     * When [snapEnabled] is true, magnetically snaps the stretched end edge to neighboring note
     * edges or BPM subdivisions (when [beatsEnabled] is true).
     */
    fun stretchRegionLength(
        regions: List<PitchCorrectionRegion>,
        targetIds: Set<String>,
        origDurationsMs: Map<String, Long>,
        deltaMs: Long,
        quantumMs: Long = 10L,
        minDurationMs: Long = 40L,
        snapEnabled: Boolean = true,
        bpm: Float = 120f,
        beatsEnabled: Boolean = false,
        snapToleranceMs: Long = 45L
    ): List<PitchCorrectionRegion> {
        return stretchRegionLengthWithSnap(
            regions = regions,
            targetIds = targetIds,
            origDurationsMs = origDurationsMs,
            deltaMs = deltaMs,
            quantumMs = quantumMs,
            minDurationMs = minDurationMs,
            snapEnabled = snapEnabled,
            bpm = bpm,
            beatsEnabled = beatsEnabled,
            snapToleranceMs = snapToleranceMs
        ).first
    }

    /**
     * Same as [stretchRegionLength], additionally returning the magnetically snapped guide time (ms)
     * if any targeted region snapped to a neighbor edge or BPM grid line.
     */
    fun stretchRegionLengthWithSnap(
        regions: List<PitchCorrectionRegion>,
        targetIds: Set<String>,
        origDurationsMs: Map<String, Long>,
        deltaMs: Long,
        quantumMs: Long = 10L,
        minDurationMs: Long = 40L,
        snapEnabled: Boolean = true,
        bpm: Float = 120f,
        beatsEnabled: Boolean = false,
        snapToleranceMs: Long = 45L
    ): Pair<List<PitchCorrectionRegion>, Long?> {
        if (targetIds.isEmpty()) return regions to null
        val otherRegions = regions.filterNot { it.id in targetIds }
        var snappedGuideMs: Long? = null
        val updated = regions.map { reg ->
            if (reg.id !in targetIds) {
                reg
            } else {
                val baseDur = (origDurationsMs[reg.id] ?: (reg.endMs - reg.startMs)).coerceAtLeast(minDurationMs)
                val rawEnd = reg.startMs + (baseDur + deltaMs).coerceAtLeast(minDurationMs)
                val (finalEnd, magnetic) = snapNoteEndMs(
                    rawEndMs = rawEnd,
                    minEndMs = reg.startMs + minDurationMs,
                    otherRegions = otherRegions,
                    bpm = bpm,
                    beatsEnabled = beatsEnabled,
                    snapEnabled = snapEnabled,
                    quantumMs = if (snapEnabled) quantumMs else 0L,
                    snapToleranceMs = snapToleranceMs
                )
                if (magnetic && snappedGuideMs == null) {
                    snappedGuideMs = finalEnd
                }
                reg.copy(endMs = finalEnd)
            }
        }
        return updated to snappedGuideMs
    }

    /**
     * Stretches pitch region timing speed around [anchorMs] by scaling both startMs offsets
     * and durations relative to [origRegionsSnapshot].
     * Returns (updatedRegions, speedMultiplier) where speedMultiplier > 1f is faster.
     */
    fun stretchRegionSpeed(
        origRegionsSnapshot: List<PitchCorrectionRegion>,
        targetIds: Set<String>,
        anchorMs: Long,
        origSpanMs: Long,
        deltaMs: Long,
        minDurationMs: Long = 40L
    ): Pair<List<PitchCorrectionRegion>, Float> {
        if (targetIds.isEmpty()) return origRegionsSnapshot to 1f
        val safeOrigSpan = origSpanMs.coerceAtLeast(minDurationMs)
        val targetSpan = (safeOrigSpan + deltaMs)
            .coerceIn((safeOrigSpan * 0.25f).toLong().coerceAtLeast(minDurationMs), safeOrigSpan * 4L)
        val timeScale = (targetSpan.toFloat() / safeOrigSpan.toFloat()).coerceIn(0.25f, 4.0f)

        val updated = origRegionsSnapshot.map { orig ->
            if (orig.id !in targetIds) {
                orig
            } else {
                val relStart = ((orig.startMs - anchorMs) * timeScale).roundToLong()
                val newStart = (anchorMs + relStart).coerceAtLeast(0L)
                val origDur = (orig.endMs - orig.startMs).coerceAtLeast(minDurationMs)
                val newDur = (origDur * timeScale).roundToLong().coerceAtLeast(minDurationMs)
                orig.copy(startMs = newStart, endMs = newStart + newDur)
            }
        }
        val speedMultiplier = 1f / timeScale
        return updated to speedMultiplier
    }

    /**
     * Returns IDs of all pitch regions intersecting the time & MIDI pitch rectangle.
     */
    fun selectRegionsInRect(
        regions: List<PitchCorrectionRegion>,
        minMs: Long,
        maxMs: Long,
        minMidi: Float,
        maxMidi: Float
    ): Set<String> {
        val loMs = minOf(minMs, maxMs)
        val hiMs = maxOf(minMs, maxMs)
        val loMidi = minOf(minMidi, maxMidi) - 0.5f
        val hiMidi = maxOf(minMidi, maxMidi) + 0.5f
        return regions.filter { r ->
            r.endMs >= loMs &&
                r.startMs <= hiMs &&
                r.targetMidiNote in loMidi..hiMidi
        }.map { it.id }.toSet()
    }
}
