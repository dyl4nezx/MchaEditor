package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * Block-based real-time polyphonic MIDI synthesizer.
 *
 * Replaces full-song PCM pre-rendering for interactive preview:
 * - Processes small fixed blocks (default 1024 frames ≈ 23.2ms @ 44.1kHz)
 * - Schedules sample-accurate Note-On and priority-queue Note-Off events per block
 * - Maintains persistent oscillator phase, SoundFont/audio sample cursors, and ADSR stages
 * - Reuses Float mix and PCM16 output buffers to minimize GC pressure
 * - Applies stateful real-time DSP effects cleanly across block boundaries
 */
class MidiRealtimeEngine(
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val blockFrames: Int = DEFAULT_BLOCK_FRAMES,
    maxPolyphony: Int = DEFAULT_MAX_POLYPHONY
) {
    companion object {
        const val DEFAULT_BLOCK_FRAMES = 1024
        const val MIN_BLOCK_FRAMES = 256
        const val MAX_BLOCK_FRAMES = 4096
        const val DEFAULT_MAX_POLYPHONY = 64
    }

    private val safeChannels = channels.coerceIn(1, 2)
    private val safeSampleRate = sampleRate.coerceAtLeast(8000)
    private val safeBlockFrames = blockFrames.coerceIn(MIN_BLOCK_FRAMES, MAX_BLOCK_FRAMES)

    private var mixBuffer = FloatArray(safeBlockFrames * safeChannels)
    private var outputBuffer = ShortArray(safeBlockFrames * safeChannels)

    private val voiceManager = MidiVoiceManager(maxPolyphony)
    private val effectChain = RealtimeAudioEffectChain(safeSampleRate, safeChannels)
    private val mchaDelay = MchaSDrawStereoDelay(maxDelaySamples = safeSampleRate.coerceAtLeast(65536))
    private var lastTriggeredFreq: Double = -1.0

    @Volatile
    private var activeState: PreparedMidiState? = null

    @Volatile
    private var pendingState: PreparedMidiState? = null

    @Volatile
    private var pendingCarriers: Map<String, VocoderCarrierAudio> = emptyMap()

    @Volatile
    private var lastLayerRef: MidiNoteLayer? = null

    @Volatile
    private var lastLayerBpm: Float = -1f

    val currentFrame = AtomicLong(0L)
    private var nextNoteIndex: Int = 0
    private val stateLock = Any()

    val currentPositionMs: Long
        get() = (currentFrame.get() * 1000L) / safeSampleRate.toLong()

    val durationFrames: Long
        get() = (pendingState ?: activeState)?.durationFrames ?: 0L

    /**
     * Atomically queues a new immutable [PreparedMidiState] without stalling
     * or allocating on the caller thread. Picked up on the next block boundary.
     */
    fun updateState(
        newState: PreparedMidiState,
        carrierMap: Map<String, VocoderCarrierAudio> = emptyMap()
    ) {
        pendingCarriers = carrierMap
        pendingState = newState
    }

    fun reset() {
        synchronized(stateLock) {
            voiceManager.clear()
            effectChain.resetState()
            mchaDelay.reset()
            lastTriggeredFreq = -1.0
            currentFrame.set(0L)
            nextNoteIndex = 0
        }
    }

    fun seek(positionMs: Long) {
        val targetFrame = ((positionMs.coerceAtLeast(0L) * safeSampleRate.toLong()) / 1000L)
        seekFrame(targetFrame)
    }

    fun seekFrame(targetFrame: Long) {
        synchronized(stateLock) {
            applyPendingStateIfNeeded()
            val clamped = targetFrame.coerceAtLeast(0L)
            voiceManager.clear()
            effectChain.resetState()
            mchaDelay.reset()
            lastTriggeredFreq = -1.0
            currentFrame.set(clamped)

            val st = activeState ?: return
            val notes = st.notes
            val inst = st.instrument
            // Spawn any notes already sounding at targetFrame and fast-forward their phase/ADSR
            val firstAtOrAfter = MidiEventScheduler.findFirstNoteAtOrAfter(notes, clamped)
            for (i in 0 until firstAtOrAfter) {
                val note = notes[i]
                if (note.endFrame > clamped) {
                    val voice = voiceManager.triggerNoteOn(note, inst)
                    voice.fastForwardTo(clamped, inst)
                    if (!voice.active) {
                        voiceManager.pruneDoneVoices()
                    }
                }
            }
            nextNoteIndex = firstAtOrAfter
        }
    }

    private fun applyPendingStateIfNeeded() {
        val next = pendingState ?: return
        if (next === activeState) {
            pendingState = null
            return
        }
        val prev = activeState
        activeState = next
        pendingState = null

        effectChain.updateEffects(next.effects, pendingCarriers)
        voiceManager.updateActiveEnvelopeParams(next.instrument)

        val frame = currentFrame.get()
        if (prev == null || prev.bpm != next.bpm || prev.notes !== next.notes) {
            nextNoteIndex = MidiEventScheduler.findFirstNoteAtOrAfter(next.notes, frame)
        }
    }

    fun hasMoreFrames(): Boolean {
        val st = pendingState ?: activeState ?: return false
        return currentFrame.get() < st.durationFrames
    }

    /**
     * Renders [frameCount] stereo/mono frames starting at [currentFrame] into the
     * internal reused [outputBuffer], advancing [currentFrame].
     * Returns the reused [ShortArray] whose valid prefix length is `frameCount * channels`.
     */
    fun processBlock(frameCount: Int = safeBlockFrames): ShortArray {
        val frames = frameCount.coerceIn(1, MAX_BLOCK_FRAMES)
        val neededSamples = frames * safeChannels
        if (mixBuffer.size < neededSamples) {
            mixBuffer = FloatArray(neededSamples)
        }
        if (outputBuffer.size < neededSamples) {
            outputBuffer = ShortArray(neededSamples)
        }

        synchronized(stateLock) {
            applyPendingStateIfNeeded()
            val st = activeState
            if (st == null || frames <= 0) {
                outputBuffer.fill(0, 0, neededSamples)
                currentFrame.addAndGet(frames.toLong())
                return outputBuffer
            }

            mixBuffer.fill(0f, 0, neededSamples)

            val blockStart = currentFrame.get()
            val blockEnd = blockStart + frames
            val notes = st.notes
            val inst = st.instrument

            if (notes.isNotEmpty() || voiceManager.activeCount > 0) {
                var cursor = blockStart
                while (cursor < blockEnd) {
                    voiceManager.triggerReleasesAtOrBefore(cursor)

                    while (nextNoteIndex < notes.size && notes[nextNoteIndex].startFrame <= cursor) {
                        val note = notes[nextNoteIndex]
                        if (note.endFrame > cursor) {
                            if (inst.samplerMode == com.dylnezx.matcha.animator.data.model.SamplerMode.DRUMPAD) {
                                if (DrumPadEngine.resolvePadAndOffset(note.midiNote).first == 3) {
                                    voiceManager.chokeOpenHiHats()
                                }
                            }
                            val glideStart = if (lastTriggeredFreq > 0.0) lastTriggeredFreq else note.frequency
                            val voice = voiceManager.triggerNoteOn(note, inst, glideStart)
                            lastTriggeredFreq = note.frequency
                            if (note.startFrame < cursor) {
                                voice.fastForwardTo(cursor, inst)
                            }
                        }
                        nextNoteIndex++
                    }

                    val nextNoteOn = if (nextNoteIndex < notes.size) notes[nextNoteIndex].startFrame else Long.MAX_VALUE
                    val nextNoteOff = voiceManager.nextScheduledReleaseFrame()
                    val nextBoundary = minOf(blockEnd, nextNoteOn, nextNoteOff)
                    val segFrames = (nextBoundary - cursor).toInt().coerceAtLeast(1)
                    val segOffset = (cursor - blockStart).toInt()

                    val active = voiceManager.activeVoices
                    for (i in 0 until active.size) {
                        active[i].renderInto(
                            mix = mixBuffer,
                            blockStartOffset = segOffset,
                            frameCount = segFrames,
                            inst = inst,
                            sampleRate = safeSampleRate,
                            channels = safeChannels
                        )
                    }
                    voiceManager.pruneDoneVoices()
                    cursor += segFrames
                }
            }

            if (inst.samplerMode == com.dylnezx.matcha.animator.data.model.SamplerMode.MCHASDRAW && inst.mchaSDrawParams != null) {
                mchaDelay.processBlock(mixBuffer, frames, safeChannels, safeSampleRate, inst.mchaSDrawParams)
            }

            // Convert Float mix -> PCM16 with soft limiting matching offline MidiSynthesizer
            for (i in 0 until neededSamples) {
                val v = mixBuffer[i]
                val limited = if (abs(v) > 0.85f) tanh(v.toDouble()).toFloat() else v
                outputBuffer[i] = (limited * 32767f).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }

            // Apply stateful audio effects across the block
            if (st.effects.isNotEmpty()) {
                effectChain.processBlock(
                    buffer = outputBuffer,
                    frameCount = frames,
                    frameOffset = blockStart,
                    layerStartTimeMs = st.layerStartTimeMs,
                    projectBpm = st.bpm
                )
            }

            // Apply layer volume post-effects (matching AudioDspProcessor)
            val vol = inst.volume
            if (vol != 1f) {
                for (i in 0 until neededSamples) {
                    outputBuffer[i] = (outputBuffer[i] * vol).roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        .toShort()
                }
            }

            currentFrame.set(blockEnd)
        }

        return outputBuffer
    }

    /**
     * Convenience block-rendering API for standalone callers and tests:
     * prepares [layer] if changed, seeks if [startFrame] differs from [currentFrame],
     * and returns an exact-sized [ShortArray] for the requested block.
     */
    fun process(
        layer: MidiNoteLayer,
        startFrame: Long,
        frameCount: Int,
        bpm: Float,
        sampleAudio: DecodedAudio? = null,
        soundFontBank: SoundFontBank? = null
    ): ShortArray {
        if (lastLayerRef !== layer || abs(lastLayerBpm - bpm) >= 0.001f || activeState == null) {
            val st = MidiEventScheduler.prepareState(
                layer = layer,
                projectBpm = bpm,
                sampleRate = safeSampleRate,
                channels = safeChannels,
                sampleAudio = sampleAudio,
                soundFontBank = soundFontBank
            )
            lastLayerRef = layer
            lastLayerBpm = bpm
            updateState(st)
        }
        if (currentFrame.get() != startFrame) {
            seekFrame(startFrame)
        }
        val frames = frameCount.coerceIn(1, MAX_BLOCK_FRAMES)
        val buf = processBlock(frames)
        return buf.copyOf(frames * safeChannels)
    }
}
