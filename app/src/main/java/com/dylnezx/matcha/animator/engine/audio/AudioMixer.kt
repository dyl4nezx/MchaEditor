package com.dylnezx.matcha.animator.engine.audio

class AudioMixer {
    fun mix(tracks: List<ShortArray>): ShortArray {
        if (tracks.isEmpty()) return ShortArray(0)
        val maxLength = tracks.maxOf { it.size }
        val mixed = ShortArray(maxLength)
        
        for (i in 0 until maxLength) {
            var sum = 0f
            for (track in tracks) {
                if (i < track.size) {
                    sum += track[i]
                }
            }
            mixed[i] = sum.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return mixed
    }
}
