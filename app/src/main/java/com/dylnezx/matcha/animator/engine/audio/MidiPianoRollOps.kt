package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.round

/**
 * Pure operations for MIDI Piano Roll editing:
 * - Legato (connects each note's duration cleanly to the next note onset)
 * - Copy & Paste (with relative rhythmic offsets preserved)
 * - Stretch Note Length (adjusts note durationBeats)
 * - Stretch Note Speed (scales note startBeat & durationBeats around an anchor)
 * - Marquee Rect Selection
 */
object MidiPianoRollOps {

    private val idCounter = AtomicLong(1L)

    private fun nextId(prefix: String): String {
        return "${prefix}_${System.currentTimeMillis()}_${idCounter.getAndIncrement()}"
    }

    fun snapBeat(beat: Float, quantum: Float = 0.25f): Float {
        if (quantum <= 0f) return beat
        return round(beat / quantum) * quantum
    }

    /**
     * Extends or trims each targeted note's duration to meet the startBeat of the
     * following note onset (preserving simultaneous chord notes on the same beat).
     */
    fun applyLegato(
        notes: List<MidiNoteEvent>,
        selectedIds: Set<String> = emptySet()
    ): List<MidiNoteEvent> {
        if (notes.isEmpty()) return notes
        val activeIds = if (selectedIds.isNotEmpty()) selectedIds else notes.map { it.id }.toSet()
        val targetOnsets = notes
            .filter { it.id in activeIds }
            .map { it.startBeat }
            .sorted()
        val allOnsets = notes.map { it.startBeat }.sorted()
        val lookupOnsets = if (activeIds.size <= 1) allOnsets else targetOnsets

        return notes.map { note ->
            if (note.id !in activeIds) {
                note
            } else {
                val nextOnset = lookupOnsets.firstOrNull { it > note.startBeat + 0.005f }
                if (nextOnset != null) {
                    note.copy(durationBeats = (nextOnset - note.startBeat).coerceAtLeast(0.125f))
                } else {
                    note
                }
            }
        }
    }

    /**
     * Copies selected notes (or all notes if none selected), sorted chronologically.
     */
    fun copyNotes(
        notes: List<MidiNoteEvent>,
        selectedIds: Set<String> = emptySet()
    ): List<MidiNoteEvent> {
        if (notes.isEmpty()) return emptyList()
        val source = if (selectedIds.isNotEmpty()) {
            notes.filter { it.id in selectedIds }
        } else {
            notes
        }
        return source.sortedWith(compareBy<MidiNoteEvent> { it.startBeat }.thenBy { it.midiNote })
    }

    /**
     * Pastes [clipboard] immediately after the end of [existingNotes], preserving relative
     * timing and returning (updatedNotes, newlyPastedIds).
     */
    fun pasteNotes(
        existingNotes: List<MidiNoteEvent>,
        clipboard: List<MidiNoteEvent>
    ): Pair<List<MidiNoteEvent>, Set<String>> {
        if (clipboard.isEmpty()) return existingNotes to emptySet()
        val clipStart = clipboard.minOf { it.startBeat }
        val anchorBeat = existingNotes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f
        val pasted = clipboard.map { src ->
            MidiNoteEvent(
                id = nextId("paste"),
                midiNote = src.midiNote,
                startBeat = (anchorBeat + (src.startBeat - clipStart)).coerceAtLeast(0f),
                durationBeats = src.durationBeats.coerceAtLeast(0.125f),
                velocity = src.velocity
            )
        }
        return (existingNotes + pasted) to pasted.map { it.id }.toSet()
    }

    /**
     * Stretches durationBeats of targeted notes by [deltaBeats] from [origDurations].
     */
    fun stretchNoteLength(
        notes: List<MidiNoteEvent>,
        targetIds: Set<String>,
        origDurations: Map<String, Float>,
        deltaBeats: Float,
        quantum: Float = 0.25f
    ): List<MidiNoteEvent> {
        if (targetIds.isEmpty()) return notes
        return notes.map { note ->
            if (note.id !in targetIds) {
                note
            } else {
                val baseDur = origDurations[note.id] ?: note.durationBeats
                val rawNew = (baseDur + deltaBeats).coerceAtLeast(0.25f)
                val snapped = if (quantum > 0f) snapBeat(rawNew, quantum).coerceAtLeast(0.25f) else rawNew
                note.copy(durationBeats = snapped)
            }
        }
    }

    /**
     * Stretches note playback speed around [anchorBeat] by scaling both startBeat offsets
     * and durationBeats relative to [origNotesSnapshot].
     * Returns (updatedNotes, speedMultiplier) where speedMultiplier > 1f is faster.
     */
    fun stretchNoteSpeed(
        origNotesSnapshot: List<MidiNoteEvent>,
        targetIds: Set<String>,
        anchorBeat: Float,
        origSpanBeats: Float,
        deltaBeats: Float,
        quantum: Float = 0.0625f
    ): Pair<List<MidiNoteEvent>, Float> {
        if (targetIds.isEmpty()) return origNotesSnapshot to 1f
        val safeOrigSpan = origSpanBeats.coerceAtLeast(0.25f)
        val targetSpan = (safeOrigSpan + deltaBeats).coerceIn(safeOrigSpan * 0.25f, safeOrigSpan * 4.0f)
            .coerceAtLeast(0.25f)
        val timeScale = (targetSpan / safeOrigSpan).coerceIn(0.25f, 4.0f)

        val updated = origNotesSnapshot.map { orig ->
            if (orig.id !in targetIds) {
                orig
            } else {
                val relStart = (orig.startBeat - anchorBeat) * timeScale
                val rawStart = (anchorBeat + relStart).coerceAtLeast(0f)
                val rawDur = (orig.durationBeats * timeScale).coerceAtLeast(0.125f)
                val finalStart = if (quantum > 0f) snapBeat(rawStart, quantum).coerceAtLeast(0f) else rawStart
                val finalDur = if (quantum > 0f) snapBeat(rawDur, quantum).coerceAtLeast(0.125f) else rawDur
                orig.copy(startBeat = finalStart, durationBeats = finalDur)
            }
        }
        val speedMultiplier = 1f / timeScale
        return updated to speedMultiplier
    }

    /**
     * Returns IDs of all notes intersecting the beat & pitch rectangle.
     */
    fun selectNotesInRect(
        notes: List<MidiNoteEvent>,
        minBeat: Float,
        maxBeat: Float,
        minMidi: Int,
        maxMidi: Int
    ): Set<String> {
        val loBeat = minOf(minBeat, maxBeat)
        val hiBeat = maxOf(minBeat, maxBeat)
        val loMidi = minOf(minMidi, maxMidi)
        val hiMidi = maxOf(minMidi, maxMidi)
        return notes.filter { n ->
            val nEnd = n.startBeat + n.durationBeats
            n.midiNote in loMidi..hiMidi && nEnd >= loBeat && n.startBeat <= hiBeat
        }.map { it.id }.toSet()
    }

    /**
     * Shifts all notes left so the earliest note starts at beat 0f.
     * Returns (trimmedNotes, trimmedSilenceBeats).
     */
    fun trimLeadingSilence(notes: List<MidiNoteEvent>): Pair<List<MidiNoteEvent>, Float> {
        if (notes.isEmpty()) return notes to 0f
        val minStart = notes.minOf { it.startBeat.coerceAtLeast(0f) }
        if (minStart <= 0.001f) return notes to 0f
        return notes.map { it.copy(startBeat = (it.startBeat - minStart).coerceAtLeast(0f)) } to minStart
    }

    /**
     * Computes minimum layer durationMs needed to keep all notes audible at [bpm].
     */
    fun ensureDurationMs(currentDurationMs: Long, notes: List<MidiNoteEvent>, bpm: Float): Long {
        if (notes.isEmpty()) return currentDurationMs
        val safeBpm = bpm.coerceIn(20f, 350f)
        val maxBeat = notes.maxOf { it.startBeat + it.durationBeats }
        val neededMs = ceil((maxBeat * 60000.0) / safeBpm).toLong()
        return max(currentDurationMs, neededMs)
    }
}
