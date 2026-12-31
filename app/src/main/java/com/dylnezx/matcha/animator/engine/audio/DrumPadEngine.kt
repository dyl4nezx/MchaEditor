package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.effectiveVolume
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * The 3 CC0 drum kits sourced from https://github.com/Boochi44/free-drum-samples.
 */
enum class DrumPadKit(val label: String, val subtitle: String) {
    HARD_TRAP("Hard Trap", "01 · Metro / Drill"),
    BOUNCE("Bounce", "02 · West Coast"),
    SOULFUL_VINTAGE("Soulful Vintage", "03 · Boom-Bap Lo-Fi");

    companion object {
        fun fromId(id: String): DrumPadKit {
            entries.firstOrNull { it.name.equals(id, ignoreCase = true) }?.let { return it }
            // Graceful migration for projects saved before the Boochi44 sample kit update
            return when (id.uppercase()) {
                "TRAP", "TR808", "HARD-TRAP", "01-HARD-TRAP" -> HARD_TRAP
                "ACOUSTIC", "02-BOUNCE" -> BOUNCE
                "LOFI", "LO-FI", "VINTAGE", "SOULFUL-VINTAGE", "03-SOULFUL-VINTAGE" -> SOULFUL_VINTAGE
                else -> HARD_TRAP
            }
        }
    }
}

data class DrumPadSpec(
    val index: Int,
    val name: String,
    val shortName: String,
    val midiNote: Int,
    val noteLabel: String,
    val chokeGroup: Int = 0 // 1 = hi-hat choke group (closed chokes open)
)

data class DrumPadParams(
    val kit: DrumPadKit = DrumPadKit.HARD_TRAP,
    val pitch: Float = 0.5f,     // 0..1 -> -12..+12 semitones
    val decay: Float = 0.85f,    // 0..1 -> tighten tail below ~0.92, full natural WAV above
    val tone: Float = 0.95f,     // 0..1 -> 1-pole LP tone filter (1.0 = transparent)
    val drive: Float = 0.0f,     // 0..1 -> analog saturation
    val volume: Float = 0.85f,   // 0..1 -> master level
    val padGains: FloatArray = FloatArray(DrumPadEngine.PAD_COUNT) { 0.85f },
    val padPitches: FloatArray = FloatArray(DrumPadEngine.PAD_COUNT) { 0.5f },
    val padMutes: BooleanArray = BooleanArray(DrumPadEngine.PAD_COUNT) { false },
    val padSamples: IntArray = IntArray(DrumPadEngine.PAD_COUNT) { 0 }
) {
    val globalSemis: Float get() = (pitch.coerceIn(0f, 1f) - 0.5f) * 24f

    fun padGain(padIdx: Int): Float = padGains.getOrElse(padIdx) { 0.85f }.coerceIn(0f, 1.5f)
    fun padSemis(padIdx: Int): Float = (padPitches.getOrElse(padIdx) { 0.5f }.coerceIn(0f, 1f) - 0.5f) * 24f
    fun isPadMuted(padIdx: Int): Boolean = padMutes.getOrElse(padIdx) { false }
    fun padSampleIndex(padIdx: Int): Int = padSamples.getOrElse(padIdx) { 0 }.coerceAtLeast(0)

    companion object {
        fun fromLayer(layer: MidiNoteLayer): DrumPadParams {
            val gains = FloatArray(DrumPadEngine.PAD_COUNT) { i ->
                layer.drumPadGains.getOrElse(i) { 0.85f }.coerceIn(0f, 1f)
            }
            val pitches = FloatArray(DrumPadEngine.PAD_COUNT) { i ->
                layer.drumPadPitches.getOrElse(i) { 0.5f }.coerceIn(0f, 1f)
            }
            val mutes = BooleanArray(DrumPadEngine.PAD_COUNT) { i ->
                layer.drumPadMutes.getOrElse(i) { false }
            }
            val samples = IntArray(DrumPadEngine.PAD_COUNT) { i ->
                layer.drumPadSamples.getOrElse(i) { 0 }.coerceAtLeast(0)
            }
            return DrumPadParams(
                kit = DrumPadKit.fromId(layer.drumKit),
                pitch = layer.drumPitch.coerceIn(0f, 1f),
                decay = layer.drumDecay.coerceIn(0f, 1f),
                tone = layer.drumTone.coerceIn(0f, 1f),
                drive = layer.drumDrive.coerceIn(0f, 1f),
                volume = layer.drumVolume.coerceIn(0f, 1f),
                padGains = gains,
                padPitches = pitches,
                padMutes = mutes,
                padSamples = samples
            )
        }
    }
}

/**
 * Per-voice sample playback state for the bundled Boochi44/free-drum-samples WAV kits.
 * Supports fractional resampling (44.1kHz & 22.05kHz), pitch shifting, decay shaping,
 * tone low-pass filtering, soft saturation drive, and tight hi-hat choking.
 */
class DrumPadVoiceState {
    var padIndex: Int = 0
    var chokeGroup: Int = 0
    var elapsedFrames: Long = 0L
    private var sampleData: DrumSampleData? = null
    private var samplePos: Double = 0.0
    private var rateRatio: Double = 1.0
    private var lastSampleRate: Int = 0
    private var lpState: Float = 0f
    private var chokeFactor: Float = 1f
    private var isChoked: Boolean = false
    private var pitchRatio: Double = 1.0
    private var gainScale: Float = 1f

    fun reset(midiNote: Int, params: DrumPadParams, @Suppress("UNUSED_PARAMETER") seed: Int = 0) {
        val (resolvedPad, noteSemiOffset) = DrumPadEngine.resolvePadAndOffset(midiNote)
        padIndex = resolvedPad
        chokeGroup = DrumPadEngine.PADS[resolvedPad].chokeGroup
        elapsedFrames = 0L
        samplePos = 0.0
        lastSampleRate = 0
        lpState = 0f
        chokeFactor = 1f
        isChoked = false
        val totalSemis = (params.globalSemis + params.padSemis(resolvedPad) + noteSemiOffset).toDouble()
        pitchRatio = 2.0.pow(totalSemis / 12.0).coerceIn(0.25, 4.0)
        gainScale = if (params.isPadMuted(resolvedPad)) 0f else params.padGain(resolvedPad)
        sampleData = DrumPadSampleBank.getSample(
            kit = params.kit,
            padIndex = resolvedPad,
            sampleIndex = params.padSampleIndex(resolvedPad)
        )
    }

    fun triggerChoke() {
        isChoked = true
    }

    fun fastForward(frames: Long) {
        val f = frames.coerceAtLeast(0L)
        elapsedFrames += f
        val data = sampleData ?: return
        val effectiveRate = if (lastSampleRate > 0) rateRatio else (data.sampleRate.toDouble() / 44100.0) * pitchRatio
        samplePos += f.toDouble() * effectiveRate
    }

    fun renderSample(sampleRate: Int, params: DrumPadParams): Float {
        val data = sampleData ?: run {
            elapsedFrames++
            return 0f
        }
        val buf = data.samples
        if (gainScale <= 0.001f || chokeFactor <= 0.0005f || samplePos >= buf.size - 1) {
            elapsedFrames++
            return 0f
        }

        val sr = sampleRate.coerceAtLeast(8000)
        if (sr != lastSampleRate) {
            lastSampleRate = sr
            rateRatio = (data.sampleRate.toDouble() / sr.toDouble()) * pitchRatio
        }

        val idx0 = samplePos.toInt()
        val frac = (samplePos - idx0).toFloat()
        val s0 = buf[idx0]
        val s1 = if (idx0 + 1 < buf.size) buf[idx0 + 1] else 0f
        val raw = s0 + (s1 - s0) * frac

        samplePos += rateRatio

        // Optional decay shaping (0.92+ preserves full natural one-shot length)
        val decayParam = params.decay.coerceIn(0f, 1f)
        val decayEnv = if (decayParam < 0.92f) {
            val t = elapsedFrames.toDouble() / sr.toDouble()
            // Map 0.0 -> tight ~35ms decay, 0.5 -> punchy gentle tail, 0.91 -> near-full
            val rate = ((0.92f - decayParam) / 0.92f).toDouble().pow(2.0) * 28.0
            exp(-t * rate).toFloat()
        } else {
            1f
        }

        if (isChoked) {
            chokeFactor *= 0.965f // ~6ms tight hi-hat choke fade
        }

        // Gentle 1-pole low-pass tone filter (1.0 = transparent / bypass)
        val tone = params.tone.coerceIn(0.05f, 1f)
        val filtered = if (tone < 0.98f) {
            val lpCoeff = (0.04f + tone.pow(1.6f) * 0.94f).coerceIn(0.04f, 0.99f)
            lpState += (raw - lpState) * lpCoeff
            lpState
        } else {
            lpState = raw
            raw
        }

        // Optional analog drive / soft saturation
        val drive = params.drive.coerceIn(0f, 1f)
        val driven = if (drive > 0.02f) {
            val driveGain = 1f + drive * 2.4f
            tanh((filtered * driveGain).toDouble()).toFloat()
        } else {
            filtered
        }

        elapsedFrames++
        return driven * decayEnv * gainScale * params.volume * chokeFactor
    }
}

object DrumPadEngine {
    const val PAD_COUNT = 8

    val PADS: List<DrumPadSpec> = listOf(
        DrumPadSpec(0, "Kick", "KICK", 36, "C2"),
        DrumPadSpec(1, "Snare", "SNARE", 38, "D2"),
        DrumPadSpec(2, "Clap", "CLAP", 39, "D#2"),
        DrumPadSpec(3, "Closed HH", "CHH", 42, "F#2", chokeGroup = 1),
        DrumPadSpec(4, "Open HH", "OHH", 46, "A#2", chokeGroup = 1),
        DrumPadSpec(5, "808 Bass", "808", 45, "A2"),
        DrumPadSpec(6, "FX Cymbal", "FX CYM", 49, "C#3"),
        DrumPadSpec(7, "Perc", "PERC", 37, "C#2")
    )

    fun resolvePadAndOffset(midiNote: Int): Pair<Int, Int> = when (midiNote) {
        35, 36 -> 0 to 0 // Acoustic / Electric Kick
        38, 40 -> 1 to 0 // Acoustic / Electric Snare
        39 -> 2 to 0     // Hand Clap
        42, 44 -> 3 to 0 // Closed / Pedal Hi-Hat
        46 -> 4 to 0     // Open Hi-Hat
        41 -> 5 to -4    // Low Floor Tom -> 808 / Tom
        43 -> 5 to -2    // High Floor Tom
        45 -> 5 to 0     // Low Tom / 808 root
        47 -> 5 to 2     // Low-Mid Tom
        48 -> 5 to 4     // Hi-Mid Tom
        50 -> 5 to 6     // High Tom
        49, 51, 52, 53, 55, 57, 59 -> 6 to 0 // Crashes, Rides, Splash, China -> FX Cymbal
        37, 54, 56, 58, in 60..81 -> 7 to 0  // Rim, Tambourine, Cowbell, Bongos, Congas, Maracas, Claves, Triangle -> Perc
        else -> {
            val idx = ((midiNote % PAD_COUNT) + PAD_COUNT) % PAD_COUNT
            idx to 0
        }
    }

    fun synthesizeOneShot(
        kit: DrumPadKit,
        padIndex: Int,
        params: DrumPadParams,
        velocity: Float = 0.92f,
        sampleRate: Int = 44100,
        durationMs: Long = 0L,
        context: Context? = null
    ): ShortArray {
        if (context != null) {
            DrumPadSampleBank.init(context)
        }
        val sr = sampleRate.coerceAtLeast(8000)
        val safePad = padIndex.coerceIn(0, PAD_COUNT - 1)
        val spec = PADS[safePad]
        val effectiveParams = params.copy(kit = kit)
        val sampleData = DrumPadSampleBank.getSample(
            kit = kit,
            padIndex = safePad,
            sampleIndex = effectiveParams.padSampleIndex(safePad)
        )
        val totalFrames = if (durationMs > 0L) {
            ((durationMs * sr.toLong()) / 1000L).toInt().coerceAtLeast(256)
        } else {
            val semis = (effectiveParams.globalSemis + effectiveParams.padSemis(safePad)).toDouble()
            val pRatio = 2.0.pow(semis / 12.0).coerceIn(0.25, 4.0)
            val naturalFrames = if (sampleData != null) {
                ((sampleData.samples.size.toDouble() * sr.toDouble()) / (sampleData.sampleRate.toDouble() * pRatio))
                    .roundToInt()
            } else {
                sr / 2
            }
            naturalFrames.coerceIn(256, sr * 4)
        }
        val voice = DrumPadVoiceState()
        voice.reset(spec.midiNote, effectiveParams)
        val vel = velocity.coerceIn(0.1f, 1f)
        val out = ShortArray(totalFrames)
        for (i in 0 until totalFrames) {
            val s = voice.renderSample(sr, effectiveParams) * vel
            val limited = if (abs(s) > 0.88f) tanh(s.toDouble()).toFloat() else s
            out[i] = (limited * 32767f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return out
    }

    fun playAudition(pcmMono: ShortArray, sampleRate: Int = 44100) {
        if (pcmMono.isEmpty()) return
        Thread {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcmMono.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcmMono, 0, pcmMono.size)
                track.play()
                val sleepMs = ((pcmMono.size * 1000L) / sampleRate).coerceIn(100L, 4000L) + 40L
                Thread.sleep(sleepMs)
                track.stop()
                track.release()
            } catch (_: Throwable) {
                // Safe no-op in headless/JVM test environments
            }
        }.start()
    }

    fun synthesizeOffline(
        layer: MidiNoteLayer,
        projectBpm: Float,
        sampleRate: Int = 44100,
        channelCount: Int = 2,
        context: Context? = null
    ): ShortArray {
        if (context != null) {
            DrumPadSampleBank.init(context)
        }
        val ch = channelCount.coerceIn(1, 2)
        val sr = sampleRate.coerceAtLeast(8000)
        val safeBpm = projectBpm.coerceIn(20f, 350f)
        val totalFrames = ((layer.durationMs * sr.toLong()) / 1000L).toInt().coerceAtLeast(0)
        if (totalFrames == 0 || layer.notes.isEmpty()) {
            return ShortArray(totalFrames * ch)
        }

        val params = DrumPadParams.fromLayer(layer)
        val layerGain = effectiveVolume(layer).coerceIn(0f, 2f)
        val secPerBeat = 60.0 / safeBpm.toDouble()
        val maxTailFrames = (sr * 3.8).roundToInt()

        val mix = FloatArray(totalFrames * ch)
        val expanded = MidiEventScheduler.expandNotesForLayer(layer, safeBpm)
            .sortedBy { it.startBeat }

        val starts = expanded.map { (it.startBeat.coerceAtLeast(0f) * secPerBeat * sr).roundToInt() }
        for (i in expanded.indices) {
            val sFrame = starts[i]
            if (sFrame >= totalFrames) continue
            val note = expanded[i]
            val (padIdx, _) = resolvePadAndOffset(note.midiNote)
            val chokeGroup = PADS[padIdx].chokeGroup
            var chokeFrame = (sFrame + maxTailFrames).coerceAtMost(totalFrames)
            if (chokeGroup == 1 && padIdx == 4) { // Open HH choked by next Closed HH
                for (j in i + 1 until expanded.size) {
                    val nextPad = resolvePadAndOffset(expanded[j].midiNote).first
                    if (nextPad == 3 && starts[j] > sFrame) {
                        chokeFrame = (starts[j] + (sr * 0.008).roundToInt()).coerceAtMost(chokeFrame)
                        break
                    }
                }
            }

            val voice = DrumPadVoiceState()
            voice.reset(note.midiNote, params)
            val vel = note.velocity.coerceIn(0.05f, 1.0f)

            // Subtle stereo placement for hats/fx/perc
            val pan = if (ch == 2) when (padIdx) {
                3 -> -0.25f
                4 -> -0.28f
                6 -> 0.32f
                7 -> -0.18f
                else -> 0f
            } else 0f
            val gainL = if (ch == 2) (1f - pan * 0.45f) else 1f
            val gainR = if (ch == 2) (1f + pan * 0.45f) else 1f

            val endFrame = chokeFrame.coerceAtMost(totalFrames)
            val chokeTriggerFrame = (endFrame - (sr * 0.008).roundToInt()).coerceAtLeast(sFrame)
            for (f in sFrame until endFrame) {
                if (chokeGroup == 1 && padIdx == 4 && f >= chokeTriggerFrame && endFrame < (sFrame + maxTailFrames)) {
                    voice.triggerChoke()
                }
                val s = voice.renderSample(sr, params) * vel * layerGain
                val idx = f * ch
                mix[idx] += s * gainL
                if (ch == 2) {
                    mix[idx + 1] += s * gainR
                }
            }
        }

        val out = ShortArray(mix.size)
        for (i in mix.indices) {
            val v = mix[i]
            val limited = if (abs(v) > 0.88f) tanh(v.toDouble()).toFloat() else v
            out[i] = (limited * 32767f).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return out
    }
}
