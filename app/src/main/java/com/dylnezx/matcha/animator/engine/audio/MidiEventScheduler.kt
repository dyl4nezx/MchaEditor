package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class PreparedMidiNote(
    val startFrame: Long,
    val noteOffFrame: Long,
    val endFrame: Long,
    val midiNote: Int,
    val velocity: Float,
    val frequency: Double,
    val phaseInc: Double,
    val gainL: Float,
    val gainR: Float,
    val sfSample: SoundFontNoteSample?,
    val sfStep: Double,
    val audioPitchRatio: Double,
    val noiseSeed: Int
)

data class PreparedInstrument(
    val samplerMode: SamplerMode,
    val oscWaveform: Int,
    val attackFrames: Int,
    val decayFrames: Int,
    val sustainLevel: Float,
    val releaseFrames: Int,
    val volume: Float,
    val sampleRootNote: Int,
    val sampleIsAcidized: Boolean,
    val sampleAcidBpm: Float,
    val sampleLoopStretch: Boolean,
    val preparedAudio: DecodedAudio?,
    val soundFontUri: String,
    val soundFontPresetIndex: Int,
    val mchaSDrawParams: MchaSDrawParams? = null,
    val drumPadParams: DrumPadParams? = null
)

data class PreparedMidiState(
    val notes: List<PreparedMidiNote>,
    val bpm: Float,
    val sampleRate: Int,
    val channels: Int,
    val durationFrames: Long,
    val instrument: PreparedInstrument,
    val effects: List<EffectModel>,
    val layerStartTimeMs: Long
)

/**
 * Compiles MIDI note beat positions into sorted sample-frame events and provides
 * fast binary-search lookup and O(notes) waveform visualization envelopes.
 */
object MidiEventScheduler {

    fun expandNotesForLayer(
        layer: MidiNoteLayer,
        projectBpm: Float,
        maxExpandedNotes: Int = 4096
    ): List<com.dylnezx.matcha.animator.data.model.MidiNoteEvent> {
        return layer.expandNotesForDuration(projectBpm, maxExpandedNotes)
    }

    fun prepareState(
        layer: MidiNoteLayer,
        projectBpm: Float,
        sampleRate: Int = 44100,
        channels: Int = 2,
        sampleAudio: DecodedAudio? = null,
        soundFontBank: SoundFontBank? = null
    ): PreparedMidiState {
        val sr = sampleRate.coerceAtLeast(8000)
        val ch = channels.coerceIn(1, 2)
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val secPerBeat = 60.0 / safeBpm.toDouble()
        val durationFrames = ((layer.durationMs.coerceAtLeast(0L) * sr.toLong()) / 1000L)

        val mchaParams = if (layer.samplerMode == SamplerMode.MCHASDRAW) {
            MchaSDrawParams.fromLayer(layer)
        } else {
            null
        }
        val drumParams = if (layer.samplerMode == SamplerMode.DRUMPAD) {
            DrumPadParams.fromLayer(layer)
        } else {
            null
        }
        val (attackFrames, decayFrames, releaseFrames) = when {
            mchaParams != null -> MchaSDrawEngine.adsrFrames(mchaParams, sr)
            drumParams != null -> Triple(1, 1, (sr * 3.8f).roundToInt().coerceAtLeast(1))
            else -> Triple(
                ((layer.attackMs.coerceAtLeast(1f) / 1000f) * sr).roundToInt().coerceAtLeast(1),
                ((layer.decayMs.coerceAtLeast(1f) / 1000f) * sr).roundToInt().coerceAtLeast(1),
                ((layer.releaseMs.coerceAtLeast(5f) / 1000f) * sr).roundToInt().coerceAtLeast(1)
            )
        }
        val sustain = when {
            mchaParams != null -> mchaParams.sustain
            drumParams != null -> 1f
            else -> layer.sustainLevel
        }.coerceIn(0f, 1f)

        val preparedAudio = MidiSynthesizer.prepareAudioSample(layer, safeBpm, sampleAudio)

        val instrument = PreparedInstrument(
            samplerMode = layer.samplerMode,
            oscWaveform = layer.oscWaveform,
            attackFrames = attackFrames,
            decayFrames = decayFrames,
            sustainLevel = sustain,
            releaseFrames = releaseFrames,
            volume = effectiveVolume(layer).coerceIn(0f, 2f),
            sampleRootNote = layer.sampleRootNote,
            sampleIsAcidized = layer.sampleIsAcidized,
            sampleAcidBpm = layer.sampleAcidBpm,
            sampleLoopStretch = layer.sampleLoopStretch,
            preparedAudio = preparedAudio,
            soundFontUri = layer.soundFontUri,
            soundFontPresetIndex = layer.soundFontPresetIndex,
            mchaSDrawParams = mchaParams,
            drumPadParams = drumParams
        )

        if (layer.notes.isEmpty() || durationFrames <= 0L) {
            return PreparedMidiState(
                notes = emptyList(),
                bpm = safeBpm,
                sampleRate = sr,
                channels = ch,
                durationFrames = durationFrames,
                instrument = instrument,
                effects = layer.effects,
                layerStartTimeMs = layer.startTimeMs
            )
        }

        // Cache SoundFont zone sample resolution across repeated pitch/velocity notes
        val sfSampleCache = if (layer.samplerMode == SamplerMode.SOUNDFONT && soundFontBank != null) {
            HashMap<Int, SoundFontNoteSample?>()
        } else {
            null
        }

        val expandedNotes = expandNotesForLayer(layer, safeBpm)
        val preparedNotes = ArrayList<PreparedMidiNote>(expandedNotes.size)
        for (note in expandedNotes) {
            val startSec = note.startBeat.coerceAtLeast(0f) * secPerBeat
            val durSec = note.durationBeats.coerceAtLeast(0.05f) * secPerBeat
            val startFrame = (startSec * sr).roundToLong().coerceAtLeast(0L)
            if (startFrame >= durationFrames) continue

            val noteOnFrames = (durSec * sr).roundToLong().coerceAtLeast(1L)
            val noteOffFrame = startFrame + noteOnFrames
            val endFrame = noteOffFrame + releaseFrames.toLong()
            val vel = note.velocity.coerceIn(0.05f, 1.0f)
            val midi = note.midiNote.coerceIn(0, 127)
            val freq = 440.0 * 2.0.pow((midi - 69) / 12.0)
            val phaseInc = freq / sr.toDouble()

            val pan = if (ch == 2) ((midi - 60) / 48f).coerceIn(-0.4f, 0.4f) else 0f
            val gainL = if (ch == 2) (1f - pan * 0.35f) else 1f
            val gainR = if (ch == 2) (1f + pan * 0.35f) else 1f

            val sfSample = if (sfSampleCache != null && soundFontBank != null) {
                val velInt = (vel * 127f).roundToInt().coerceIn(0, 127)
                val effectivePreset = SoundFontParser.resolvePresetForNote(
                    uri = layer.soundFontUri,
                    layerPresetIndex = layer.soundFontPresetIndex,
                    layerChannel = layer.midiChannel,
                    noteChannel = note.channel,
                    noteProgramNumber = note.programNumber
                )
                val cacheKey = (effectivePreset shl 15) or (midi shl 8) or velInt
                if (sfSampleCache.containsKey(cacheKey)) {
                    sfSampleCache[cacheKey]
                } else {
                    soundFontBank.resolveSampleForNote(
                        presetIndex = effectivePreset,
                        midiNote = midi,
                        velocity = velInt
                    ).also { sfSampleCache[cacheKey] = it }
                }
            } else {
                null
            }

            val sfStep = if (sfSample != null) {
                sfSample.pitchFactor.toDouble() * (sfSample.sampleRate.toDouble() / sr.toDouble())
            } else {
                1.0
            }

            val audioPitchRatio = if (preparedAudio != null) {
                2.0.pow((midi - layer.sampleRootNote) / 12.0) * (preparedAudio.sampleRate.toDouble() / sr.toDouble())
            } else {
                1.0
            }

            val noiseSeed = (midi * 73856093) xor (startFrame.toInt() * 19349663) xor 0x5A17

            preparedNotes.add(
                PreparedMidiNote(
                    startFrame = startFrame,
                    noteOffFrame = noteOffFrame,
                    endFrame = endFrame,
                    midiNote = midi,
                    velocity = vel,
                    frequency = freq,
                    phaseInc = phaseInc,
                    gainL = gainL,
                    gainR = gainR,
                    sfSample = sfSample,
                    sfStep = sfStep,
                    audioPitchRatio = audioPitchRatio,
                    noiseSeed = noiseSeed
                )
            )
        }

        preparedNotes.sortWith(compareBy<PreparedMidiNote> { it.startFrame }.thenBy { it.midiNote })

        return PreparedMidiState(
            notes = preparedNotes,
            bpm = safeBpm,
            sampleRate = sr,
            channels = ch,
            durationFrames = durationFrames,
            instrument = instrument,
            effects = layer.effects,
            layerStartTimeMs = layer.startTimeMs
        )
    }

    /**
     * Binary search for the first note whose startFrame >= targetFrame.
     */
    fun findFirstNoteAtOrAfter(notes: List<PreparedMidiNote>, targetFrame: Long): Int {
        var low = 0
        var high = notes.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (notes[mid].startFrame < targetFrame) {
                low = mid + 1
            } else {
                high = mid
            }
        }
        return low
    }

    /**
     * Fast O(notes) amplitude envelope estimation for UI waveform previewing
     * without running full PCM synthesis.
     */
    fun computeWaveformEnvelope(
        layer: MidiNoteLayer,
        projectBpm: Float,
        bucketCount: Int = 100
    ): FloatArray {
        val count = bucketCount.coerceAtLeast(1)
        val out = FloatArray(count)
        val durMs = layer.durationMs.coerceAtLeast(1L).toFloat()
        if (layer.notes.isEmpty()) return out

        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val msPerBeat = 60000f / safeBpm
        val releaseMs = layer.releaseMs.coerceAtLeast(5f)
        val sustainWeight = 0.35f + 0.65f * layer.sustainLevel.coerceIn(0f, 1f)

        val expandedNotes = expandNotesForLayer(layer, safeBpm)
        var maxPeak = 0f
        for (note in expandedNotes) {
            val startMs = note.startBeat.coerceAtLeast(0f) * msPerBeat
            val noteOnMs = note.durationBeats.coerceAtLeast(0.05f) * msPerBeat
            val endMs = (startMs + noteOnMs + releaseMs * 0.5f).coerceAtMost(durMs)
            if (startMs >= durMs) continue

            val bStart = ((startMs / durMs) * count).toInt().coerceIn(0, count - 1)
            val bEnd = ((endMs / durMs) * count).toInt().coerceIn(bStart, count - 1)
            val vel = note.velocity.coerceIn(0.05f, 1f)
            for (b in bStart..bEnd) {
                val contribution = if (b == bStart) vel else vel * sustainWeight
                out[b] += contribution
                if (out[b] > maxPeak) maxPeak = out[b]
            }
        }

        if (maxPeak > 0f) {
            for (b in out.indices) {
                out[b] = (out[b] / maxPeak).coerceIn(0.05f, 1f)
            }
        } else {
            for (b in out.indices) {
                out[b] = (abs(kotlin.math.sin(b * 0.2).toFloat()) * 0.3f + 0.05f).coerceIn(0.05f, 1f)
            }
        }
        return out
    }
}
