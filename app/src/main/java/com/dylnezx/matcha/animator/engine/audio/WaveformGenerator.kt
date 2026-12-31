package com.dylnezx.matcha.animator.engine.audio

class WaveformGenerator {
    fun generateWaveformPoints(pcmData: ShortArray, numPoints: Int): FloatArray {
        if (pcmData.isEmpty() || numPoints <= 0) return FloatArray(0)
        
        val points = FloatArray(numPoints)
        val samplesPerPoint = pcmData.size / numPoints
        if (samplesPerPoint == 0) return FloatArray(0)
        
        for (i in 0 until numPoints) {
            val startIndex = i * samplesPerPoint
            val endIndex = minOf(startIndex + samplesPerPoint, pcmData.size)
            
            var maxAmp = 0
            for (j in startIndex until endIndex) {
                val amp = Math.abs(pcmData[j].toInt())
                if (amp > maxAmp) {
                    maxAmp = amp
                }
            }
            points[i] = maxAmp.toFloat() / Short.MAX_VALUE
        }
        return points
    }
}
