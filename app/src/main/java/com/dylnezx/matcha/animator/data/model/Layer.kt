package com.dylnezx.matcha.animator.data.model

sealed class Layer {
    abstract val id: String
    abstract val name: String
    abstract val transform: Transform
    abstract val effects: List<EffectModel>
    abstract val startTimeMs: Long
    abstract val durationMs: Long
    abstract val blendMode: String
    abstract val isMask: Boolean
    abstract val speedMultiplier: Float
    abstract val sourceOffsetMs: Long
    abstract val volume: Float
    abstract val isMuted: Boolean
    abstract val isVisible: Boolean
}

data class MediaLayer(
    override val id: String,
    override val name: String,
    override val transform: Transform,
    override val effects: List<EffectModel> = emptyList(),
    override val startTimeMs: Long = 0L,
    override val durationMs: Long = 5000L,
    override val blendMode: String = "NORMAL",
    override val isMask: Boolean = false,
    override val speedMultiplier: Float = 1f,
    override val sourceOffsetMs: Long = 0L,
    override val volume: Float = 1f,
    override val isMuted: Boolean = false,
    override val isVisible: Boolean = true,
    val uri: String,
    val originalPath: String? = null,
    val pitchSemitones: Float = 0f,
    val pan: Float = 0f,
    val sourceDurationMs: Long = 0L,
    val isStillImage: Boolean = false,
    val opticalFlow: Boolean = false,
    val timeRemapMs: List<Long> = emptyList(),
    val timeRemapFrameMs: Long = 0L
) : Layer()

/**
 * Resolves the source media timestamp (ms) at timeline time [curTimeMs].
 * When [timeRemapMs] and [timeRemapFrameMs] are set (e.g. from the Stammer template),
 * maps each frame slice directly to its matched carrier timestamp.
 */
fun MediaLayer.effectiveSourceTimeMs(curTimeMs: Long): Long {
    val localMs = (curTimeMs - startTimeMs).coerceAtLeast(0L)
    if (timeRemapMs.isNotEmpty() && timeRemapFrameMs > 0L) {
        val scaledLocalMs = (localMs * speedMultiplier.coerceAtLeast(0.01f)).toLong()
        val idx = (scaledLocalMs / timeRemapFrameMs).toInt().coerceIn(0, timeRemapMs.lastIndex)
        val withinFrame = scaledLocalMs % timeRemapFrameMs
        val remapped = (timeRemapMs[idx] + withinFrame).coerceAtLeast(0L)
        return if (sourceDurationMs > 0L) remapped.coerceAtMost(sourceDurationMs) else remapped
    }
    return sourceOffsetMs + (localMs * speedMultiplier).toLong()
}

const val WAVEFORM_ALL_AUDIO_ID = "__ALL_EXISTING_AUDIO__"

fun Layer.isWaveformAudioSource(): Boolean = when (this) {
    is AudioLayer, is MidiNoteLayer -> true
    is MediaLayer -> uri.isNotBlank() && !uri.startsWith("missing_")
    else -> false
}

data class ShapeLayer(
    override val id: String,
    override val name: String,
    override val transform: Transform,
    override val effects: List<EffectModel> = emptyList(),
    override val startTimeMs: Long = 0L,
    override val durationMs: Long = 5000L,
    override val blendMode: String = "NORMAL",
    override val isMask: Boolean = false,
    override val speedMultiplier: Float = 1f,
    override val sourceOffsetMs: Long = 0L,
    override val volume: Float = 1f,
    override val isMuted: Boolean = false,
    override val isVisible: Boolean = true,
    val shapeType: String,
    val fillColor: Int = 0xFF88A96E.toInt(), // Matcha Green
    val strokeColor: Int = 0xFFFFFFFF.toInt(),
    val strokeWidth: Float = 4f,
    val shapeParams: Map<String, List<Keyframe<Float>>> = emptyMap(),
    val bezierPathData: String = "",
    val bezierPathKeyframes: List<Keyframe<String>> = emptyList(),
    val waveformAudioLayerId: String? = null,
    val waveformStyle: String = "bars",
    val waveformMode: String = "spectrum",
    val waveformSignal: String = "spectrum"
) : Layer()

data class TextLayer(
    override val id: String,
    override val name: String,
    override val transform: Transform,
    override val effects: List<EffectModel> = emptyList(),
    override val startTimeMs: Long = 0L,
    override val durationMs: Long = 5000L,
    override val blendMode: String = "NORMAL",
    override val isMask: Boolean = false,
    override val speedMultiplier: Float = 1f,
    override val sourceOffsetMs: Long = 0L,
    override val volume: Float = 1f,
    override val isMuted: Boolean = false,
    override val isVisible: Boolean = true,
    val text: String = "Text",
    val fontSize: Float = 48f,
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val fontFamily: String = "Default",
    val isBold: Boolean = false,
    val isItalic: Boolean = false
) : Layer()

data class PitchCorrectionRegion(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val detectedMidiNote: Float,
    val targetMidiNote: Float,
    val correctionAmount: Float = 1.0f,
    val pitchDriftScale: Float = 1.0f
)

data class AudioLayer(
    override val id: String,
    override val name: String,
    override val transform: Transform,
    override val effects: List<EffectModel> = emptyList(),
    override val startTimeMs: Long = 0L,
    override val durationMs: Long = 5000L,
    override val blendMode: String = "NORMAL",
    override val isMask: Boolean = false,
    override val speedMultiplier: Float = 1f,
    override val sourceOffsetMs: Long = 0L,
    override val volume: Float = 1f,
    override val isMuted: Boolean = false,
    override val isVisible: Boolean = true,
    val uri: String,
    val originalPath: String? = null,
    val isAcidized: Boolean = false,
    val acidBpm: Float = 0f,
    val acidBeats: Int = 0,
    val syncToProjectBpm: Boolean = true,
    val pitchSemitones: Float = 0f,
    val pan: Float = 0f,
    val detectedBpm: Float = 0f,
    val sourceDurationMs: Long = 0L,
    val pitchRegions: List<PitchCorrectionRegion> = emptyList(),
    val pitchCorrectionMethod: String = "PSOLA",
    val loopEnabled: Boolean = isAcidized
) : Layer()

/** Returns true when this audio layer should loop seamlessly when extended past one cycle. */
fun AudioLayer.isLoopingAudio(): Boolean {
    return loopEnabled && (sourceDurationMs > 0L || (isAcidized && acidBeats > 0))
}

/**
 * Active sounding duration in milliseconds of one loop pass on the timeline
 * (accounting for tempo sync and manual speedMultiplier), before any bar-alignment gap.
 */
fun AudioLayer.activeCycleDurationMs(beatsEnabled: Boolean, projectBpm: Float): Long {
    val ratio = effectiveAudioStretchRatio(beatsEnabled, projectBpm).toDouble().coerceAtLeast(0.01)
    val srcMs = if (sourceDurationMs > 0L) sourceDurationMs else durationMs
    return kotlin.math.round(srcMs.toDouble() / ratio).toLong().coerceAtLeast(100L)
}

/**
 * Exact duration in milliseconds of one complete loop cycle on the timeline.
 * When beats are enabled and the clip is an ACID WAV or tempo-synced audio loop, rounds up
 * to the nearest full bar (default 4 beats, with a tiny 0.05-beat tolerance so already-aligned
 * loops stay exact) leaving a trailing empty gap so every repeat lands squarely on the bar grid.
 */
fun AudioLayer.loopCycleDurationMs(
    beatsEnabled: Boolean,
    projectBpm: Float,
    beatsPerBar: Int = 4
): Long {
    val activeMs = activeCycleDurationMs(beatsEnabled, projectBpm)
    val bar = beatsPerBar.coerceIn(1, 16).toDouble()
    if (beatsEnabled && projectBpm in 20f..350f && (isAcidized || isTempoSynced(beatsEnabled, projectBpm))) {
        val safeSpeed = speedMultiplier.coerceIn(0.1f, 8.0f).toDouble()
        val rawBeats = if (syncToProjectBpm && isAcidized && acidBeats > 0) {
            acidBeats.toDouble() / safeSpeed
        } else {
            (activeMs.toDouble() * projectBpm.toDouble()) / 60000.0
        }
        if (rawBeats > 0.01) {
            // Allow 0.05 beat tolerance (~25ms @ 120 BPM) so minor encoding/stretch jitter doesn't add an extra empty bar
            val bars = kotlin.math.ceil((rawBeats - 0.05) / bar).coerceAtLeast(1.0)
            val cycleBeats = bars * bar
            return kotlin.math.round((cycleBeats * 60000.0) / projectBpm.toDouble())
                .toLong()
                .coerceAtLeast(100L)
        }
    }
    return activeMs
}

/**
 * Duration in milliseconds of the trailing empty gap appended after the audio inside each bar-aligned loop cycle.
 */
fun AudioLayer.loopGapDurationMs(
    beatsEnabled: Boolean,
    projectBpm: Float,
    beatsPerBar: Int = 4
): Long {
    val activeMs = activeCycleDurationMs(beatsEnabled, projectBpm)
    val cycleMs = loopCycleDurationMs(beatsEnabled, projectBpm, beatsPerBar)
    return (cycleMs - activeMs).coerceAtLeast(0L)
}

fun AudioLayer.effectiveSourceBpm(): Float = when {
    detectedBpm in 20f..350f -> detectedBpm
    acidBpm in 20f..350f -> acidBpm
    else -> 0f
}

fun AudioLayer.isTempoSynced(beatsEnabled: Boolean, projectBpm: Float): Boolean {
    return beatsEnabled && syncToProjectBpm && effectiveSourceBpm() in 20f..350f && projectBpm in 20f..350f
}

fun AudioLayer.tempoStretchRatio(beatsEnabled: Boolean, projectBpm: Float): Float {
    val srcBpm = effectiveSourceBpm()
    return if (beatsEnabled && syncToProjectBpm && srcBpm in 20f..350f && projectBpm in 20f..350f) {
        (projectBpm / srcBpm).coerceIn(0.25f, 4.0f)
    } else {
        1f
    }
}

/**
 * Total playback speed/tempo ratio applied to the source file for this layer.
 */
fun Layer.effectiveAudioStretchRatio(beatsEnabled: Boolean = false, projectBpm: Float = 120f): Float {
    val safeSpeed = speedMultiplier.coerceIn(0.1f, 8.0f)
    return when (this) {
        is AudioLayer -> (tempoStretchRatio(beatsEnabled, projectBpm) * safeSpeed).coerceIn(0.25f, 8.0f)
        is MediaLayer -> safeSpeed
        else -> safeSpeed
    }
}

/**
 * Maps timeline time [curTimeMs] into the source audio file position in milliseconds,
 * accounting for start offset, trim/split [sourceOffsetMs], [speedMultiplier], and [tempoStretchRatio].
 */
fun AudioLayer.sourceTimeMs(curTimeMs: Long, tempoStretchRatio: Float): Long {
    val local = (curTimeMs - startTimeMs).coerceAtLeast(0L)
    val raw = sourceOffsetMs + (local * speedMultiplier * tempoStretchRatio).toLong()
    return if (sourceDurationMs > 0L) {
        if (isLoopingAudio()) {
            val wrapped = raw % sourceDurationMs
            if (wrapped < 0L) wrapped + sourceDurationMs else wrapped
        } else {
            raw.coerceIn(0L, sourceDurationMs)
        }
    } else {
        raw
    }
}

fun AudioLayer.sourceTimeMs(
    curTimeMs: Long,
    beatsEnabled: Boolean,
    projectBpm: Float
): Long {
    val ratio = tempoStretchRatio(beatsEnabled, projectBpm)
    if (isLoopingAudio() && sourceDurationMs > 0L) {
        val effRate = effectiveAudioStretchRatio(beatsEnabled, projectBpm).toDouble().coerceAtLeast(0.01)
        val local = (curTimeMs - startTimeMs).coerceAtLeast(0L)
        val cycleMs = loopCycleDurationMs(beatsEnabled, projectBpm).coerceAtLeast(1L)
        val offsetTimelineMs = sourceOffsetMs.toDouble() / effRate
        val raw = offsetTimelineMs + local.toDouble()
        var mod = raw % cycleMs.toDouble()
        if (mod < 0.0) mod += cycleMs.toDouble()
        return kotlin.math.round(mod * effRate).toLong().coerceIn(0L, sourceDurationMs)
    }
    return sourceTimeMs(curTimeMs, ratio)
}

/**
 * Shared source-time lookup for any linked audio/media/MIDI layer driving playback, export, or waveform.
 * Returns null if [curTimeMs] is outside the layer's active [startTimeMs, startTimeMs + durationMs) window.
 */
fun Layer.linkedSourceTimeMsOrNull(
    curTimeMs: Long,
    beatsEnabled: Boolean = false,
    projectBpm: Float = 120f
): Long? {
    if (curTimeMs < startTimeMs || curTimeMs >= startTimeMs + durationMs) return null
    return linkedSourceTimeMs(curTimeMs, beatsEnabled, projectBpm)
}

/**
 * Shared source-time lookup for any linked audio/media/MIDI layer driving a visual waveform.
 */
fun Layer.linkedSourceTimeMs(
    curTimeMs: Long,
    beatsEnabled: Boolean = false,
    projectBpm: Float = 120f
): Long {
    val local = (curTimeMs - startTimeMs).coerceAtLeast(0L)
    return when (this) {
        is AudioLayer -> sourceTimeMs(curTimeMs, beatsEnabled, projectBpm)
        is MediaLayer -> effectiveSourceTimeMs(curTimeMs)
        is MidiNoteLayer -> local
        else -> sourceOffsetMs + (local * speedMultiplier).toLong()
    }
}

/**
 * Offset in milliseconds inside the stretched/speed-adjusted PCM buffer used by AudioDspPlayer & AudioExportMixer.
 */
fun Layer.stretchedPcmOffsetMs(
    curTimeMs: Long,
    beatsEnabled: Boolean = false,
    projectBpm: Float = 120f
): Long {
    val ratio = effectiveAudioStretchRatio(beatsEnabled, projectBpm).coerceAtLeast(0.01f)
    val local = (curTimeMs - startTimeMs).coerceAtLeast(0L)
    val rawOffset = ((sourceOffsetMs / ratio) + local).toLong().coerceAtLeast(0L)
    return if (this is AudioLayer && isLoopingAudio()) {
        val cycleMs = loopCycleDurationMs(beatsEnabled, projectBpm).coerceAtLeast(1L)
        rawOffset % cycleMs
    } else {
        rawOffset
    }
}

fun Layer.linkedSourceDurationMs(fallbackDurationMs: Long = 0L): Long {
    return when (this) {
        is AudioLayer -> when {
            sourceDurationMs > 0L -> sourceDurationMs
            fallbackDurationMs > 0L -> fallbackDurationMs
            else -> durationMs.coerceAtLeast(1L)
        }
        else -> if (fallbackDurationMs > 0L) fallbackDurationMs else durationMs.coerceAtLeast(1L)
    }
}

fun AudioLayer.recalculateForTempoChange(
    oldProjectBpm: Float,
    oldBeatsEnabled: Boolean,
    newProjectBpm: Float,
    newBeatsEnabled: Boolean,
    newSourceBpm: Float? = null,
    newSyncToProjectBpm: Boolean? = null
): AudioLayer {
    val oldSrcBpm = effectiveSourceBpm()
    val oldRatio = if (oldBeatsEnabled && syncToProjectBpm && oldSrcBpm in 20f..350f && oldProjectBpm in 20f..350f) {
        (oldProjectBpm / oldSrcBpm).coerceIn(0.25f, 4.0f)
    } else {
        1f
    }

    val updatedDetectedBpm = newSourceBpm?.coerceIn(20f, 350f) ?: detectedBpm
    val updatedAcidBpm = if (newSourceBpm != null && isAcidized) newSourceBpm.coerceIn(20f, 350f) else acidBpm
    val updatedSync = newSyncToProjectBpm ?: syncToProjectBpm
    val nextSrcBpm = when {
        updatedDetectedBpm in 20f..350f -> updatedDetectedBpm
        updatedAcidBpm in 20f..350f -> updatedAcidBpm
        else -> 0f
    }
    val nextRatio = if (newBeatsEnabled && updatedSync && nextSrcBpm in 20f..350f && newProjectBpm in 20f..350f) {
        (newProjectBpm / nextSrcBpm).coerceIn(0.25f, 4.0f)
    } else {
        1f
    }

    val inferredSourceDurationMs = if (sourceDurationMs > 0L) {
        sourceDurationMs
    } else {
        (durationMs * oldRatio.toDouble()).toLong().coerceAtLeast(100L)
    }

    val updatedDurationMs = if (newBeatsEnabled && updatedSync && isAcidized && acidBeats > 0 && newSourceBpm == null && newProjectBpm in 20f..350f) {
        ((acidBeats * 60000.0) / newProjectBpm).toLong().coerceAtLeast(100L)
    } else if (kotlin.math.abs(oldRatio - nextRatio) >= 0.0005f) {
        val expectedOldFullDuration = (inferredSourceDurationMs / oldRatio.toDouble()).toLong()
        val isUntrimmedOrManualBpm = sourceDurationMs > 0L &&
            (durationMs >= expectedOldFullDuration - 50L || newSourceBpm != null)
        if (isUntrimmedOrManualBpm) {
            kotlin.math.round(inferredSourceDurationMs / nextRatio.toDouble()).toLong().coerceAtLeast(100L)
        } else {
            kotlin.math.round(durationMs * (oldRatio.toDouble() / nextRatio.toDouble())).toLong().coerceAtLeast(100L)
        }
    } else {
        durationMs.coerceAtLeast(100L)
    }

    return copy(
        acidBpm = updatedAcidBpm,
        detectedBpm = updatedDetectedBpm,
        syncToProjectBpm = updatedSync,
        sourceDurationMs = inferredSourceDurationMs,
        durationMs = updatedDurationMs
    )
}

enum class SamplerMode {
    OSCILLATOR,
    AUDIO,
    SOUNDFONT,
    MCHASDRAW,
    DRUMPAD
}

data class MidiNoteEvent(
    val id: String,
    val midiNote: Int,
    val startBeat: Float,
    val durationBeats: Float = 1f,
    val velocity: Float = 0.85f,
    val channel: Int = -1, // 0..15 from imported MIDI (-1 = inherit layer channel)
    val programNumber: Int? = null // 0..127 GM program from imported MIDI
)

data class MidiNoteLayer(
    override val id: String,
    override val name: String,
    override val transform: Transform = Transform(),
    override val effects: List<EffectModel> = emptyList(),
    override val startTimeMs: Long = 0L,
    override val durationMs: Long = 4000L,
    override val blendMode: String = "NORMAL",
    override val isMask: Boolean = false,
    override val speedMultiplier: Float = 1f,
    override val sourceOffsetMs: Long = 0L,
    override val volume: Float = 1f,
    override val isMuted: Boolean = false,
    override val isVisible: Boolean = true,
    val notes: List<MidiNoteEvent> = listOf(
        MidiNoteEvent("note_1", 60, 0f, 1f, 0.9f),
        MidiNoteEvent("note_2", 64, 1f, 1f, 0.85f),
        MidiNoteEvent("note_3", 67, 2f, 1f, 0.85f),
        MidiNoteEvent("note_4", 72, 3f, 1f, 0.9f)
    ),
    val samplerMode: SamplerMode = SamplerMode.OSCILLATOR,
    val oscWaveform: Int = 0, // 0=Saw, 1=Sq, 2=Tri, 3=Sine, 4=Noise
    val attackMs: Float = 10f,
    val decayMs: Float = 120f,
    val sustainLevel: Float = 0.7f,
    val releaseMs: Float = 180f,
    val sampleUri: String = "",
    val sampleName: String = "",
    val sampleRootNote: Int = 60,
    val sampleIsAcidized: Boolean = false,
    val sampleAcidBpm: Float = 0f,
    val sampleAcidBeats: Int = 0,
    val sampleLoopStretch: Boolean = true,
    val soundFontUri: String = "built_in://piano",
    val soundFontName: String = "Built-in Grand Piano",
    val soundFontPresetIndex: Int = 0,
    val midiChannel: Int = 0, // 0..15 (9 = GM Channel 10 Drums)
    // MchaSDraw (converted from MatchaSynthDraw) wavetable + 14 normalized parameters
    val drawWavetable: List<Float> = emptyList(),
    val drawAttack: Float = 0.05f,
    val drawDecay: Float = 0.35f,
    val drawSustain: Float = 0.75f,
    val drawRelease: Float = 0.30f,
    val drawCutoff: Float = 0.85f,
    val drawReso: Float = 0.15f,
    val drawUnison: Float = 0.34f,
    val drawDetune: Float = 0.25f,
    val drawVibRate: Float = 0.45f,
    val drawVibDep: Float = 0.00f,
    val drawDlyTime: Float = 0.40f,
    val drawDlyMix: Float = 0.20f,
    val drawGlide: Float = 0.00f,
    val drawVolume: Float = 0.70f,
    // DrumPad 8-pad sample drum machine parameters (Boochi44/free-drum-samples CC0 kits)
    val drumKit: String = "HARD_TRAP",
    val drumPitch: Float = 0.50f,
    val drumDecay: Float = 0.85f,
    val drumTone: Float = 0.95f,
    val drumDrive: Float = 0.00f,
    val drumVolume: Float = 0.85f,
    val drumPadGains: List<Float> = List(8) { 0.85f },
    val drumPadPitches: List<Float> = List(8) { 0.50f },
    val drumPadMutes: List<Boolean> = List(8) { false },
    val drumPadSamples: List<Int> = List(8) { 0 },
    val loopEnabled: Boolean = true,
    val loopLengthBeats: Float = 0f, // 0f = auto-compute rounded up to beatsPerBar
    val beatsPerBar: Int = 4,
    val loopOffsetBeats: Float = 0f
) : Layer() {
    /**
     * Effective single-cycle loop length in beats, including any trailing rest.
     * Uses explicit [loopLengthBeats] when set (> 0), otherwise rounds the last note end
     * up to the nearest complete bar of [beatsPerBar] beats so loops stay on-beat.
     */
    fun effectiveLoopBeats(): Float {
        val bar = beatsPerBar.coerceIn(1, 16).toFloat()
        if (loopLengthBeats > 0.01f) {
            return loopLengthBeats
        }
        if (notes.isEmpty()) return bar
        val maxEnd = notes.maxOfOrNull { it.startBeat.coerceAtLeast(0f) + it.durationBeats.coerceAtLeast(0.05f) } ?: bar
        if (maxEnd <= 0.01f) return bar
        val bars = kotlin.math.ceil((maxEnd / bar) - 1e-4f).coerceAtLeast(1f)
        return bars * bar
    }

    /**
     * Loop phase offset normalized cleanly into [0, effectiveLoopBeats()).
     */
    fun normalizedLoopOffsetBeats(): Float {
        val loopBeats = effectiveLoopBeats()
        if (loopBeats <= 0.01f) return 0f
        val mod = loopOffsetBeats % loopBeats
        val wrapped = if (mod < 0f) mod + loopBeats else mod
        return if (kotlin.math.abs(wrapped - loopBeats) < 1e-4f || kotlin.math.abs(wrapped) < 1e-4f) 0f else wrapped
    }

    /**
     * Exact duration in milliseconds of one complete MIDI loop cycle at [projectBpm].
     */
    fun loopDurationMs(projectBpm: Float): Long {
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        return kotlin.math.round((effectiveLoopBeats().toDouble() * 60000.0) / safeBpm.toDouble())
            .toLong()
            .coerceAtLeast(100L)
    }

    /**
     * Trailing rest duration in beats between the last note-off and the loop end boundary.
     */
    fun trailingRestBeats(): Float {
        val maxEnd = notes.maxOfOrNull { it.startBeat.coerceAtLeast(0f) + it.durationBeats.coerceAtLeast(0.05f) } ?: 0f
        return (effectiveLoopBeats() - maxEnd).coerceAtLeast(0f)
    }

    /**
     * Expands single-cycle [notes] across the full layer [durationMs] when [loopEnabled] is true,
     * preserving the exact trailing rest inside each [effectiveLoopBeats] cycle and wrapping
     * cleanly by [loopOffsetBeats] so head trims/extensions keep notes phase-locked.
     */
    fun expandNotesForDuration(projectBpm: Float, maxExpandedNotes: Int = 4096): List<MidiNoteEvent> {
        if (notes.isEmpty()) return emptyList()
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val clipDurationBeats = (durationMs.coerceAtLeast(0L).toDouble() * safeBpm.toDouble() / 60000.0).toFloat()
        val loopBeats = effectiveLoopBeats()
        if (!loopEnabled || loopBeats <= 0.01f) {
            return notes
        }
        val offsetBeats = normalizedLoopOffsetBeats()
        val cap = maxExpandedNotes.coerceAtLeast(notes.size)
        val estimatedCycles = kotlin.math.ceil((clipDurationBeats + offsetBeats) / loopBeats).toInt().coerceAtLeast(1)
        val expanded = ArrayList<MidiNoteEvent>(minOf(cap, notes.size * estimatedCycles))
        var cycle = 0
        while (cycle < 1000 && expanded.size < cap) {
            val cycleShift = cycle * loopBeats - offsetBeats
            if (cycleShift >= clipDurationBeats - 0.0001f) break
            for (note in notes) {
                if (expanded.size >= cap) break
                val rawStart = note.startBeat.coerceAtLeast(0f) + cycleShift
                val rawDur = note.durationBeats.coerceAtLeast(0.05f)
                val rawEnd = rawStart + rawDur
                if (rawEnd <= 0.0001f || rawStart >= clipDurationBeats - 0.0001f) continue
                val clippedStart = rawStart.coerceAtLeast(0f)
                val clippedDur = (rawEnd - clippedStart).coerceAtLeast(0.05f)
                expanded.add(
                    if (cycle == 0 && offsetBeats <= 0.0001f) {
                        note.copy(startBeat = clippedStart, durationBeats = clippedDur)
                    } else {
                        note.copy(
                            id = "${note.id}_loop$cycle",
                            startBeat = clippedStart,
                            durationBeats = clippedDur
                        )
                    }
                )
            }
            cycle++
        }
        return expanded
    }
}

data class Model3DLayer(
    override val id: String,
    override val name: String,
    override val transform: Transform,
    override val effects: List<EffectModel> = emptyList(),
    override val startTimeMs: Long = 0L,
    override val durationMs: Long = 5000L,
    override val blendMode: String = "NORMAL",
    override val isMask: Boolean = false,
    override val speedMultiplier: Float = 1f,
    override val sourceOffsetMs: Long = 0L,
    override val volume: Float = 1f,
    override val isMuted: Boolean = false,
    override val isVisible: Boolean = true,
    val objUri: String,
    val originalPath: String? = null,
    val textureUri: String? = null,
    val baseColor: Int = 0xFF88A96E.toInt(),
    val rotX: List<Keyframe<Float>> = listOf(Keyframe(0L, 15f)),
    val rotY: List<Keyframe<Float>> = listOf(Keyframe(0L, -25f)),
    val rotZ: List<Keyframe<Float>> = listOf(Keyframe(0L, 0f)),
    val modelScale: List<Keyframe<Float>> = listOf(Keyframe(0L, 1f)),
    val fov: Float = 45f,
    val enableLighting: Boolean = true,
    val wireframe: Boolean = false,
    val doubleSided: Boolean = true,
    val animated3DProperties: Set<String> = emptySet(),
    val partTextures: Map<String, String> = emptyMap()
) : Layer() {
    fun is3DPropAnimated(propName: String): Boolean {
        if (animated3DProperties.contains(propName)) return true
        return when (propName) {
            "rotX" -> rotX.size > 1
            "rotY" -> rotY.size > 1
            "rotZ" -> rotZ.size > 1
            "modelScale" -> modelScale.size > 1
            else -> false
        }
    }

    fun toggle3DPropAnimated(propName: String, currentVal: Float): Model3DLayer {
        val currentlyAnimated = is3DPropAnimated(propName)
        val newSet = if (currentlyAnimated) animated3DProperties - propName else animated3DProperties + propName
        return if (currentlyAnimated) {
            when (propName) {
                "rotX" -> copy(rotX = listOf(Keyframe(0L, currentVal)), animated3DProperties = newSet)
                "rotY" -> copy(rotY = listOf(Keyframe(0L, currentVal)), animated3DProperties = newSet)
                "rotZ" -> copy(rotZ = listOf(Keyframe(0L, currentVal)), animated3DProperties = newSet)
                "modelScale" -> copy(modelScale = listOf(Keyframe(0L, currentVal)), animated3DProperties = newSet)
                else -> copy(animated3DProperties = newSet)
            }
        } else {
            copy(animated3DProperties = newSet)
        }
    }
}

data class GroupLayer(
    override val id: String,
    override val name: String,
    override val transform: Transform,
    override val effects: List<EffectModel> = emptyList(),
    override val startTimeMs: Long = 0L,
    override val durationMs: Long = 5000L,
    override val blendMode: String = "NORMAL",
    override val isMask: Boolean = false,
    override val speedMultiplier: Float = 1f,
    override val sourceOffsetMs: Long = 0L,
    override val volume: Float = 1f,
    override val isMuted: Boolean = false,
    override val isVisible: Boolean = true,
    val children: List<Layer> = emptyList(),
    val isExpanded: Boolean = true
) : Layer()

fun effectiveVolume(layer: Layer): Float = if (layer.isMuted) 0f else layer.volume

fun Layer.withMuted(muted: Boolean): Layer = when (this) {
    is MediaLayer -> copy(isMuted = muted)
    is ShapeLayer -> copy(isMuted = muted)
    is TextLayer -> copy(isMuted = muted)
    is AudioLayer -> copy(isMuted = muted)
    is MidiNoteLayer -> copy(isMuted = muted)
    is Model3DLayer -> copy(isMuted = muted)
    is GroupLayer -> copy(isMuted = muted)
}

fun Layer.withVisible(visible: Boolean): Layer = when (this) {
    is MediaLayer -> copy(isVisible = visible)
    is ShapeLayer -> copy(isVisible = visible)
    is TextLayer -> copy(isVisible = visible)
    is AudioLayer -> copy(isVisible = visible)
    is MidiNoteLayer -> copy(isVisible = visible)
    is Model3DLayer -> copy(isVisible = visible)
    is GroupLayer -> copy(isVisible = visible)
}

fun Layer.withVolume(newVolume: Float): Layer = when (this) {
    is MediaLayer -> copy(volume = newVolume)
    is ShapeLayer -> copy(volume = newVolume)
    is TextLayer -> copy(volume = newVolume)
    is AudioLayer -> copy(volume = newVolume)
    is MidiNoteLayer -> copy(volume = newVolume)
    is Model3DLayer -> copy(volume = newVolume)
    is GroupLayer -> copy(volume = newVolume)
}

fun Layer.withTransform(newTransform: Transform): Layer = when (this) {
    is MediaLayer -> copy(transform = newTransform)
    is ShapeLayer -> copy(transform = newTransform)
    is TextLayer -> copy(transform = newTransform)
    is AudioLayer -> copy(transform = newTransform)
    is MidiNoteLayer -> copy(transform = newTransform)
    is Model3DLayer -> copy(transform = newTransform)
    is GroupLayer -> copy(transform = newTransform)
}

fun Layer.withBlendMode(mode: String): Layer = when (this) {
    is MediaLayer -> copy(blendMode = mode)
    is ShapeLayer -> copy(blendMode = mode)
    is TextLayer -> copy(blendMode = mode)
    is AudioLayer -> copy(blendMode = mode)
    is MidiNoteLayer -> copy(blendMode = mode)
    is Model3DLayer -> copy(blendMode = mode)
    is GroupLayer -> copy(blendMode = mode)
}

fun Layer.withIsMask(mask: Boolean): Layer = when (this) {
    is MediaLayer -> copy(isMask = mask)
    is ShapeLayer -> copy(isMask = mask)
    is TextLayer -> copy(isMask = mask)
    is AudioLayer -> copy(isMask = mask)
    is MidiNoteLayer -> copy(isMask = mask)
    is Model3DLayer -> copy(isMask = mask)
    is GroupLayer -> copy(isMask = mask)
}

fun List<Layer>.flattenLeafLayers(): List<Layer> {
    val result = mutableListOf<Layer>()
    for (layer in this) {
        if (layer is GroupLayer) {
            result.addAll(layer.children.flattenLeafLayers())
        } else {
            result.add(layer)
        }
    }
    return result
}

fun List<Layer>.flattenAllLayers(): List<Layer> {
    val result = mutableListOf<Layer>()
    for (layer in this) {
        result.add(layer)
        if (layer is GroupLayer) {
            result.addAll(layer.children.flattenAllLayers())
        }
    }
    return result
}

fun List<Layer>.findLayerRecursive(id: String?): Layer? {
    if (id == null) return null
    for (layer in this) {
        if (layer.id == id) return layer
        if (layer is GroupLayer) {
            val found = layer.children.findLayerRecursive(id)
            if (found != null) return found
        }
    }
    return null
}

fun List<Layer>.replaceLayerRecursive(updated: Layer): List<Layer> {
    return map { layer ->
        if (layer.id == updated.id) {
            updated
        } else if (layer is GroupLayer) {
            val newChildren = layer.children.replaceLayerRecursive(updated)
            if (newChildren != layer.children) layer.copy(children = newChildren) else layer
        } else {
            layer
        }
    }
}

fun List<Layer>.removeLayerRecursive(targetId: String): List<Layer> {
    return mapNotNull { layer ->
        if (layer.id == targetId) {
            null
        } else if (layer is GroupLayer) {
            val remaining = layer.children.removeLayerRecursive(targetId)
            if (remaining.isEmpty()) null else layer.copy(children = remaining)
        } else {
            layer
        }
    }
}

fun Layer.renameLayer(newName: String): Layer {
    val trimmed = newName.ifBlank { "Layer" }
    return when (this) {
        is MediaLayer -> copy(name = trimmed)
        is ShapeLayer -> copy(name = trimmed)
        is TextLayer -> copy(name = trimmed)
        is AudioLayer -> copy(name = trimmed)
        is MidiNoteLayer -> copy(name = trimmed)
        is Model3DLayer -> copy(name = trimmed)
        is GroupLayer -> copy(name = trimmed)
    }
}

fun Layer.shiftTimingRecursive(deltaMs: Long): Layer {
    if (deltaMs == 0L) return this
    val newStart = (startTimeMs + deltaMs).coerceAtLeast(0L)
    return when (this) {
        is MediaLayer -> copy(startTimeMs = newStart)
        is ShapeLayer -> copy(startTimeMs = newStart)
        is TextLayer -> copy(startTimeMs = newStart)
        is AudioLayer -> copy(startTimeMs = newStart)
        is MidiNoteLayer -> copy(startTimeMs = newStart)
        is Model3DLayer -> copy(startTimeMs = newStart)
        is GroupLayer -> copy(
            startTimeMs = newStart,
            children = children.map { it.shiftTimingRecursive(deltaMs) }
        )
    }
}

fun getEffectTime(layer: Layer, currentTimeMs: Long): Long {
    return (currentTimeMs - layer.startTimeMs).coerceAtLeast(0L)
}

fun updateEffectPropertyVal(
    keyframes: List<Keyframe<Float>>,
    currentTimeMs: Long,
    newValue: Float,
    isAnimated: Boolean
): List<Keyframe<Float>> {
    if (!isAnimated) {
        return listOf(Keyframe(0L, newValue))
    }
    // We can call updateOrInsertKeyframe if available or inline it/import it
    val tolerance = 75L
    val existingIndex = keyframes.indexOfFirst { kotlin.math.abs(it.timeMs - currentTimeMs) <= tolerance }
    val result = keyframes.toMutableList()

    if (existingIndex >= 0) {
        val old = result[existingIndex]
        result[existingIndex] = old.copy(value = newValue)
    } else {
        result.add(Keyframe(currentTimeMs, newValue, SpeedCurve(SpeedCurve.Type.LINEAR)))
    }
    return result.sortedBy { it.timeMs }
}

/**
 * Computes the exact scene duration from its layers so video/playback duration matches
 * active layers instead of padding trailing empty time.
 */
fun computeSceneDurationMs(layers: List<Layer>, emptyFallbackMs: Long = 5000L): Long {
    if (layers.isEmpty()) return emptyFallbackMs
    return layers.maxOf { it.startTimeMs + it.durationMs }.coerceAtLeast(100L)
}


