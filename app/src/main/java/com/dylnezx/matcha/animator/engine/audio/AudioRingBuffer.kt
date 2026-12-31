package com.dylnezx.matcha.animator.engine.audio

import java.util.concurrent.atomic.AtomicLong

/**
 * Lock-free single-producer, single-consumer PCM16 ring buffer separating
 * real-time MIDI block synthesis from Android AudioTrack output writes.
 */
class AudioRingBuffer(val capacitySamples: Int) {
    private val safeCapacity = capacitySamples.coerceAtLeast(1024)
    private val buffer = ShortArray(safeCapacity)
    private val writePos = AtomicLong(0L)
    private val readPos = AtomicLong(0L)

    fun availableToRead(): Int = (writePos.get() - readPos.get()).toInt().coerceIn(0, safeCapacity)

    fun availableToWrite(): Int = (safeCapacity - availableToRead()).coerceAtLeast(0)

    fun clear() {
        writePos.set(0L)
        readPos.set(0L)
    }

    fun write(src: ShortArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        val w = writePos.get()
        val r = readPos.get()
        val free = (safeCapacity - (w - r)).toInt().coerceAtLeast(0)
        val toWrite = length.coerceAtMost(free)
        if (toWrite <= 0) return 0

        val startIdx = (w % safeCapacity).toInt()
        val firstPart = (safeCapacity - startIdx).coerceAtMost(toWrite)
        System.arraycopy(src, offset, buffer, startIdx, firstPart)
        val secondPart = toWrite - firstPart
        if (secondPart > 0) {
            System.arraycopy(src, offset + firstPart, buffer, 0, secondPart)
        }
        writePos.lazySet(w + toWrite)
        return toWrite
    }

    fun read(dst: ShortArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        val r = readPos.get()
        val w = writePos.get()
        val avail = (w - r).toInt().coerceAtLeast(0)
        val toRead = length.coerceAtMost(avail)
        if (toRead <= 0) return 0

        val startIdx = (r % safeCapacity).toInt()
        val firstPart = (safeCapacity - startIdx).coerceAtMost(toRead)
        System.arraycopy(buffer, startIdx, dst, offset, firstPart)
        val secondPart = toRead - firstPart
        if (secondPart > 0) {
            System.arraycopy(buffer, 0, dst, offset + firstPart, secondPart)
        }
        readPos.lazySet(r + toRead)
        return toRead
    }
}
