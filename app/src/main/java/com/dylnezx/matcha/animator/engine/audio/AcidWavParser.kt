package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class AcidWavInfo(
    val isWav: Boolean = false,
    val isAcidized: Boolean = false,
    val acidBpm: Float = 0f,
    val numBeats: Int = 0,
    val rootNote: Int = 60,
    val isOneShot: Boolean = false,
    val meterNumerator: Int = 4,
    val meterDenominator: Int = 4,
    val sampleRate: Int = 44100,
    val channelCount: Int = 2,
    val bitsPerSample: Int = 16,
    val durationMs: Long = 0L
)

/**
 * Parses RIFF/WAVE headers including Sony/ACID `acid` chunk and `smpl` chunk,
 * and decodes PCM WAV payloads directly into 16-bit ShortArray.
 */
object AcidWavParser {

    fun inspectUri(context: Context, uri: Uri): AcidWavInfo {
        return try {
            readUriBytes(context, uri)?.let { parseHeader(it) } ?: AcidWavInfo()
        } catch (_: Exception) {
            AcidWavInfo()
        }
    }

    fun decodeWavUri(context: Context, uri: Uri): Pair<AcidWavInfo, DecodedAudio?> {
        val bytes = readUriBytes(context, uri) ?: return AcidWavInfo() to null
        val info = parseHeader(bytes)
        if (!info.isWav) return info to null
        val decoded = decodeWavBytes(bytes)
        return info to decoded
    }

    private fun readUriBytes(context: Context, uri: Uri): ByteArray? {
        return try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                File(uri.path!!).readBytes()
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun readStreamBytes(stream: InputStream): ByteArray = stream.readBytes()

    fun parseHeader(bytes: ByteArray): AcidWavInfo {
        if (bytes.size < 12) return AcidWavInfo()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (readTag(bytes, 0) != "RIFF" || readTag(bytes, 8) != "WAVE") {
            return AcidWavInfo()
        }

        var sampleRate = 44100
        var channels = 2
        var bitsPerSample = 16
        var dataByteSize = 0

        var hasAcidChunk = false
        var acidProps = 0
        var rootNote = 60
        var numBeats = 0
        var meterDenom = 4
        var meterNum = 4
        var acidTempo = 0f
        var smplRootNote: Int? = null

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = readTag(bytes, pos)
            val chunkSize = buf.getInt(pos + 4).toLong() and 0xFFFFFFFFL
            val dataStart = pos + 8
            val available = (bytes.size - dataStart).coerceAtLeast(0)
            val actualSize = chunkSize.coerceAtMost(available.toLong()).toInt()

            when (chunkId) {
                "fmt " -> {
                    if (actualSize >= 16) {
                        channels = buf.getShort(dataStart + 2).toInt() and 0xFFFF
                        sampleRate = buf.getInt(dataStart + 4)
                        bitsPerSample = buf.getShort(dataStart + 14).toInt() and 0xFFFF
                    }
                }
                "data" -> {
                    dataByteSize = actualSize
                }
                "acid" -> {
                    if (actualSize >= 24) {
                        hasAcidChunk = true
                        acidProps = buf.getInt(dataStart)
                        val rNote = buf.getShort(dataStart + 4).toInt() and 0xFFFF
                        if (rNote in 0..127) rootNote = rNote
                        numBeats = buf.getInt(dataStart + 12)
                        meterDenom = (buf.getShort(dataStart + 16).toInt() and 0xFFFF).coerceAtLeast(1)
                        meterNum = (buf.getShort(dataStart + 18).toInt() and 0xFFFF).coerceAtLeast(1)
                        val rawTempo = buf.getFloat(dataStart + 20)
                        if (rawTempo.isFinite() && rawTempo in 20f..350f) {
                            acidTempo = rawTempo
                        }
                    }
                }
                "smpl" -> {
                    if (actualSize >= 16) {
                        val unity = buf.getInt(dataStart + 12)
                        if (unity in 0..127) smplRootNote = unity
                    }
                }
            }

            val paddedSize = chunkSize + (chunkSize and 1L)
            val nextPos = dataStart.toLong() + paddedSize
            if (nextPos <= pos || nextPos > bytes.size) break
            pos = nextPos.toInt()
        }

        val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
        val totalFrames = if (channels > 0 && dataByteSize > 0) {
            dataByteSize / (channels * bytesPerSample)
        } else 0
        val durationMs = if (sampleRate > 0 && totalFrames > 0) {
            (totalFrames * 1000L) / sampleRate
        } else 0L

        // Fallback tempo inference from ACID numBeats & duration if tempo field wasn't written explicitly
        val effectiveTempo = if (acidTempo > 0f) {
            acidTempo
        } else if (hasAcidChunk && numBeats > 0 && durationMs > 0L) {
            val calc = (numBeats * 60000f) / durationMs.toFloat()
            if (calc in 20f..350f) calc else 0f
        } else {
            0f
        }

        val isOneShot = (acidProps and 0x01) != 0
        val resolvedRoot = if (hasAcidChunk && (acidProps and 0x02) != 0) rootNote else (smplRootNote ?: rootNote)
        val isAcidized = hasAcidChunk && effectiveTempo > 0f && !isOneShot

        return AcidWavInfo(
            isWav = true,
            isAcidized = isAcidized,
            acidBpm = effectiveTempo,
            numBeats = numBeats,
            rootNote = resolvedRoot.coerceIn(0, 127),
            isOneShot = isOneShot,
            meterNumerator = meterNum,
            meterDenominator = meterDenom,
            sampleRate = sampleRate.coerceAtLeast(8000),
            channelCount = channels.coerceIn(1, 2),
            bitsPerSample = bitsPerSample,
            durationMs = durationMs
        )
    }

    fun decodeWavBytes(bytes: ByteArray): DecodedAudio? {
        if (bytes.size < 12) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (readTag(bytes, 0) != "RIFF" || readTag(bytes, 8) != "WAVE") return null

        var audioFormat = 1
        var channels = 2
        var sampleRate = 44100
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = readTag(bytes, pos)
            val chunkSize = buf.getInt(pos + 4).toLong() and 0xFFFFFFFFL
            val dataStart = pos + 8
            val available = (bytes.size - dataStart).coerceAtLeast(0)
            val actualSize = chunkSize.coerceAtMost(available.toLong()).toInt()

            if (chunkId == "fmt " && actualSize >= 16) {
                audioFormat = buf.getShort(dataStart).toInt() and 0xFFFF
                channels = (buf.getShort(dataStart + 2).toInt() and 0xFFFF).coerceIn(1, 2)
                sampleRate = buf.getInt(dataStart + 4).coerceAtLeast(8000)
                bitsPerSample = buf.getShort(dataStart + 14).toInt() and 0xFFFF
            } else if (chunkId == "data") {
                dataOffset = dataStart
                dataSize = actualSize
            }

            val paddedSize = chunkSize + (chunkSize and 1L)
            val nextPos = dataStart.toLong() + paddedSize
            if (nextPos <= pos || nextPos > bytes.size) break
            pos = nextPos.toInt()
        }

        if (dataOffset < 0 || dataSize <= 0) return null

        val pcm: ShortArray = when {
            audioFormat == 1 && bitsPerSample == 16 -> {
                val count = dataSize / 2
                ShortArray(count) { i -> buf.getShort(dataOffset + i * 2) }
            }
            audioFormat == 1 && bitsPerSample == 8 -> {
                ShortArray(dataSize) { i ->
                    val unsigned = bytes[dataOffset + i].toInt() and 0xFF
                    ((unsigned - 128) shl 8).toShort()
                }
            }
            audioFormat == 1 && bitsPerSample == 24 -> {
                val count = dataSize / 3
                ShortArray(count) { i ->
                    val idx = dataOffset + i * 3
                    val b1 = bytes[idx + 1].toInt() and 0xFF
                    val b2 = bytes[idx + 2].toInt() // signed
                    ((b2 shl 8) or b1).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
            audioFormat == 3 && bitsPerSample == 32 -> {
                val count = dataSize / 4
                ShortArray(count) { i ->
                    val f = buf.getFloat(dataOffset + i * 4).coerceIn(-1f, 1f)
                    (f * 32767f).toInt().toShort()
                }
            }
            else -> return null
        }

        return DecodedAudio(pcm, sampleRate, channels)
    }

    private fun readTag(bytes: ByteArray, offset: Int): String {
        if (offset + 4 > bytes.size) return ""
        return String(bytes, offset, 4, Charsets.US_ASCII)
    }
}
