package com.dylnezx.matcha.animator.engine.audio.effects.pitch

import com.dylnezx.matcha.animator.engine.audio.AudioTimeStretcher
import kotlin.math.abs

class PitchShift(
    var semitones: Float = 0f,
    val sampleRate: Float = 44100f,
    val channelCount: Int = 1
) {

    fun process(buffer: ShortArray): ShortArray {
        if (abs(semitones) < 0.01f || buffer.isEmpty()) return buffer
        return AudioTimeStretcher.pitchShift(
            pcm = buffer,
            channelCount = channelCount,
            sampleRate = sampleRate,
            semitones = semitones
        )
    }
}
