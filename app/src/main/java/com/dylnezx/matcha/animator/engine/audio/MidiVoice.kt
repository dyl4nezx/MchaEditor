package com.dylnezx.matcha.animator.engine.audio

import com.dylnezx.matcha.animator.data.model.SamplerMode
import java.util.PriorityQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

enum class AdsrStage {
    ATTACK,
    DECAY,
    SUSTAIN,
    RELEASE,
    DONE
}

/**
 * Reusable polyphonic synthesizer voice holding persistent oscillator phase,
 * SoundFont/sample playback cursor, and ADSR envelope state across audio blocks.
 */
class MidiVoice {
    var active: Boolean = false
    var midiNote: Int = 60
    var velocity: Float = 1f
    var phase: Double = 0.0
    var phaseInc: Double = 0.0
    var noiseSeed: Int = 0x5A17
    var samplePosition: Double = 0.0
    var sampleStep: Double = 1.0
    var sfSample: SoundFontNoteSample? = null
    var gainL: Float = 1f
    var gainR: Float = 1f

    var startFrame: Long = 0L
    var noteOffFrame: Long = 0L
    var elapsedFrames: Long = 0L

    var stage: AdsrStage = AdsrStage.DONE
    var envLevel: Float = 0f
    var stageFrame: Int = 0
    var releaseStartLevel: Float = 0f

    var attackFrames: Int = 1
    var decayFrames: Int = 1
    var releaseFrames: Int = 220
    var sustainLevel: Float = 0.7f
    private val mchaVoiceState = MchaSDrawVoiceState()
    private val drumVoiceState = DrumPadVoiceState()

    val drumPadIndex: Int
        get() = drumVoiceState.padIndex

    fun triggerDrumChoke() {
        drumVoiceState.triggerChoke()
    }

    val isReleased: Boolean
        get() = stage == AdsrStage.RELEASE || stage == AdsrStage.DONE

    fun start(note: PreparedMidiNote, inst: PreparedInstrument, glideFromFreq: Double = note.frequency) {
        active = true
        midiNote = note.midiNote
        velocity = note.velocity
        phase = 0.0
        phaseInc = note.phaseInc
        noiseSeed = note.noiseSeed
        samplePosition = 0.0
        sampleStep = when (inst.samplerMode) {
            SamplerMode.AUDIO -> note.audioPitchRatio
            SamplerMode.SOUNDFONT -> note.sfStep
            SamplerMode.OSCILLATOR, SamplerMode.MCHASDRAW, SamplerMode.DRUMPAD -> 1.0
        }
        sfSample = note.sfSample
        gainL = note.gainL
        gainR = note.gainR
        if (inst.samplerMode == SamplerMode.MCHASDRAW) {
            mchaVoiceState.reset(note.frequency, glideFromFreq, note.noiseSeed)
        } else if (inst.samplerMode == SamplerMode.DRUMPAD && inst.drumPadParams != null) {
            drumVoiceState.reset(note.midiNote, inst.drumPadParams, note.noiseSeed)
        }

        startFrame = note.startFrame
        noteOffFrame = note.noteOffFrame
        elapsedFrames = 0L

        attackFrames = inst.attackFrames.coerceAtLeast(1)
        decayFrames = inst.decayFrames.coerceAtLeast(1)
        releaseFrames = inst.releaseFrames.coerceAtLeast(1)
        sustainLevel = inst.sustainLevel.coerceIn(0f, 1f)

        stage = AdsrStage.ATTACK
        envLevel = 0f
        stageFrame = 0
        releaseStartLevel = 0f
    }

    fun fastForwardTo(targetFrame: Long, inst: PreparedInstrument) {
        val elapsed = (targetFrame - startFrame).coerceAtLeast(0L)
        if (elapsed == 0L) return

        elapsedFrames = elapsed
        phase = (phaseInc * elapsed.toDouble()) % 1.0
        samplePosition = sampleStep * elapsed.toDouble()
        val sf = sfSample
        if (sf != null && sf.loopEnabled && samplePosition >= sf.endLoop) {
            val loopLen = (sf.endLoop - sf.startLoop).coerceAtLeast(1)
            samplePosition = sf.startLoop + ((samplePosition - sf.startLoop) % loopLen)
        }

        val noteOnFrames = (noteOffFrame - startFrame).coerceAtLeast(1L)
        if (elapsed < noteOnFrames) {
            val e = elapsed.toInt()
            when {
                e < attackFrames -> {
                    stage = AdsrStage.ATTACK
                    stageFrame = e
                    envLevel = e.toFloat() / attackFrames.toFloat()
                }
                e < attackFrames + decayFrames -> {
                    stage = AdsrStage.DECAY
                    stageFrame = e - attackFrames
                    val dFrac = stageFrame.toFloat() / decayFrames.toFloat()
                    envLevel = 1f - (1f - sustainLevel) * dFrac
                }
                else -> {
                    stage = AdsrStage.SUSTAIN
                    stageFrame = 0
                    envLevel = sustainLevel
                }
            }
        } else {
            val relElapsed = (elapsed - noteOnFrames).toInt()
            val satAtRelease = when {
                noteOnFrames < attackFrames -> noteOnFrames.toFloat() / attackFrames.toFloat()
                noteOnFrames < attackFrames + decayFrames -> {
                    val dFrac = (noteOnFrames - attackFrames).toFloat() / decayFrames.toFloat()
                    1f - (1f - sustainLevel) * dFrac
                }
                else -> sustainLevel
            }
            if (relElapsed >= releaseFrames) {
                stage = AdsrStage.DONE
                envLevel = 0f
                active = false
            } else {
                stage = AdsrStage.RELEASE
                releaseStartLevel = satAtRelease
                stageFrame = relElapsed
                envLevel = (satAtRelease * (1f - relElapsed.toFloat() / releaseFrames.toFloat())).coerceAtLeast(0f)
            }
        }
        // Keep compiler happy about inst parameter if future instrument modes need it
        if (inst.samplerMode == SamplerMode.OSCILLATOR && inst.oscWaveform == 4) {
            noiseSeed = noiseSeed xor elapsed.toInt()
        } else if (inst.samplerMode == SamplerMode.MCHASDRAW && inst.mchaSDrawParams != null) {
            mchaVoiceState.fastForward(elapsed, 44100, inst.mchaSDrawParams)
        } else if (inst.samplerMode == SamplerMode.DRUMPAD) {
            drumVoiceState.fastForward(elapsed)
        }
    }

    fun updateEnvelopeParams(inst: PreparedInstrument) {
        attackFrames = inst.attackFrames.coerceAtLeast(1)
        decayFrames = inst.decayFrames.coerceAtLeast(1)
        releaseFrames = inst.releaseFrames.coerceAtLeast(1)
        sustainLevel = inst.sustainLevel.coerceIn(0f, 1f)
    }

    fun triggerRelease() {
        if (!active || stage == AdsrStage.RELEASE || stage == AdsrStage.DONE) return
        releaseStartLevel = envLevel
        stage = AdsrStage.RELEASE
        stageFrame = 0
    }

    fun kill() {
        active = false
        stage = AdsrStage.DONE
        envLevel = 0f
        sfSample = null
    }

    fun renderInto(
        mix: FloatArray,
        blockStartOffset: Int,
        frameCount: Int,
        inst: PreparedInstrument,
        sampleRate: Int,
        channels: Int
    ) {
        if (!active || frameCount <= 0) return

        val twoPi = 2.0 * PI
        val invSr = 1.0 / sampleRate.toDouble()
        val preparedAudio = inst.preparedAudio
        val sf = sfSample
        val mode = inst.samplerMode
        val waveform = inst.oscWaveform
        val sfUri = inst.soundFontUri
        val audioLoopAllowed = inst.sampleIsAcidized && inst.sampleLoopStretch

        for (i in 0 until frameCount) {
            if (stage == AdsrStage.DONE) {
                active = false
                break
            }

            // Advance ADSR envelope
            val env: Float = when (stage) {
                AdsrStage.ATTACK -> {
                    val v = stageFrame.toFloat() / attackFrames.toFloat()
                    stageFrame++
                    if (stageFrame >= attackFrames) {
                        stage = AdsrStage.DECAY
                        stageFrame = 0
                    }
                    v
                }
                AdsrStage.DECAY -> {
                    val dFrac = stageFrame.toFloat() / decayFrames.toFloat()
                    val v = 1f - (1f - sustainLevel) * dFrac
                    stageFrame++
                    if (stageFrame >= decayFrames) {
                        stage = AdsrStage.SUSTAIN
                        stageFrame = 0
                    }
                    v
                }
                AdsrStage.SUSTAIN -> sustainLevel
                AdsrStage.RELEASE -> {
                    val relFrac = stageFrame.toFloat() / releaseFrames.toFloat()
                    val v = (releaseStartLevel * (1f - relFrac)).coerceAtLeast(0f)
                    stageFrame++
                    if (stageFrame >= releaseFrames || v <= 0f) {
                        stage = AdsrStage.DONE
                        active = false
                    }
                    v
                }
                AdsrStage.DONE -> 0f
            }
            envLevel = env

            var sampleL = 0f
            var sampleR = 0f

            when (mode) {
                SamplerMode.OSCILLATOR -> {
                    val wave = when (waveform) {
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
                        if (totalSrcFrames > 1 && (audioLoopAllowed || samplePosition < totalSrcFrames - 1)) {
                            val wrappedPos = if (audioLoopAllowed) samplePosition % totalSrcFrames else samplePosition
                            val idx0 = floor(wrappedPos).toInt().coerceIn(0, totalSrcFrames - 1)
                            val idx1 = if (audioLoopAllowed) (idx0 + 1) % totalSrcFrames else (idx0 + 1).coerceAtMost(totalSrcFrames - 1)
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
                            samplePosition += sampleStep
                        }
                    }
                }

                SamplerMode.SOUNDFONT -> {
                    if (sf != null && sf.pcm.size > 1) {
                        val sSize = sf.pcm.size
                        if (sf.loopEnabled && samplePosition >= sf.endLoop) {
                            val loopLen = (sf.endLoop - sf.startLoop).coerceAtLeast(1)
                            samplePosition = sf.startLoop + ((samplePosition - sf.startLoop) % loopLen)
                        }
                        if (samplePosition < sSize - 1) {
                            val i0 = floor(samplePosition).toInt().coerceIn(0, sSize - 1)
                            val i1 = if (sf.loopEnabled && i0 + 1 >= sf.endLoop) {
                                sf.startLoop
                            } else {
                                (i0 + 1).coerceAtMost(sSize - 1)
                            }
                            val frac = (samplePosition - floor(samplePosition)).toFloat()
                            val s0 = sf.pcm[i0] / 32768f
                            val s1 = sf.pcm[i1] / 32768f
                            val valSample = s0 + (s1 - s0) * frac
                            sampleL = valSample
                            sampleR = valSample
                            samplePosition += sampleStep
                        }
                    } else {
                        val tSec = elapsedFrames.toDouble() * invSr
                        val builtInSample = MidiSynthesizer.synthesizeBuiltInSoundFont(
                            presetUri = sfUri,
                            phase = phase,
                            tSec = tSec,
                            velocity = velocity
                        )
                        phase = (phase + phaseInc) % 1.0
                        sampleL = builtInSample
                        sampleR = builtInSample
                    }
                }

                SamplerMode.MCHASDRAW -> {
                    val mp = inst.mchaSDrawParams
                    if (mp != null) {
                        val pair = mchaVoiceState.renderSample(sampleRate, mp, 1f, 1f, 1f)
                        sampleL = pair.first
                        sampleR = pair.second
                    }
                }

                SamplerMode.DRUMPAD -> {
                    val dp = inst.drumPadParams
                    if (dp != null) {
                        val hit = drumVoiceState.renderSample(sampleRate, dp)
                        sampleL = hit
                        sampleR = hit
                    }
                }
            }

            elapsedFrames++
            val amp = if (mode == SamplerMode.DRUMPAD) velocity else (env * velocity)
            val outIdx = (blockStartOffset + i) * channels
            mix[outIdx] += sampleL * amp * gainL
            if (channels == 2) {
                mix[outIdx + 1] += sampleR * amp * gainR
            }
        }
    }
}

/**
 * Fixed-pool polyphonic voice manager with priority-queue note-off tracking
 * and voice stealing (released -> quietest -> oldest).
 */
class MidiVoiceManager(val maxPolyphony: Int = 64) {
    private val pool = Array(maxPolyphony.coerceAtLeast(8)) { MidiVoice() }
    val activeVoices = ArrayList<MidiVoice>(pool.size)
    val releaseQueue = PriorityQueue<MidiVoice>(pool.size, compareBy { it.noteOffFrame })

    val activeCount: Int
        get() = activeVoices.size

    fun clear() {
        for (v in pool) {
            v.kill()
        }
        activeVoices.clear()
        releaseQueue.clear()
    }

    fun triggerNoteOn(
        note: PreparedMidiNote,
        inst: PreparedInstrument,
        glideFromFreq: Double = note.frequency
    ): MidiVoice {
        val voice = allocateVoice()
        voice.start(note, inst, glideFromFreq)
        activeVoices.add(voice)
        releaseQueue.add(voice)
        return voice
    }

    fun nextScheduledReleaseFrame(): Long {
        while (true) {
            val top = releaseQueue.peek() ?: return Long.MAX_VALUE
            if (!top.active || top.isReleased) {
                releaseQueue.poll()
            } else {
                return top.noteOffFrame
            }
        }
    }

    fun triggerReleasesAtOrBefore(frame: Long) {
        while (true) {
            val top = releaseQueue.peek() ?: break
            if (!top.active || top.isReleased) {
                releaseQueue.poll()
                continue
            }
            if (top.noteOffFrame <= frame) {
                releaseQueue.poll()
                top.triggerRelease()
            } else {
                break
            }
        }
    }

    fun pruneDoneVoices() {
        var idx = activeVoices.size - 1
        while (idx >= 0) {
            if (!activeVoices[idx].active) {
                activeVoices.removeAt(idx)
            }
            idx--
        }
    }

    fun updateActiveEnvelopeParams(inst: PreparedInstrument) {
        for (i in 0 until activeVoices.size) {
            activeVoices[i].updateEnvelopeParams(inst)
        }
    }

    fun chokeOpenHiHats() {
        for (i in 0 until activeVoices.size) {
            val v = activeVoices[i]
            if (v.active && v.drumPadIndex == 4) {
                v.triggerDrumChoke()
            }
        }
    }

    private fun allocateVoice(): MidiVoice {
        for (v in pool) {
            if (!v.active) return v
        }

        // Steal policy: prefer released voices -> lowest envLevel -> oldest startFrame
        var candidate: MidiVoice? = null
        for (v in pool) {
            if (candidate == null) {
                candidate = v
                continue
            }
            val candReleased = candidate.isReleased
            val vReleased = v.isReleased
            if (vReleased && !candReleased) {
                candidate = v
            } else if (vReleased == candReleased) {
                if (v.envLevel < candidate.envLevel - 0.01f) {
                    candidate = v
                } else if (abs(v.envLevel - candidate.envLevel) <= 0.01f && v.startFrame < candidate.startFrame) {
                    candidate = v
                }
            }
        }

        val stolen = candidate ?: pool[0]
        releaseQueue.remove(stolen)
        activeVoices.remove(stolen)
        stolen.kill()
        return stolen
    }
}
