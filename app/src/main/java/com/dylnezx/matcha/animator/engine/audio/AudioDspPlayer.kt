package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.Log
import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.PitchCorrectionRegion
import com.dylnezx.matcha.animator.data.model.SamplerMode
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import kotlin.math.abs
import kotlin.math.roundToInt

data class CarrierSourceRef(
    val layerId: String,
    val uri: String,
    val startTimeMs: Long = 0L,
    val volume: Float = 1f
)

class AudioDspPlayer(private val context: Context) {
    companion object {
        private const val MIDI_SAMPLE_RATE = 44100
        private const val MIDI_CHANNELS = 2
        private const val MIDI_BLOCK_FRAMES = MidiRealtimeEngine.DEFAULT_BLOCK_FRAMES
        private const val MIDI_RING_CAPACITY_SAMPLES = MIDI_BLOCK_FRAMES * MIDI_CHANNELS * 12
        private const val UI_POSITION_THROTTLE_NS = 25_000_000L // ~40 Hz max UI updates
        private const val PREFILL_TARGET_MS = 200L
        private const val MAX_PROCESSED_CACHE_ENTRIES = 3

        internal fun computeTimelinePositionFromTimestamp(
            framePosition: Long,
            timestampNanoTime: Long,
            nowNanoTime: Long,
            sampleRate: Int,
            startOffsetMs: Long,
            layerStartTimeMs: Long
        ): Long? {
            if (framePosition <= 0L || sampleRate <= 0) return null
            val elapsedNs = (nowNanoTime - timestampNanoTime).coerceIn(0L, 120_000_000L)
            val extrapolatedFrames = framePosition + (elapsedNs * sampleRate) / 1_000_000_000L
            val audioMs = startOffsetMs + (extrapolatedFrames * 1000L) / sampleRate
            return layerStartTimeMs + audioMs
        }

        internal fun reconcileClockWithMaster(
            wallNextMs: Long,
            masterAudioMs: Long?,
            thresholdMs: Long = 40L
        ): Long {
            if (masterAudioMs == null) return wallNextMs
            val drift = abs(masterAudioMs - wallNextMs)
            return if (drift > thresholdMs) {
                masterAudioMs
            } else {
                // Smoothly lock to hardware DAC timeline when within threshold
                masterAudioMs
            }
        }
    }

    internal data class DspProcessKey(
        val uri: String,
        val effects: List<EffectModel>,
        val volumeMilli: Int,
        val stretchMilli: Int,
        val pitchMilli: Int,
        val panMilli: Int,
        val relevantCarriers: Map<String, CarrierSourceRef>,
        val layerStartTimeMs: Long,
        val bpmMilli: Int,
        val pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        val pitchCorrectionMethod: String = "PSOLA",
        val loopCycleMs: Long = 0L
    ) {
        companion object {
            fun create(
                uri: String,
                effects: List<EffectModel>,
                volume: Float,
                tempoStretchRatio: Float,
                pitchSemitones: Float = 0f,
                pan: Float = 0f,
                carrierSources: Map<String, CarrierSourceRef>,
                layerStartTimeMs: Long,
                projectBpm: Float,
                pitchRegions: List<PitchCorrectionRegion> = emptyList(),
                pitchCorrectionMethod: String = "PSOLA",
                loopCycleMs: Long = 0L
            ): DspProcessKey {
                val neededIds = effects
                    .filter { it.type == "Vocoder" || it.type == "BandVocoder" }
                    .mapNotNull { it.stringParams["CarrierLayerId"]?.takeIf { id -> id.isNotBlank() } }
                    .toSet()
                val relevant = if (neededIds.isEmpty()) {
                    emptyMap()
                } else {
                    carrierSources.filterKeys { it in neededIds }
                }
                return DspProcessKey(
                    uri = uri,
                    effects = effects,
                    volumeMilli = (volume * 1000f).roundToInt(),
                    stretchMilli = (tempoStretchRatio * 1000f).roundToInt(),
                    pitchMilli = (pitchSemitones * 100f).roundToInt(),
                    panMilli = (pan * 1000f).roundToInt(),
                    relevantCarriers = relevant,
                    layerStartTimeMs = layerStartTimeMs,
                    bpmMilli = (projectBpm * 100f).roundToInt(),
                    pitchRegions = pitchRegions,
                    pitchCorrectionMethod = pitchCorrectionMethod,
                    loopCycleMs = loopCycleMs
                )
            }
        }
    }

    private sealed class PreparedPlayback {
        abstract val token: Long
        abstract val track: AudioTrack
        abstract val startOffsetMs: Long
        abstract val layerStartTimeMs: Long

        class Pcm(
            override val token: Long,
            override val track: AudioTrack,
            val pcm: ShortArray,
            val nextSampleIndex: Int,
            override val startOffsetMs: Long,
            override val layerStartTimeMs: Long,
            val sampleRate: Int,
            val channelCount: Int,
            val loopEnabled: Boolean = false,
            val initialWrittenSamples: Int = 0
        ) : PreparedPlayback()

        class Midi(
            override val token: Long,
            override val track: AudioTrack,
            val initialDurationFrames: Long,
            override val startOffsetMs: Long,
            override val layerStartTimeMs: Long,
            val producerDone: AtomicBoolean,
            val prefilledSamples: Int
        ) : PreparedPlayback()
    }

    private var unstretchedRawPcm: ShortArray? = null
    private var rawPcm: ShortArray? = null
    private var processedPcm: ShortArray? = null
    private var actualSampleRate: Int = 44100
    private var actualChannelCount: Int = 2
    private var currentUri: String? = null
    private var audioTrack: AudioTrack? = null
    private var playbackJob: Job? = null
    private var midiPrepJob: Job? = null
    private var updateEffectsJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val cacheLock = Any()
    private val processedPcmCache = LinkedHashMap<DspProcessKey, ShortArray>(4, 0.75f, true)

    @Volatile
    private var preparedPlayback: PreparedPlayback? = null

    @Volatile
    private var activeStartOffsetMs: Long = 0L

    @Volatile
    private var activeTimelineOffsetMs: Long = 0L

    @Volatile
    private var activeLayerStartTimeMs: Long = 0L

    private val audioTimestamp = AudioTimestamp()

    // Real-time block-based MIDI playback engine & ring buffer
    private val midiEngine = MidiRealtimeEngine(
        sampleRate = MIDI_SAMPLE_RATE,
        channels = MIDI_CHANNELS,
        blockFrames = MIDI_BLOCK_FRAMES
    )
    private val midiRingBuffer = AudioRingBuffer(MIDI_RING_CAPACITY_SAMPLES)
    private val consumerReadBuffer = ShortArray(MIDI_BLOCK_FRAMES * MIDI_CHANNELS)
    @Volatile
    private var midiProducerThread: Thread? = null
    @Volatile
    private var midiConsumerThread: Thread? = null

    private val carrierPcmCache = mutableMapOf<String, Pair<String, DecodedAudio>>()
    private var lastDspKey: DspProcessKey? = null
    private var lastTempoStretchRatio: Float = 1f
    private var lastPitchSemitones: Float = 0f
    private var lastPitchRegions: List<PitchCorrectionRegion> = emptyList()
    private var lastPitchCorrectionMethod: String = "PSOLA"
    private var lastLoopCycleMs: Long = 0L

    // Fast-path MIDI state tracking (zero allocations when unchanged across frames)
    @Volatile
    private var lastMidiLayerRef: MidiNoteLayer? = null
    @Volatile
    private var lastMidiLayerSnapshot: MidiNoteLayer? = null
    @Volatile
    private var lastMidiBpm: Float = Float.NaN
    @Volatile
    private var lastMidiCarriersRef: Map<String, CarrierSourceRef>? = null
    @Volatile
    private var lastMidiCarriersSnapshot: Map<String, CarrierSourceRef>? = null
    @Volatile
    private var cachedMidiSampleUri: String? = null
    @Volatile
    private var cachedMidiSample: DecodedAudio? = null
    @Volatile
    private var cachedMidiSfUri: String? = null
    @Volatile
    private var cachedMidiSfBank: SoundFontBank? = null

    private val playbackGeneration = AtomicLong(0L)
    private val isPlayingState = AtomicBoolean(false)
    private val atomicPositionMs = AtomicLong(0L)

    val isPlaying: Boolean
        get() = isPlayingState.get()

    val playbackPositionMs: Long
        get() = atomicPositionMs.get()

    private var onPlayStateChanged: ((Boolean) -> Unit)? = null
    private var onPositionUpdated: ((Long) -> Unit)? = null

    fun setListeners(
        onPlayState: (Boolean) -> Unit,
        onPosition: (Long) -> Unit
    ) {
        this.onPlayStateChanged = onPlayState
        this.onPositionUpdated = onPosition
    }

    /**
     * Queries the hardware audio DAC position via [AudioTrack.getTimestamp] and maps it back
     * to scene timeline milliseconds. Returns null if the track is not actively draining yet.
     */
    fun currentTimelinePositionMs(): Long? {
        val track = audioTrack ?: return null
        if (!isPlayingState.get()) return null
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) return null
        val sr = track.sampleRate
        if (sr <= 0) return null
        val ok = try {
            track.getTimestamp(audioTimestamp)
        } catch (_: Exception) {
            false
        }
        if (!ok) return null
        return computeTimelinePositionFromTimestamp(
            framePosition = audioTimestamp.framePosition,
            timestampNanoTime = audioTimestamp.nanoTime,
            nowNanoTime = System.nanoTime(),
            sampleRate = sr,
            startOffsetMs = activeTimelineOffsetMs,
            layerStartTimeMs = activeLayerStartTimeMs
        )
    }

    private fun resolveCarrierAudioMap(
        effects: List<EffectModel>,
        carrierSources: Map<String, CarrierSourceRef>
    ): Map<String, VocoderCarrierAudio> {
        if (carrierSources.isEmpty()) return emptyMap()
        val neededIds = effects
            .filter { it.type == "Vocoder" || it.type == "BandVocoder" }
            .mapNotNull { it.stringParams["CarrierLayerId"]?.takeIf { id -> id.isNotBlank() } }
            .distinct()
        if (neededIds.isEmpty()) return emptyMap()

        val result = mutableMapOf<String, VocoderCarrierAudio>()
        val decoder = AudioDecoder(context)
        for (id in neededIds) {
            val ref = carrierSources[id] ?: continue
            if (ref.uri.isBlank()) continue
            val cached = carrierPcmCache[id]
            val decoded = if (cached != null && cached.first == ref.uri) {
                cached.second
            } else {
                val parsedUri = Uri.parse(ref.uri)
                val d = try {
                    AcidWavParser.decodeWavUri(context, parsedUri).second
                        ?: decoder.decodeAudioToPcm(parsedUri)
                } catch (e: Exception) {
                    Log.e("AudioDspPlayer", "Failed decoding carrier audio $id", e)
                    null
                }
                if (d != null && d.pcm.isNotEmpty()) {
                    carrierPcmCache[id] = ref.uri to d
                }
                d
            }
            if (decoded != null && decoded.pcm.isNotEmpty()) {
                result[id] = VocoderCarrierAudio(
                    pcm = decoded.pcm,
                    sampleRate = decoded.sampleRate,
                    channelCount = decoded.channelCount,
                    startTimeMs = ref.startTimeMs,
                    volume = ref.volume
                )
            }
        }
        return result
    }

    private fun decodeUriPreferringWav(uriString: String): DecodedAudio? {
        val uri = Uri.parse(uriString)
        val (_, wavDecoded) = AcidWavParser.decodeWavUri(context, uri)
        val raw = if (wavDecoded != null && wavDecoded.pcm.isNotEmpty()) {
            wavDecoded
        } else {
            AudioDecoder(context).decodeAudioToPcm(uri)
        } ?: return null
        return if (raw.channelCount == 1 && raw.pcm.isNotEmpty()) {
            DecodedAudio(
                pcm = AudioTimeStretcher.ensureStereo(raw.pcm, 1),
                sampleRate = raw.sampleRate,
                channelCount = 2
            )
        } else {
            raw
        }
    }

    private fun applyStretchAndPitchIfNeeded(
        basePcm: ShortArray,
        sampleRate: Int,
        channelCount: Int,
        tempoStretchRatio: Float,
        pitchSemitones: Float,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA"
    ): ShortArray {
        val pitchCorrected = if (ManualPitchCorrectionEngine.hasEffectiveEdits(pitchRegions)) {
            ManualPitchCorrectionEngine.applyPitchCorrection(
                pcm = basePcm,
                sampleRate = sampleRate,
                channelCount = channelCount,
                regions = pitchRegions,
                method = com.dylnezx.matcha.animator.engine.audio.effects.pitch.PitchCorrectionMethod.fromId(pitchCorrectionMethod)
            )
        } else {
            basePcm
        }
        return if (abs(tempoStretchRatio - 1f) >= 0.005f || abs(pitchSemitones) >= 0.01f) {
            AudioTimeStretcher.stretchAndPitchShift(
                pcm = pitchCorrected,
                channelCount = channelCount,
                sampleRate = sampleRate.toFloat(),
                tempoRatio = tempoStretchRatio,
                pitchSemitones = pitchSemitones
            )
        } else {
            pitchCorrected
        }
    }

    private fun ensureRawPcmReady(
        uriString: String,
        tempoStretchRatio: Float,
        pitchSemitones: Float,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA",
        loopCycleMs: Long = 0L
    ): ShortArray? {
        val safeLoopCycleMs = loopCycleMs.coerceAtLeast(0L)
        if (currentUri != uriString || unstretchedRawPcm == null) {
            val decoded = decodeUriPreferringWav(uriString) ?: return null
            if (decoded.pcm.isEmpty()) return null
            synchronized(cacheLock) {
                processedPcmCache.clear()
            }
            unstretchedRawPcm = decoded.pcm
            actualSampleRate = decoded.sampleRate
            actualChannelCount = decoded.channelCount
            currentUri = uriString
            val stretched = applyStretchAndPitchIfNeeded(
                basePcm = decoded.pcm,
                sampleRate = actualSampleRate,
                channelCount = actualChannelCount,
                tempoStretchRatio = tempoStretchRatio,
                pitchSemitones = pitchSemitones,
                pitchRegions = pitchRegions,
                pitchCorrectionMethod = pitchCorrectionMethod
            )
            rawPcm = if (safeLoopCycleMs > 0L) {
                AudioLoopBuffer.fitToCycleDuration(stretched, actualChannelCount, actualSampleRate, safeLoopCycleMs)
            } else {
                stretched
            }
            lastTempoStretchRatio = tempoStretchRatio
            lastPitchSemitones = pitchSemitones
            lastPitchRegions = pitchRegions
            lastPitchCorrectionMethod = pitchCorrectionMethod
            lastLoopCycleMs = safeLoopCycleMs
        } else if (abs(lastTempoStretchRatio - tempoStretchRatio) >= 0.005f ||
            abs(lastPitchSemitones - pitchSemitones) >= 0.01f ||
            lastPitchRegions != pitchRegions ||
            lastPitchCorrectionMethod != pitchCorrectionMethod ||
            lastLoopCycleMs != safeLoopCycleMs ||
            rawPcm == null
        ) {
            val stretched = applyStretchAndPitchIfNeeded(
                basePcm = unstretchedRawPcm!!,
                sampleRate = actualSampleRate,
                channelCount = actualChannelCount,
                tempoStretchRatio = tempoStretchRatio,
                pitchSemitones = pitchSemitones,
                pitchRegions = pitchRegions,
                pitchCorrectionMethod = pitchCorrectionMethod
            )
            rawPcm = if (safeLoopCycleMs > 0L) {
                AudioLoopBuffer.fitToCycleDuration(stretched, actualChannelCount, actualSampleRate, safeLoopCycleMs)
            } else {
                stretched
            }
            lastTempoStretchRatio = tempoStretchRatio
            lastPitchSemitones = pitchSemitones
            lastPitchRegions = pitchRegions
            lastPitchCorrectionMethod = pitchCorrectionMethod
            lastLoopCycleMs = safeLoopCycleMs
        }
        return rawPcm
    }

    private fun getOrProcessPcm(
        raw: ShortArray,
        uriString: String,
        effects: List<EffectModel>,
        volume: Float,
        carrierSources: Map<String, CarrierSourceRef>,
        layerStartTimeMs: Long,
        tempoStretchRatio: Float,
        projectBpm: Float,
        pitchSemitones: Float = 0f,
        pan: Float = 0f,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA",
        loopCycleMs: Long = 0L
    ): ShortArray {
        val key = DspProcessKey.create(
            uri = uriString,
            effects = effects,
            volume = volume,
            tempoStretchRatio = tempoStretchRatio,
            pitchSemitones = pitchSemitones,
            pan = pan,
            carrierSources = carrierSources,
            layerStartTimeMs = layerStartTimeMs,
            projectBpm = projectBpm,
            pitchRegions = pitchRegions,
            pitchCorrectionMethod = pitchCorrectionMethod,
            loopCycleMs = loopCycleMs.coerceAtLeast(0L)
        )
        synchronized(cacheLock) {
            processedPcmCache[key]?.let { cached ->
                lastDspKey = key
                return cached
            }
        }

        val processed = if (effects.isEmpty() && abs(volume - 1f) < 0.001f && abs(pan) < 0.001f) {
            raw
        } else {
            val carrierMap = resolveCarrierAudioMap(effects, carrierSources)
            AudioDspProcessor.process(
                pcm = raw,
                effects = effects,
                sampleRate = actualSampleRate.toFloat(),
                volume = volume,
                channelCount = actualChannelCount,
                carrierAudioMap = carrierMap,
                layerStartTimeMs = layerStartTimeMs,
                projectBpm = projectBpm,
                pitchSemitones = 0f, // already applied in ensureRawPcmReady
                pan = pan
            )
        }

        synchronized(cacheLock) {
            processedPcmCache[key] = processed
            while (processedPcmCache.size > MAX_PROCESSED_CACHE_ENTRIES) {
                val eldestKey = processedPcmCache.entries.firstOrNull()?.key ?: break
                processedPcmCache.remove(eldestKey)
            }
            lastDspKey = key
        }
        return processed
    }

    private fun prepareMidiState(
        layer: MidiNoteLayer,
        projectBpm: Float,
        carrierSources: Map<String, CarrierSourceRef>
    ): Pair<PreparedMidiState, Map<String, VocoderCarrierAudio>> {
        val sampleAudio = if (layer.samplerMode == SamplerMode.AUDIO && layer.sampleUri.isNotBlank()) {
            if (cachedMidiSampleUri == layer.sampleUri && cachedMidiSample != null) {
                cachedMidiSample
            } else {
                MidiSynthesizer.loadSample(context, layer.sampleUri).also {
                    cachedMidiSampleUri = layer.sampleUri
                    cachedMidiSample = it
                }
            }
        } else {
            null
        }

        val sfBank = if (layer.samplerMode == SamplerMode.SOUNDFONT) {
            if (cachedMidiSfUri == layer.soundFontUri && cachedMidiSfBank != null) {
                cachedMidiSfBank
            } else {
                MidiSynthesizer.loadSoundFont(context, layer.soundFontUri).also {
                    cachedMidiSfUri = layer.soundFontUri
                    cachedMidiSfBank = it
                }
            }
        } else {
            null
        }

        if (layer.samplerMode == SamplerMode.DRUMPAD) {
            DrumPadSampleBank.preloadKit(context, DrumPadKit.fromId(layer.drumKit))
        }

        val carrierMap = resolveCarrierAudioMap(layer.effects, carrierSources)
        val state = MidiEventScheduler.prepareState(
            layer = layer,
            projectBpm = projectBpm,
            sampleRate = MIDI_SAMPLE_RATE,
            channels = MIDI_CHANNELS,
            sampleAudio = sampleAudio,
            soundFontBank = sfBank
        )
        return state to carrierMap
    }

    suspend fun prepare(
        uriString: String,
        effects: List<EffectModel>,
        volume: Float = 1f,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap(),
        layerStartTimeMs: Long = 0L,
        tempoStretchRatio: Float = 1f,
        projectBpm: Float = 120f,
        pitchSemitones: Float = 0f,
        pan: Float = 0f,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA"
    ): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val raw = ensureRawPcmReady(uriString, tempoStretchRatio, pitchSemitones, pitchRegions, pitchCorrectionMethod)
                if (raw == null) {
                    Log.e("AudioDspPlayer", "Failed to decode PCM for $uriString")
                    return@withContext false
                }
                processedPcm = getOrProcessPcm(
                    raw = raw,
                    uriString = uriString,
                    effects = effects,
                    volume = volume,
                    carrierSources = carrierSources,
                    layerStartTimeMs = layerStartTimeMs,
                    tempoStretchRatio = tempoStretchRatio,
                    projectBpm = projectBpm,
                    pitchSemitones = pitchSemitones,
                    pan = pan,
                    pitchRegions = pitchRegions,
                    pitchCorrectionMethod = pitchCorrectionMethod
                )
                true
            } catch (e: Exception) {
                Log.e("AudioDspPlayer", "Error preparing audio", e)
                false
            }
        }
    }

    /**
     * Phase 1 of two-phase playback start for PCM layers:
     * Decodes/stretches/processes (with cache lookup), creates AudioTrack, and pre-fills ~200ms
     * WITHOUT calling track.play(). Call [go] synchronously when all sources are ready.
     */
    suspend fun prepareForPlayback(
        uriString: String,
        effects: List<EffectModel>,
        startOffsetMs: Long = 0L,
        volume: Float = 1f,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap(),
        layerStartTimeMs: Long = 0L,
        tempoStretchRatio: Float = 1f,
        projectBpm: Float = 120f,
        pitchSemitones: Float = 0f,
        pan: Float = 0f,
        timelineOffsetMs: Long = startOffsetMs,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA",
        loopEnabled: Boolean = false,
        loopCycleMs: Long = 0L
    ): Boolean {
        val token = playbackGeneration.incrementAndGet()
        stopPlaybackInternal()
        isPlayingState.set(false)
        val effectiveLoopCycleMs = if (loopEnabled) loopCycleMs.coerceAtLeast(0L) else 0L

        return withContext(Dispatchers.IO) {
            try {
                if (playbackGeneration.get() != token) return@withContext false
                val raw = ensureRawPcmReady(
                    uriString = uriString,
                    tempoStretchRatio = tempoStretchRatio,
                    pitchSemitones = pitchSemitones,
                    pitchRegions = pitchRegions,
                    pitchCorrectionMethod = pitchCorrectionMethod,
                    loopCycleMs = effectiveLoopCycleMs
                ) ?: return@withContext false
                if (playbackGeneration.get() != token) return@withContext false

                val pcm = getOrProcessPcm(
                    raw = raw,
                    uriString = uriString,
                    effects = effects,
                    volume = volume,
                    carrierSources = carrierSources,
                    layerStartTimeMs = layerStartTimeMs,
                    tempoStretchRatio = tempoStretchRatio,
                    projectBpm = projectBpm,
                    pitchSemitones = pitchSemitones,
                    pan = pan,
                    pitchRegions = pitchRegions,
                    pitchCorrectionMethod = pitchCorrectionMethod,
                    loopCycleMs = effectiveLoopCycleMs
                )
                if (playbackGeneration.get() != token) return@withContext false
                processedPcm = pcm

                val safeOffsetMs = startOffsetMs.coerceAtLeast(0L)
                val safeTimelineOffsetMs = timelineOffsetMs.coerceAtLeast(0L)
                val ch = actualChannelCount.coerceAtLeast(1)
                val totalFrames = pcm.size / ch
                val startFrameRaw = (safeOffsetMs * actualSampleRate) / 1000L
                val startSampleIndex = if (loopEnabled && totalFrames > 0) {
                    ((startFrameRaw % totalFrames) * ch).toInt()
                } else {
                    (startFrameRaw * ch).toInt().coerceIn(0, pcm.size)
                }
                if (pcm.isEmpty() || (!loopEnabled && startSampleIndex >= pcm.size)) {
                    return@withContext false
                }

                val track = createAudioTrack(actualSampleRate, actualChannelCount, minBufferMs = 260)
                if (playbackGeneration.get() != token) {
                    track.release()
                    return@withContext false
                }

                val prefillTarget = ((actualSampleRate * ch * PREFILL_TARGET_MS) / 1000L).toInt()
                var writeIdx = startSampleIndex
                var prefilled = 0
                if (loopEnabled && totalFrames > 0) {
                    var remainingToPrefill = prefillTarget
                    while (remainingToPrefill > 0 && playbackGeneration.get() == token) {
                        val avail = pcm.size - writeIdx
                        val chunk = remainingToPrefill.coerceAtMost(avail)
                        val written = track.write(pcm, writeIdx, chunk, AudioTrack.WRITE_NON_BLOCKING)
                        if (written <= 0) break
                        prefilled += written
                        remainingToPrefill -= written
                        writeIdx += written
                        if (writeIdx >= pcm.size) writeIdx = 0
                        if (written < chunk) break
                    }
                } else {
                    val toPrefill = (pcm.size - startSampleIndex).coerceAtMost(prefillTarget)
                    if (toPrefill > 0) {
                        val written = track.write(pcm, startSampleIndex, toPrefill, AudioTrack.WRITE_NON_BLOCKING)
                        if (written > 0) {
                            prefilled = written
                            writeIdx = startSampleIndex + written
                        }
                    }
                }

                if (playbackGeneration.get() != token) {
                    track.release()
                    return@withContext false
                }

                activeStartOffsetMs = if (loopEnabled) safeTimelineOffsetMs else safeOffsetMs
                activeTimelineOffsetMs = safeTimelineOffsetMs
                activeLayerStartTimeMs = layerStartTimeMs
                atomicPositionMs.set(if (loopEnabled) safeTimelineOffsetMs else safeOffsetMs)
                audioTrack = track
                preparedPlayback = PreparedPlayback.Pcm(
                    token = token,
                    track = track,
                    pcm = pcm,
                    nextSampleIndex = writeIdx,
                    startOffsetMs = if (loopEnabled) safeTimelineOffsetMs else safeOffsetMs,
                    layerStartTimeMs = layerStartTimeMs,
                    sampleRate = actualSampleRate,
                    channelCount = actualChannelCount,
                    loopEnabled = loopEnabled,
                    initialWrittenSamples = prefilled
                )
                true
            } catch (e: Exception) {
                Log.e("AudioDspPlayer", "Error preparing playback", e)
                false
            }
        }
    }

    /**
     * Phase 1 of two-phase playback start for MIDI layers.
     */
    suspend fun prepareMidiForPlayback(
        layer: MidiNoteLayer,
        projectBpm: Float,
        beatsEnabled: Boolean,
        startOffsetMs: Long = 0L,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap()
    ): Boolean {
        val token = playbackGeneration.incrementAndGet()
        stopPlaybackInternal()
        isPlayingState.set(false)
        if (!beatsEnabled) return false

        lastMidiLayerRef = layer
        lastMidiLayerSnapshot = layer
        lastMidiBpm = projectBpm
        lastMidiCarriersRef = carrierSources
        lastMidiCarriersSnapshot = carrierSources

        return withContext(Dispatchers.IO) {
            try {
                if (playbackGeneration.get() != token) return@withContext false
                val (state, carrierMap) = prepareMidiState(layer, projectBpm, carrierSources)
                if (playbackGeneration.get() != token) return@withContext false
                if (state.durationFrames <= 0L || layer.notes.isEmpty()) {
                    return@withContext false
                }

                val safeOffsetMs = startOffsetMs.coerceAtLeast(0L)
                midiRingBuffer.clear()
                midiEngine.updateState(state, carrierMap)
                midiEngine.seek(safeOffsetMs)

                val producerDone = AtomicBoolean(false)
                // Synthesize up to ~185ms (8 blocks) before creating/pre-filling AudioTrack
                for (b in 0 until 8) {
                    if (playbackGeneration.get() != token) return@withContext false
                    val totalDur = midiEngine.durationFrames.takeIf { it > 0L } ?: state.durationFrames
                    val rem = totalDur - midiEngine.currentFrame.get()
                    if (rem <= 0L) {
                        producerDone.set(true)
                        break
                    }
                    val blockFrames = rem.coerceAtMost(MIDI_BLOCK_FRAMES.toLong()).toInt()
                    val block = midiEngine.processBlock(blockFrames)
                    midiRingBuffer.write(block, 0, blockFrames * MIDI_CHANNELS)
                }

                val track = createAudioTrack(MIDI_SAMPLE_RATE, MIDI_CHANNELS, minBufferMs = 260)
                if (playbackGeneration.get() != token) {
                    track.release()
                    return@withContext false
                }

                var prefilledSamples = 0
                val avail = midiRingBuffer.availableToRead()
                if (avail > 0) {
                    val tempBuf = ShortArray(avail)
                    val read = midiRingBuffer.read(tempBuf, 0, avail)
                    if (read > 0) {
                        val written = track.write(tempBuf, 0, read, AudioTrack.WRITE_NON_BLOCKING)
                        if (written > 0) {
                            prefilledSamples = written
                        }
                        if (written < read) {
                            val unconsumedOffset = written.coerceAtLeast(0)
                            midiRingBuffer.write(tempBuf, unconsumedOffset, read - unconsumedOffset)
                        }
                    }
                }

                if (playbackGeneration.get() != token) {
                    track.release()
                    return@withContext false
                }

                activeStartOffsetMs = safeOffsetMs
                activeTimelineOffsetMs = safeOffsetMs
                activeLayerStartTimeMs = layer.startTimeMs
                atomicPositionMs.set(safeOffsetMs)
                audioTrack = track
                preparedPlayback = PreparedPlayback.Midi(
                    token = token,
                    track = track,
                    initialDurationFrames = state.durationFrames,
                    startOffsetMs = safeOffsetMs,
                    layerStartTimeMs = layer.startTimeMs,
                    producerDone = producerDone,
                    prefilledSamples = prefilledSamples
                )
                true
            } catch (e: Exception) {
                Log.e("AudioDspPlayer", "Error preparing MIDI playback", e)
                false
            }
        }
    }

    /**
     * Phase 2 of two-phase start: synchronously starts the pre-filled AudioTrack and launches
     * the writer coroutine/threads.
     */
    fun go(): Boolean {
        val prep = preparedPlayback ?: return false
        preparedPlayback = null
        if (playbackGeneration.get() != prep.token) {
            try {
                prep.track.release()
            } catch (_: Exception) {
            }
            return false
        }

        isPlayingState.set(true)
        onPlayStateChanged?.invoke(true)

        return try {
            prep.track.play()
            when (prep) {
                is PreparedPlayback.Pcm -> {
                    playbackJob = scope.launch(Dispatchers.IO) {
                        try {
                            streamPreparedPcm(prep)
                        } catch (e: Exception) {
                            Log.e("AudioDspPlayer", "Prepared PCM playback error", e)
                        } finally {
                            cleanupPlaybackAfterLoop(prep.token)
                        }
                    }
                }
                is PreparedPlayback.Midi -> {
                    startRealtimeMidiThreads(
                        token = prep.token,
                        initialDurationFrames = prep.initialDurationFrames,
                        existingTrack = prep.track,
                        existingProducerDone = prep.producerDone,
                        prefilledSamples = prep.prefilledSamples
                    )
                }
            }
            true
        } catch (e: Exception) {
            Log.e("AudioDspPlayer", "go() failed", e)
            isPlayingState.set(false)
            try {
                prep.track.release()
            } catch (_: Exception) {
            }
            if (audioTrack === prep.track) audioTrack = null
            false
        }
    }

    fun updateEffects(
        effects: List<EffectModel>,
        volume: Float = 1f,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap(),
        layerStartTimeMs: Long = 0L,
        tempoStretchRatio: Float = 1f,
        projectBpm: Float = 120f,
        pitchSemitones: Float = 0f,
        pan: Float = 0f,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA"
    ) {
        val uri = currentUri ?: return
        val base = unstretchedRawPcm ?: return
        val targetKey = DspProcessKey.create(
            uri = uri,
            effects = effects,
            volume = volume,
            tempoStretchRatio = tempoStretchRatio,
            pitchSemitones = pitchSemitones,
            pan = pan,
            carrierSources = carrierSources,
            layerStartTimeMs = layerStartTimeMs,
            projectBpm = projectBpm,
            pitchRegions = pitchRegions,
            pitchCorrectionMethod = pitchCorrectionMethod,
            loopCycleMs = lastLoopCycleMs
        )
        if (targetKey == lastDspKey && processedPcm != null) {
            return
        }

        // Cache hit fast path
        synchronized(cacheLock) {
            processedPcmCache[targetKey]?.let { cached ->
                processedPcm = cached
                lastDspKey = targetKey
                return
            }
        }

        updateEffectsJob?.cancel()
        updateEffectsJob = scope.launch(Dispatchers.IO) {
            val stretchOrPitchChanged = abs(lastTempoStretchRatio - tempoStretchRatio) >= 0.005f ||
                abs(lastPitchSemitones - pitchSemitones) >= 0.01f ||
                lastPitchRegions != pitchRegions ||
                lastPitchCorrectionMethod != pitchCorrectionMethod ||
                rawPcm == null
            val raw = if (stretchOrPitchChanged) {
                val stretched = applyStretchAndPitchIfNeeded(
                    basePcm = base,
                    sampleRate = actualSampleRate,
                    channelCount = actualChannelCount,
                    tempoStretchRatio = tempoStretchRatio,
                    pitchSemitones = pitchSemitones,
                    pitchRegions = pitchRegions,
                    pitchCorrectionMethod = pitchCorrectionMethod
                )
                val fitted = if (lastLoopCycleMs > 0L) {
                    AudioLoopBuffer.fitToCycleDuration(stretched, actualChannelCount, actualSampleRate, lastLoopCycleMs)
                } else {
                    stretched
                }
                fitted.also {
                    rawPcm = it
                    lastTempoStretchRatio = tempoStretchRatio
                    lastPitchSemitones = pitchSemitones
                    lastPitchRegions = pitchRegions
                    lastPitchCorrectionMethod = pitchCorrectionMethod
                }
            } else {
                rawPcm ?: return@launch
            }
            val updated = getOrProcessPcm(
                raw = raw,
                uriString = uri,
                effects = effects,
                volume = volume,
                carrierSources = carrierSources,
                layerStartTimeMs = layerStartTimeMs,
                tempoStretchRatio = tempoStretchRatio,
                projectBpm = projectBpm,
                pitchSemitones = pitchSemitones,
                pan = pan,
                pitchRegions = pitchRegions,
                pitchCorrectionMethod = pitchCorrectionMethod,
                loopCycleMs = lastLoopCycleMs
            )
            processedPcm = updated
        }
    }

    fun togglePlay(
        uriString: String,
        effects: List<EffectModel>,
        volume: Float = 1f,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap(),
        layerStartTimeMs: Long = 0L,
        tempoStretchRatio: Float = 1f,
        projectBpm: Float = 120f,
        pitchSemitones: Float = 0f,
        pan: Float = 0f,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA"
    ) {
        if (isPlayingState.get()) {
            pause()
        } else {
            play(
                uriString = uriString,
                effects = effects,
                volume = volume,
                carrierSources = carrierSources,
                layerStartTimeMs = layerStartTimeMs,
                tempoStretchRatio = tempoStretchRatio,
                projectBpm = projectBpm,
                pitchSemitones = pitchSemitones,
                pan = pan,
                pitchRegions = pitchRegions,
                pitchCorrectionMethod = pitchCorrectionMethod
            )
        }
    }

    fun togglePlayMidi(
        layer: MidiNoteLayer,
        projectBpm: Float,
        beatsEnabled: Boolean,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap()
    ) {
        if (!beatsEnabled) {
            pause()
            return
        }
        if (isPlayingState.get()) {
            pause()
        } else {
            playMidi(
                layer = layer,
                projectBpm = projectBpm,
                beatsEnabled = beatsEnabled,
                startOffsetMs = 0L,
                carrierSources = carrierSources
            )
        }
    }

    /**
     * Lightweight MIDI state update for live editing and frame-loop sync.
     * Never triggers full-song PCM synthesis; prepares an immutable note schedule
     * and atomically swaps it into [midiEngine] for seamless block playback.
     */
    fun updateMidi(
        layer: MidiNoteLayer,
        projectBpm: Float,
        beatsEnabled: Boolean,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap()
    ) {
        if (!beatsEnabled) {
            if (isPlayingState.get()) pause()
            return
        }
        // Zero-allocation reference fast path
        if (lastMidiLayerRef === layer &&
            abs(lastMidiBpm - projectBpm) < 0.001f &&
            lastMidiCarriersRef === carrierSources
        ) {
            return
        }
        if (lastMidiLayerSnapshot == layer &&
            abs(lastMidiBpm - projectBpm) < 0.05f &&
            lastMidiCarriersSnapshot == carrierSources
        ) {
            lastMidiLayerRef = layer
            lastMidiCarriersRef = carrierSources
            return
        }

        lastMidiLayerRef = layer
        lastMidiLayerSnapshot = layer
        lastMidiBpm = projectBpm
        lastMidiCarriersRef = carrierSources
        lastMidiCarriersSnapshot = carrierSources

        midiPrepJob?.cancel()
        midiPrepJob = scope.launch(Dispatchers.IO) {
            val (state, carrierMap) = prepareMidiState(layer, projectBpm, carrierSources)
            midiEngine.updateState(state, carrierMap)
        }
    }

    fun playMidi(
        layer: MidiNoteLayer,
        projectBpm: Float,
        beatsEnabled: Boolean,
        startOffsetMs: Long = 0L,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap()
    ) {
        if (!beatsEnabled) {
            pause()
            return
        }
        val token = playbackGeneration.incrementAndGet()
        stopPlaybackInternal()

        isPlayingState.set(true)
        onPlayStateChanged?.invoke(true)

        lastMidiLayerRef = layer
        lastMidiLayerSnapshot = layer
        lastMidiBpm = projectBpm
        lastMidiCarriersRef = carrierSources
        lastMidiCarriersSnapshot = carrierSources
        activeStartOffsetMs = startOffsetMs.coerceAtLeast(0L)
        activeTimelineOffsetMs = startOffsetMs.coerceAtLeast(0L)
        activeLayerStartTimeMs = layer.startTimeMs

        playbackJob = scope.launch(Dispatchers.IO) {
            try {
                if (playbackGeneration.get() != token || !isPlayingState.get()) return@launch

                val (state, carrierMap) = prepareMidiState(layer, projectBpm, carrierSources)
                if (playbackGeneration.get() != token || !isPlayingState.get()) return@launch

                if (state.durationFrames <= 0L || layer.notes.isEmpty()) {
                    isPlayingState.set(false)
                    withContext(Dispatchers.Main) { onPlayStateChanged?.invoke(false) }
                    return@launch
                }

                midiRingBuffer.clear()
                midiEngine.updateState(state, carrierMap)
                midiEngine.seek(startOffsetMs)
                atomicPositionMs.set(startOffsetMs.coerceAtLeast(0L))

                startRealtimeMidiThreads(token, state.durationFrames)
            } catch (e: Exception) {
                Log.e("AudioDspPlayer", "MIDI playback error", e)
                cleanupPlaybackAfterLoop(token)
            }
        }
    }

    private fun startRealtimeMidiThreads(
        token: Long,
        initialDurationFrames: Long,
        existingTrack: AudioTrack? = null,
        existingProducerDone: AtomicBoolean? = null,
        prefilledSamples: Int = 0
    ) {
        val producerDone = existingProducerDone ?: AtomicBoolean(false)

        val track = if (existingTrack != null) {
            existingTrack
        } else {
            // Pre-fill 2 blocks (~46ms) before starting AudioTrack to guarantee glitch-free start
            val prefillBlocks = 2
            for (b in 0 until prefillBlocks) {
                if (playbackGeneration.get() != token || !isPlayingState.get()) return
                val totalDur = midiEngine.durationFrames.takeIf { it > 0L } ?: initialDurationFrames
                val rem = totalDur - midiEngine.currentFrame.get()
                if (rem <= 0L) {
                    producerDone.set(true)
                    break
                }
                val blockFrames = rem.coerceAtMost(MIDI_BLOCK_FRAMES.toLong()).toInt()
                val block = midiEngine.processBlock(blockFrames)
                midiRingBuffer.write(block, 0, blockFrames * MIDI_CHANNELS)
            }

            val created = createAudioTrack(MIDI_SAMPLE_RATE, MIDI_CHANNELS)
            if (playbackGeneration.get() != token || !isPlayingState.get()) {
                created.release()
                return
            }
            audioTrack = created
            created.play()
            created
        }

        val producer = Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            } catch (_: Throwable) {
            }
            try {
                while (playbackGeneration.get() == token && isPlayingState.get()) {
                    val totalDur = midiEngine.durationFrames.takeIf { it > 0L } ?: initialDurationFrames
                    val curFrame = midiEngine.currentFrame.get()
                    if (curFrame >= totalDur) {
                        producerDone.set(true)
                        break
                    }
                    val blockFrames = (totalDur - curFrame).coerceAtMost(MIDI_BLOCK_FRAMES.toLong()).toInt()
                    val neededSamples = blockFrames * MIDI_CHANNELS

                    if (midiRingBuffer.availableToWrite() < neededSamples) {
                        LockSupport.parkNanos(2_000_000L)
                        continue
                    }

                    val block = midiEngine.processBlock(blockFrames)
                    var offset = 0
                    while (offset < neededSamples && playbackGeneration.get() == token && isPlayingState.get()) {
                        val written = midiRingBuffer.write(block, offset, neededSamples - offset)
                        if (written > 0) {
                            offset += written
                        } else {
                            LockSupport.parkNanos(2_000_000L)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("AudioDspPlayer", "MIDI synth producer error", e)
            } finally {
                producerDone.set(true)
            }
        }, "Matcha-MidiSynth").apply {
            priority = Thread.MAX_PRIORITY
        }

        val consumer = Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            } catch (_: Throwable) {
            }
            val samplesPerMs = (MIDI_SAMPLE_RATE * MIDI_CHANNELS) / 1000.0
            var playedSamples = ((atomicPositionMs.get()) * samplesPerMs).toLong() + prefilledSamples
            var lastUiNotifyNs = 0L

            try {
                while (playbackGeneration.get() == token && isPlayingState.get()) {
                    val avail = midiRingBuffer.availableToRead()
                    if (avail <= 0) {
                        if (producerDone.get()) break
                        LockSupport.parkNanos(2_000_000L)
                        continue
                    }

                    val toRead = avail.coerceAtMost(consumerReadBuffer.size)
                    val read = midiRingBuffer.read(consumerReadBuffer, 0, toRead)
                    if (read <= 0) continue

                    val written = track.write(consumerReadBuffer, 0, read)
                    if (written <= 0) break

                    playedSamples += written
                    val curMs = (playedSamples / samplesPerMs).toLong()
                    atomicPositionMs.set(curMs)

                    val nowNs = System.nanoTime()
                    if (nowNs - lastUiNotifyNs >= UI_POSITION_THROTTLE_NS) {
                        lastUiNotifyNs = nowNs
                        val cb = onPositionUpdated
                        if (cb != null) {
                            scope.launch(Dispatchers.Main) {
                                if (playbackGeneration.get() == token) {
                                    cb(curMs)
                                }
                            }
                        }
                    }
                }

                if (playbackGeneration.get() == token && isPlayingState.get() && producerDone.get() && midiRingBuffer.availableToRead() == 0) {
                    isPlayingState.set(false)
                    atomicPositionMs.set(0L)
                    scope.launch(Dispatchers.Main) {
                        if (playbackGeneration.get() == token || !isPlayingState.get()) {
                            onPlayStateChanged?.invoke(false)
                            onPositionUpdated?.invoke(0L)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("AudioDspPlayer", "MIDI audio output error", e)
            } finally {
                if (playbackGeneration.get() == token) {
                    playbackGeneration.incrementAndGet()
                    isPlayingState.set(false)
                    try {
                        track.stop()
                        track.release()
                    } catch (_: Exception) {
                    }
                    if (audioTrack === track) {
                        audioTrack = null
                    }
                    scope.launch(Dispatchers.Main) {
                        onPlayStateChanged?.invoke(false)
                    }
                } else {
                    try {
                        track.release()
                    } catch (_: Exception) {
                    }
                }
            }
        }, "Matcha-MidiOut").apply {
            priority = Thread.MAX_PRIORITY
        }

        midiProducerThread = producer
        midiConsumerThread = consumer
        producer.start()
        consumer.start()
    }

    fun play(
        uriString: String,
        effects: List<EffectModel>,
        startOffsetMs: Long = 0L,
        volume: Float = 1f,
        carrierSources: Map<String, CarrierSourceRef> = emptyMap(),
        layerStartTimeMs: Long = 0L,
        tempoStretchRatio: Float = 1f,
        projectBpm: Float = 120f,
        pitchSemitones: Float = 0f,
        pan: Float = 0f,
        timelineOffsetMs: Long = startOffsetMs,
        pitchRegions: List<PitchCorrectionRegion> = emptyList(),
        pitchCorrectionMethod: String = "PSOLA",
        loopEnabled: Boolean = false,
        loopCycleMs: Long = 0L
    ) {
        val token = playbackGeneration.incrementAndGet()
        stopPlaybackInternal()
        val effectiveLoopCycleMs = if (loopEnabled) loopCycleMs.coerceAtLeast(0L) else 0L

        isPlayingState.set(true)
        onPlayStateChanged?.invoke(true)
        activeStartOffsetMs = if (loopEnabled) timelineOffsetMs.coerceAtLeast(0L) else startOffsetMs.coerceAtLeast(0L)
        activeTimelineOffsetMs = timelineOffsetMs.coerceAtLeast(0L)
        activeLayerStartTimeMs = layerStartTimeMs

        playbackJob = scope.launch(Dispatchers.IO) {
            try {
                if (playbackGeneration.get() != token || !isPlayingState.get()) return@launch

                val raw = ensureRawPcmReady(
                    uriString = uriString,
                    tempoStretchRatio = tempoStretchRatio,
                    pitchSemitones = pitchSemitones,
                    pitchRegions = pitchRegions,
                    pitchCorrectionMethod = pitchCorrectionMethod,
                    loopCycleMs = effectiveLoopCycleMs
                )
                if (playbackGeneration.get() != token || !isPlayingState.get()) return@launch
                if (raw == null) {
                    isPlayingState.set(false)
                    withContext(Dispatchers.Main) { onPlayStateChanged?.invoke(false) }
                    return@launch
                }

                val processed = getOrProcessPcm(
                    raw = raw,
                    uriString = uriString,
                    effects = effects,
                    volume = volume,
                    carrierSources = carrierSources,
                    layerStartTimeMs = layerStartTimeMs,
                    tempoStretchRatio = tempoStretchRatio,
                    projectBpm = projectBpm,
                    pitchSemitones = pitchSemitones,
                    pan = pan,
                    pitchRegions = pitchRegions,
                    pitchCorrectionMethod = pitchCorrectionMethod,
                    loopCycleMs = effectiveLoopCycleMs
                )
                if (playbackGeneration.get() != token || !isPlayingState.get()) return@launch
                processedPcm = processed

                streamPcmToAudioTrack(token, processed, startOffsetMs, loopEnabled)
            } catch (e: Exception) {
                Log.e("AudioDspPlayer", "Playback error", e)
            } finally {
                cleanupPlaybackAfterLoop(token)
            }
        }
    }

    private fun createAudioTrack(sampleRate: Int, channels: Int, minBufferMs: Int = 120): AudioTrack {
        val channelConfig = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBufferSize = AudioTrack.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        val minTargetBytes = ((sampleRate.toLong() * channels * 2L * minBufferMs) / 1000L).toInt()
        val bufferSize = maxOf(minBufferSize * 2, minTargetBytes, 4096)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(audioFormat)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelConfig)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } else {
            @Suppress("DEPRECATION")
            AudioTrack(
                AudioManager.STREAM_MUSIC,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize,
                AudioTrack.MODE_STREAM
            )
        }
    }

    private suspend fun streamPreparedPcm(prep: PreparedPlayback.Pcm) {
        val track = prep.track
        val token = prep.token
        val pcm = prep.pcm
        val ch = prep.channelCount.coerceAtLeast(1)
        val samplesPerMs = (prep.sampleRate * ch) / 1000f
        var currentSampleIndex = prep.nextSampleIndex
        var totalSamplesWritten = prep.initialWrittenSamples.toLong()
        var lastUiNotifyNs = 0L

        val chunkSize = 2048
        while (currentCoroutineContext().isActive && playbackGeneration.get() == token && isPlayingState.get()) {
            val activePcm = processedPcm ?: pcm
            val activeTotal = activePcm.size
            if (activeTotal <= 0) break
            if (currentSampleIndex >= activeTotal) {
                if (prep.loopEnabled) {
                    currentSampleIndex = (currentSampleIndex % activeTotal)
                    currentSampleIndex -= currentSampleIndex % ch
                } else {
                    break
                }
            }
            val remaining = activeTotal - currentSampleIndex
            val toWrite = remaining.coerceAtMost(chunkSize)

            val written = track.write(activePcm, currentSampleIndex, toWrite)
            if (written > 0) {
                currentSampleIndex += written
                totalSamplesWritten += written
                if (prep.loopEnabled && currentSampleIndex >= activeTotal) {
                    currentSampleIndex %= activeTotal
                    currentSampleIndex -= currentSampleIndex % ch
                }
                val curMs = if (prep.loopEnabled) {
                    prep.startOffsetMs + (totalSamplesWritten / samplesPerMs).toLong()
                } else {
                    (currentSampleIndex / samplesPerMs).toLong()
                }
                atomicPositionMs.set(curMs)
                val nowNs = System.nanoTime()
                if (nowNs - lastUiNotifyNs >= UI_POSITION_THROTTLE_NS) {
                    lastUiNotifyNs = nowNs
                    val cb = onPositionUpdated
                    if (cb != null) {
                        scope.launch(Dispatchers.Main) {
                            if (playbackGeneration.get() == token) {
                                cb(curMs)
                            }
                        }
                    }
                }
            } else {
                break
            }
        }

        if (!prep.loopEnabled) {
            // Allow any pre-filled / buffered tail frames to finish draining out of the DAC
            val totalFramesWritten = totalSamplesWritten / ch
            var drainChecks = 0
            while (currentCoroutineContext().isActive &&
                playbackGeneration.get() == token &&
                isPlayingState.get() &&
                track.playbackHeadPosition < totalFramesWritten &&
                drainChecks < 50
            ) {
                drainChecks++
                delay(10L)
            }

            if (currentSampleIndex >= (processedPcm?.size ?: pcm.size) && playbackGeneration.get() == token) {
                isPlayingState.set(false)
                atomicPositionMs.set(0L)
                withContext(Dispatchers.Main) {
                    onPlayStateChanged?.invoke(false)
                    onPositionUpdated?.invoke(0L)
                }
            }
        }
    }

    private suspend fun streamPcmToAudioTrack(
        token: Long,
        pcm: ShortArray,
        startOffsetMs: Long,
        loopEnabled: Boolean = false
    ) {
        val track = createAudioTrack(actualSampleRate, actualChannelCount)

        if (playbackGeneration.get() != token || !isPlayingState.get()) {
            track.release()
            return
        }

        audioTrack = track
        track.play()

        val ch = actualChannelCount.coerceAtLeast(1)
        val totalSamples = pcm.size
        val totalFrames = totalSamples / ch
        val samplesPerMs = (actualSampleRate * ch) / 1000f
        val startFrameRaw = (startOffsetMs.coerceAtLeast(0L) * actualSampleRate) / 1000L
        var currentSampleIndex = if (loopEnabled && totalFrames > 0) {
            ((startFrameRaw % totalFrames) * ch).toInt()
        } else {
            (startFrameRaw * ch).toInt().coerceIn(0, totalSamples)
        }
        var totalSamplesWritten = 0L
        var lastUiNotifyNs = 0L

        val chunkSize = 2048
        while (currentCoroutineContext().isActive && playbackGeneration.get() == token && isPlayingState.get() && (loopEnabled || currentSampleIndex < totalSamples)) {
            val activePcm = processedPcm ?: pcm
            val activeTotal = activePcm.size
            if (activeTotal <= 0) break
            if (currentSampleIndex >= activeTotal) {
                if (loopEnabled) {
                    currentSampleIndex = (currentSampleIndex % activeTotal)
                    currentSampleIndex -= currentSampleIndex % ch
                } else {
                    break
                }
            }
            val remaining = activeTotal - currentSampleIndex
            val toWrite = remaining.coerceAtMost(chunkSize)

            val written = track.write(activePcm, currentSampleIndex, toWrite)
            if (written > 0) {
                currentSampleIndex += written
                totalSamplesWritten += written
                if (loopEnabled && currentSampleIndex >= activeTotal) {
                    currentSampleIndex %= activeTotal
                    currentSampleIndex -= currentSampleIndex % ch
                }
                val curMs = if (loopEnabled) {
                    activeTimelineOffsetMs + (totalSamplesWritten / samplesPerMs).toLong()
                } else {
                    (currentSampleIndex / samplesPerMs).toLong()
                }
                atomicPositionMs.set(curMs)
                val nowNs = System.nanoTime()
                if (nowNs - lastUiNotifyNs >= UI_POSITION_THROTTLE_NS) {
                    lastUiNotifyNs = nowNs
                    val cb = onPositionUpdated
                    if (cb != null) {
                        scope.launch(Dispatchers.Main) {
                            if (playbackGeneration.get() == token) {
                                cb(curMs)
                            }
                        }
                    }
                }
            } else {
                break
            }
        }

        if (!loopEnabled && currentSampleIndex >= (processedPcm?.size ?: totalSamples) && playbackGeneration.get() == token) {
            isPlayingState.set(false)
            atomicPositionMs.set(0L)
            withContext(Dispatchers.Main) {
                onPlayStateChanged?.invoke(false)
                onPositionUpdated?.invoke(0L)
            }
        }
    }

    private suspend fun cleanupPlaybackAfterLoop(token: Long) {
        if (playbackGeneration.get() != token) return
        playbackGeneration.incrementAndGet()
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null
        isPlayingState.set(false)
        withContext(Dispatchers.Main) {
            onPlayStateChanged?.invoke(false)
        }
    }

    fun pause() {
        playbackGeneration.incrementAndGet()
        isPlayingState.set(false)
        stopPlaybackInternal()
        onPlayStateChanged?.invoke(false)
    }

    fun stop() {
        playbackGeneration.incrementAndGet()
        isPlayingState.set(false)
        atomicPositionMs.set(0L)
        stopPlaybackInternal()
        midiEngine.reset()
        onPlayStateChanged?.invoke(false)
        onPositionUpdated?.invoke(0L)
    }

    private fun stopPlaybackInternal() {
        playbackJob?.cancel()
        playbackJob = null
        midiPrepJob?.cancel()
        midiPrepJob = null
        updateEffectsJob?.cancel()
        updateEffectsJob = null

        val unstartedPrep = preparedPlayback
        preparedPlayback = null
        if (unstartedPrep != null && unstartedPrep.track !== audioTrack) {
            try {
                unstartedPrep.track.release()
            } catch (_: Exception) {
            }
        }

        val prod = midiProducerThread
        val cons = midiConsumerThread
        midiProducerThread = null
        midiConsumerThread = null
        prod?.let { LockSupport.unpark(it) }
        cons?.let { LockSupport.unpark(it) }
        midiRingBuffer.clear()

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null
    }

    fun release() {
        stop()
        scope.cancel()
        synchronized(cacheLock) {
            processedPcmCache.clear()
        }
        unstretchedRawPcm = null
        rawPcm = null
        processedPcm = null
        cachedMidiSample = null
        cachedMidiSfBank = null
        lastMidiLayerRef = null
        lastMidiLayerSnapshot = null
    }
}
