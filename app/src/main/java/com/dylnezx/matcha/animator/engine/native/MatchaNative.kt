package com.dylnezx.matcha.animator.engine.native

import java.io.Closeable

/**
 * Single JNI entry-point to the optional Rust native core (`libmatcha_core.so`).
 *
 * All callers must guard native calls with [isAvailable] and keep pure-Kotlin fallbacks
 * so JVM/Robolectric tests and environments built without `cargo-ndk` continue to work.
 */
object MatchaNative {
    @JvmField
    val isAvailable: Boolean = try {
        System.loadLibrary("matcha_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    /**
     * Classical block-matching motion estimation over packed `ARGB_8888` pixel arrays.
     * Returns interleaved `[dx0, dy0, dx1, dy1, ...]` of length `(height / blockSize) * (width / blockSize) * 2`,
     * or `null` if inputs are invalid or native computation fails.
     */
    @JvmStatic
    external fun estimateMotionField(
        prev: IntArray,
        next: IntArray,
        width: Int,
        height: Int,
        blockSize: Int,
        searchRadius: Int
    ): IntArray?

    @JvmStatic
    external fun dspCreate(sampleRate: Int, channels: Int): Long

    @JvmStatic
    external fun dspProcessInPlace(handle: Long, interleaved: FloatArray, frameCount: Int)

    @JvmStatic
    external fun dspSetGain(handle: Long, gain: Float)

    @JvmStatic
    external fun dspReset(handle: Long)

    @JvmStatic
    external fun dspDestroy(handle: Long)

    /**
     * Computes single-sided Hann-windowed FFT magnitudes (`len = samples.size / 2 + 1`)
     * normalized so a full-scale sine yields ~1.0 (0 dBFS). Input length must be a power of two.
     */
    @JvmStatic
    external fun computeFftMagnitudes(samples: FloatArray): FloatArray?

    /**
     * Detects musical tempo in BPM from interleaved 16-bit PCM audio, or returns `0f`
     * if the buffer is too short (< 1.2s) or silent.
     */
    @JvmStatic
    external fun detectBpm(pcm: ShortArray, sampleRate: Int, channels: Int): Float
}

/**
 * Lifecycle-safe wrapper around an opaque native `DspChain` handle (`Box<DspChain>` in Rust).
 * Always call [close] (or use `.use { ... }`) to release native memory.
 */
class NativeDspSession(
    sampleRate: Int,
    channels: Int
) : Closeable {
    private var handle: Long = if (MatchaNative.isAvailable) {
        MatchaNative.dspCreate(sampleRate, channels)
    } else {
        0L
    }

    val isReady: Boolean
        get() = handle != 0L

    fun setGain(gain: Float) {
        val h = handle
        if (h != 0L) {
            MatchaNative.dspSetGain(h, gain)
        }
    }

    fun reset() {
        val h = handle
        if (h != 0L) {
            MatchaNative.dspReset(h)
        }
    }

    fun processInPlace(interleaved: FloatArray, frameCount: Int): Boolean {
        val h = handle
        if (h == 0L || frameCount <= 0) return false
        MatchaNative.dspProcessInPlace(h, interleaved, frameCount)
        return true
    }

    override fun close() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            MatchaNative.dspDestroy(h)
        }
    }
}
