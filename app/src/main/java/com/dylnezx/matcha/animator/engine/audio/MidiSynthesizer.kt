package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.net.Uri
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Polyphonic MIDI/Note synthesizer supporting three sampler engines:
 * 1. OSCILLATOR (Saw, Square, Triangle, Sine, Noise + ADSR)
 * 2. AUDIO (Imported audio / Acidized WAV with automatic tempo sync to project BPM + pitch tracking)
 * 3. SOUNDFONT (Real .sf2 SoundFont banks + built-in acoustic/electric/bass presets)
 */
object MidiSynthesizer {

    private val sampleCache = ConcurrentHashMap<String, DecodedAudio>()
    private val stretchedCache = ConcurrentHashMap<String, DecodedAudio>()
    private val sf2Cache = ConcurrentHashMap<String, SoundFontBank>()

    fun clearCaches() {
        sampleCache.clear()
        stretchedCache.clear()
        sf2Cache.clear()
    }

    fun loadSample(context: Context, uriString: String): DecodedAudio? {
        if (uriString.isBlank()) return null
        sampleCache[uriString]?.let { return it }

        val uri = Uri.parse(uriString)
        val (_, wavDecoded) = AcidWavParser.decodeWavUri(context, uri)
        val decoded = wavDecoded ?: try {
            AudioDecoder(context).decodeAudioToPcm(uri, maxDurationMs = 60000L)
        } catch (_: Exception) {
            null
        }
        if (decoded != null && decoded.pcm.isNotEmpty()) {
            if (sampleCache.size > 16) sampleCache.clear()
            sampleCache[uriString] = decoded
        }
        return decoded
    }

    fun loadSoundFont(context: Context, uriString: String): SoundFontBank? {
        if (SoundFontParser.isBuiltIn(uriString)) {
            return SoundFontParser.loadBuiltInBank(context)
        }
        sf2Cache[uriString]?.let { return it }
        val parsed = SoundFontParser.parseUri(context, uriString)
        if (parsed != null) {
            if (sf2Cache.size > 8) sf2Cache.clear()
            sf2Cache[uriString] = parsed
        }
        return parsed
    }

    fun synthesize(
        context: Context,
        layer: MidiNoteLayer,
        projectBpm: Float,
        sampleRate: Int = 44100,
        channelCount: Int = 2
    ): ShortArray {
        val sampleAudio = if (layer.samplerMode == SamplerMode.AUDIO && layer.sampleUri.isNotBlank()) {
            loadSample(context, layer.sampleUri)
        } else {
            null
        }
        val sf2Bank = if (layer.samplerMode == SamplerMode.SOUNDFONT) {
            loadSoundFont(context, layer.soundFontUri)
        } else {
            null
        }
        if (layer.samplerMode == SamplerMode.DRUMPAD) {
            DrumPadSampleBank.init(context)
        }
        return synthesize(
            layer = layer,
            projectBpm = projectBpm,
            sampleRate = sampleRate,
            channelCount = channelCount,
            sampleAudio = sampleAudio,
            soundFontBank = sf2Bank
        )
    }

    fun synthesize(
        layer: MidiNoteLayer,
        projectBpm: Float,
        sampleRate: Int = 44100,
        channelCount: Int = 2,
        sampleAudio: DecodedAudio? = null,
        soundFontBank: SoundFontBank? = null
    ): ShortArray {
        val ch = channelCount.coerceIn(1, 2)
        val sr = sampleRate.coerceAtLeast(8000)
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val totalFrames = ((layer.durationMs * sr.toLong()) / 1000L).toInt().coerceAtLeast(0)
        if (totalFrames == 0 || layer.notes.isEmpty()) {
            return ShortArray(totalFrames * ch)
        }

        if (layer.samplerMode == SamplerMode.MCHASDRAW) {
            return MchaSDrawEngine.synthesizeOffline(
                layer = layer,
                projectBpm = safeBpm,
                sampleRate = sr,
                channelCount = ch
            )
        }
        if (layer.samplerMode == SamplerMode.DRUMPAD) {
            return DrumPadEngine.synthesizeOffline(
                layer = layer,
                projectBpm = safeBpm,
                sampleRate = sr,
                channelCount = ch
            )
        }

        val mix = FloatArray(totalFrames * ch)
        val secPerBeat = 60.0 / safeBpm.toDouble()

        val attackFrames = ((layer.attackMs.coerceAtLeast(1f) / 1000f) * sr).roundToInt().coerceAtLeast(1)
        val decayFrames = ((layer.decayMs.coerceAtLeast(1f) / 1000f) * sr).roundToInt().coerceAtLeast(1)
        val releaseFrames = ((layer.releaseMs.coerceAtLeast(5f) / 1000f) * sr).roundToInt().coerceAtLeast(1)
        val sustain = layer.sustainLevel.coerceIn(0f, 1f)

        // Prepare Acidized / Tempo-synced audio sample if in AUDIO mode
        val preparedAudio: DecodedAudio? = prepareAudioSample(layer, safeBpm, sampleAudio)

        val twoPi = 2.0 * PI

        val expandedNotes = MidiEventScheduler.expandNotesForLayer(layer, safeBpm)
        for (note in expandedNotes) {
            val startSec = note.startBeat.coerceAtLeast(0f) * secPerBeat
            val durSec = note.durationBeats.coerceAtLeast(0.05f) * secPerBeat
            val startFrame = (startSec * sr).roundToInt()
            if (startFrame >= totalFrames) continue

            val noteOnFrames = (durSec * sr).roundToInt().coerceAtLeast(1)
            val totalNoteFrames = noteOnFrames + releaseFrames
            val endFrame = (startFrame + totalNoteFrames).coerceAtMost(totalFrames)
            val vel = note.velocity.coerceIn(0.05f, 1.0f)
            val midi = note.midiNote.coerceIn(0, 127)
            val freq = 440.0 * 2.0.pow((midi - 69) / 12.0)

            // Resolve SoundFont sample per note channel/program (Ch 10 -> 128 Standard Kit, GM 0..127 -> preset)
            val effectiveSfPreset = SoundFontParser.resolvePresetForNote(
                uri = layer.soundFontUri,
                layerPresetIndex = layer.soundFontPresetIndex,
                layerChannel = layer.midiChannel,
                noteChannel = note.channel,
                noteProgramNumber = note.programNumber
            )
            val sfSample = if (layer.samplerMode == SamplerMode.SOUNDFONT && soundFontBank != null) {
                soundFontBank.resolveSampleForNote(
                    presetIndex = effectiveSfPreset,
                    midiNote = midi,
                    velocity = (vel * 127f).roundToInt().coerceIn(0, 127)
                )
            } else {
                null
            }

            // Slight stereo pan placement across note pitch for width
            val pan = if (ch == 2) ((midi - 60) / 48f).coerceIn(-0.4f, 0.4f) else 0f
            val gainL = if (ch == 2) (1f - pan * 0.35f) else 1f
            val gainR = if (ch == 2) (1f + pan * 0.35f) else 1f

            var phase = 0.0
            val phaseInc = freq / sr.toDouble()
            var noiseSeed = (midi * 73856093) xor (startFrame * 19349663) xor 0x5A17

            val audioPitchRatio = if (preparedAudio != null) {
                2.0.pow((midi - layer.sampleRootNote) / 12.0) * (preparedAudio.sampleRate.toDouble() / sr.toDouble())
            } else 1.0
            var audioPos = 0.0

            val sfStep = if (sfSample != null) {
                sfSample.pitchFactor.toDouble() * (sfSample.sampleRate.toDouble() / sr.toDouble())
            } else 1.0
            var sfPos = 0.0

            for (frame in startFrame until endFrame) {
                val localFrame = frame - startFrame

                // ADSR envelope
                val env: Float = if (localFrame < noteOnFrames) {
                    when {
                        localFrame < attackFrames -> localFrame.toFloat() / attackFrames.toFloat()
                        localFrame < attackFrames + decayFrames -> {
                            val dFrac = (localFrame - attackFrames).toFloat() / decayFrames.toFloat()
                            1f - (1f - sustain) * dFrac
                        }
                        else -> sustain
                    }
                } else {
                    val relFrame = localFrame - noteOnFrames
                    val sustainAtRelease = when {
                        noteOnFrames < attackFrames -> noteOnFrames.toFloat() / attackFrames.toFloat()
                        noteOnFrames < attackFrames + decayFrames -> {
                            val dFrac = (noteOnFrames - attackFrames).toFloat() / decayFrames.toFloat()
                            1f - (1f - sustain) * dFrac
                        }
                        else -> sustain
                    }
                    (sustainAtRelease * (1f - relFrame.toFloat() / releaseFrames.toFloat())).coerceAtLeast(0f)
                }

                var sampleL = 0f
                var sampleR = 0f

                when (layer.samplerMode) {
                    SamplerMode.OSCILLATOR -> {
                        val wave = when (layer.oscWaveform) {
                            0 -> (2.0 * phase - 1.0).toFloat() // Sawtooth
                            1 -> if (phase < 0.5) 1f else -1f // Square
                            2 -> (1.0 - 4.0 * abs(phase - 0.5)).toFloat() // Triangle
                            3 -> sin(twoPi * phase).toFloat() // Sine
                            else -> {
                                noiseSeed = noiseSeed * 1664525 + 1013904223
                                (((noiseSeed ushr 16) and 0xFFFF) / 32768f) - 1f
                            }
                        }
                        phase = (phase + phaseInc) % 1.0
                        sampleL = wave * 0.45f
                        sampleR = sampleL
                    }

                    SamplerMode.AUDIO -> {
                        if (preparedAudio != null) {
                            val sCh = preparedAudio.channelCount.coerceIn(1, 2)
                            val totalSrcFrames = preparedAudio.pcm.size / sCh
                            if (totalSrcFrames > 1) {
                                val loopAllowed = layer.sampleIsAcidized && layer.sampleLoopStretch
                                if (loopAllowed || audioPos < totalSrcFrames - 1) {
                                    val wrappedPos = if (loopAllowed) audioPos % totalSrcFrames else audioPos
                                    val idx0 = floor(wrappedPos).toInt().coerceIn(0, totalSrcFrames - 1)
                                    val idx1 = if (loopAllowed) (idx0 + 1) % totalSrcFrames else (idx0 + 1).coerceAtMost(totalSrcFrames - 1)
                                    val frac = (wrappedPos - floor(wrappedPos)).toFloat()

                                    if (sCh == 1) {
                                        val s0 = preparedAudio.pcm[idx0] / 32768f
                                        val s1 = preparedAudio.pcm[idx1] / 32768f
                                        val v = s0 + (s1 - s0) * frac
                                        sampleL = v
                                        sampleR = v
                                    } else {
                                        val l0 = preparedAudio.pcm[idx0 * 2] / 32768f
                                        val r0 = preparedAudio.pcm[idx0 * 2 + 1] / 32768f
                                        val l1 = preparedAudio.pcm[idx1 * 2] / 32768f
                                        val r1 = preparedAudio.pcm[idx1 * 2 + 1] / 32768f
                                        sampleL = l0 + (l1 - l0) * frac
                                        sampleR = r0 + (r1 - r0) * frac
                                    }
                                    audioPos += audioPitchRatio
                                }
                            }
                        }
                    }

                    SamplerMode.SOUNDFONT -> {
                        if (sfSample != null && sfSample.pcm.size > 1) {
                            val sSize = sfSample.pcm.size
                            if (sfSample.loopEnabled && sfPos >= sfSample.endLoop) {
                                val loopLen = (sfSample.endLoop - sfSample.startLoop).coerceAtLeast(1)
                                sfPos = sfSample.startLoop + ((sfPos - sfSample.startLoop) % loopLen)
                            }
                            if (sfPos < sSize - 1) {
                                val i0 = floor(sfPos).toInt().coerceIn(0, sSize - 1)
                                val i1 = if (sfSample.loopEnabled && i0 + 1 >= sfSample.endLoop) {
                                    sfSample.startLoop
                                } else {
                                    (i0 + 1).coerceAtMost(sSize - 1)
                                }
                                val frac = (sfPos - floor(sfPos)).toFloat()
                                val s0 = sfSample.pcm[i0] / 32768f
                                val s1 = sfSample.pcm[i1] / 32768f
                                val valSample = s0 + (s1 - s0) * frac
                                sampleL = valSample
                                sampleR = valSample
                                sfPos += sfStep
                            }
                        } else {
                            // Built-in SoundFont preset synthesis
                            val tSec = localFrame.toDouble() / sr.toDouble()
                            val builtInSample = synthesizeBuiltInSoundFont(
                                presetUri = layer.soundFontUri,
                                phase = phase,
                                tSec = tSec,
                                velocity = vel
                            )
                            phase = (phase + phaseInc) % 1.0
                            sampleL = builtInSample
                            sampleR = builtInSample
                        }
                    }

                    SamplerMode.MCHASDRAW -> {
                        // Handled cleanly via MchaSDrawEngine.synthesizeOffline above
                    }

                    SamplerMode.DRUMPAD -> {
                        // Handled cleanly via DrumPadEngine.synthesizeOffline above
                    }
                }

                val amp = env * vel * effectiveVolume(layer).coerceIn(0f, 2f)
                val outIdx = frame * ch
                mix[outIdx] += sampleL * amp * gainL
                if (ch == 2) {
                    mix[outIdx + 1] += sampleR * amp * gainR
                }
            }
        }

        // Convert to 16-bit PCM with gentle soft limiting to avoid digital clipping on chords
        val out = ShortArray(mix.size)
        for (i in mix.indices) {
            val v = mix[i]
            val limited = if (abs(v) > 0.85f) tanh(v.toDouble()).toFloat() else v
            out[i] = (limited * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    internal fun prepareAudioSample(
        layer: MidiNoteLayer,
        safeBpm: Float,
        sampleAudio: DecodedAudio?
    ): DecodedAudio? {
        if (layer.samplerMode != SamplerMode.AUDIO || sampleAudio == null || sampleAudio.pcm.isEmpty()) {
            return null
        }
        if (layer.sampleIsAcidized && layer.sampleAcidBpm > 0f && layer.sampleLoopStretch) {
            val ratio = safeBpm / layer.sampleAcidBpm
            if (abs(ratio - 1f) >= 0.005f) {
                val cacheKey = "${layer.sampleUri}_${safeBpm}_${layer.sampleAcidBpm}"
                return stretchedCache[cacheKey] ?: AudioTimeStretcher.timeStretch(
                    pcm = sampleAudio.pcm,
                    channelCount = sampleAudio.channelCount,
                    sampleRate = sampleAudio.sampleRate.toFloat(),
                    tempoRatio = ratio
                ).let { stretched ->
                    val dec = DecodedAudio(stretched, sampleAudio.sampleRate, sampleAudio.channelCount)
                    if (layer.sampleUri.isNotBlank()) {
                        if (stretchedCache.size > 16) stretchedCache.clear()
                        stretchedCache[cacheKey] = dec
                    }
                    dec
                }
            }
        }
        return sampleAudio
    }

    internal fun synthesizeBuiltInSoundFont(
        presetUri: String,
        phase: Double,
        tSec: Double,
        velocity: Float
    ): Float {
        val twoPi = 2.0 * PI
        return when {
            presetUri.contains("epiano") -> {
                // Electric Rhodes: warm fundamental + bell tine attack + subtle tremolo
                val tineDecay = kotlin.math.exp(-tSec * 14.0)
                val bodyDecay = kotlin.math.exp(-tSec * 2.2)
                val tremolo = 0.88 + 0.12 * sin(twoPi * 4.5 * tSec)
                val body = sin(twoPi * phase) + 0.25 * sin(twoPi * phase * 2.0)
                val tine = 0.35 * velocity * tineDecay * sin(twoPi * phase * 7.0)
                ((body * bodyDecay * 0.45 + tine) * tremolo).toFloat()
            }
            presetUri.contains("bass") -> {
                // Synth Sub Bass: punchy fundamental + warm 2nd & 3rd harmonics
                val filterDecay = kotlin.math.exp(-tSec * 6.5)
                val h1 = sin(twoPi * phase)
                val h2 = 0.42 * filterDecay * sin(twoPi * phase * 2.0)
                val h3 = 0.22 * filterDecay * sin(twoPi * phase * 3.0)
                ((h1 + h2 + h3) * 0.42).toFloat()
            }
            else -> {
                // Grand Piano: acoustic harmonic decay profile
                val bright = velocity.toDouble()
                val d1 = kotlin.math.exp(-tSec * 1.8)
                val d2 = kotlin.math.exp(-tSec * 3.2)
                val d3 = kotlin.math.exp(-tSec * 5.0)
                val d4 = kotlin.math.exp(-tSec * 7.5)
                val s = sin(twoPi * phase) * d1 +
                    0.45 * bright * sin(twoPi * phase * 2.0) * d2 +
                    0.22 * bright * sin(twoPi * phase * 3.0) * d3 +
                    0.12 * bright * sin(twoPi * phase * 4.0) * d4
                (s * 0.36).toFloat()
            }
        }
    }
}
