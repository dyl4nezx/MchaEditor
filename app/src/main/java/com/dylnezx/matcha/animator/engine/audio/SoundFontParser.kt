package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

data class SoundFontPresetInfo(
    val name: String,
    val bank: Int,
    val presetNumber: Int,
    val index: Int
)

data class SoundFontNoteSample(
    val pcm: ShortArray,
    val sampleRate: Int,
    val rootKey: Int,
    val startLoop: Int,
    val endLoop: Int,
    val loopEnabled: Boolean,
    val pitchFactor: Float
)

data class SoundFontBank(
    val bankName: String,
    val presets: List<SoundFontPresetInfo>,
    val samplePool: ShortArray,
    private val presetZones: Map<Int, List<Sf2Zone>>
) {
    data class Sf2Zone(
        val keyLow: Int,
        val keyHigh: Int,
        val velLow: Int,
        val velHigh: Int,
        val sampleStart: Int,
        val sampleEnd: Int,
        val loopStart: Int,
        val loopEnd: Int,
        val sampleRate: Int,
        val rootKey: Int,
        val loopMode: Int,
        val correctionCents: Int
    )

    fun resolveSampleForNote(presetIndex: Int, midiNote: Int, velocity: Int = 100): SoundFontNoteSample? {
        val safePresetIdx = presetIndex.coerceIn(0, (presets.size - 1).coerceAtLeast(0))
        val zones = presetZones[safePresetIdx] ?: presetZones.values.firstOrNull() ?: return null
        val zone = zones.firstOrNull { midiNote in it.keyLow..it.keyHigh && velocity in it.velLow..it.velHigh }
            ?: zones.firstOrNull { midiNote in it.keyLow..it.keyHigh }
            ?: zones.firstOrNull()
            ?: return null

        val sStart = zone.sampleStart.coerceIn(0, samplePool.size)
        val sEnd = zone.sampleEnd.coerceIn(sStart, samplePool.size)
        if (sEnd <= sStart) return null

        val slice = samplePool.copyOfRange(sStart, sEnd)
        val relLoopStart = (zone.loopStart - sStart).coerceIn(0, slice.size - 1)
        val relLoopEnd = (zone.loopEnd - sStart).coerceIn(relLoopStart + 1, slice.size)
        val loopEnabled = (zone.loopMode == 1 || zone.loopMode == 3) && relLoopEnd > relLoopStart + 4
        val semitoneDelta = (midiNote - zone.rootKey) + (zone.correctionCents / 100.0)
        val pitchFactor = 2.0.pow(semitoneDelta / 12.0).toFloat()

        return SoundFontNoteSample(
            pcm = slice,
            sampleRate = zone.sampleRate.coerceAtLeast(8000),
            rootKey = zone.rootKey,
            startLoop = relLoopStart,
            endLoop = relLoopEnd,
            loopEnabled = loopEnabled,
            pitchFactor = pitchFactor
        )
    }
}

/**
 * Real RIFF/SF2 SoundFont (.sf2) binary parser supporting presets, key ranges,
 * root keys, loop points, and 16-bit sample pools, including the bundled built-in SF2 bank.
 */
object SoundFontParser {

    const val BUILT_IN_SF2_ASSET = "soundfonts/matcha_builtin.sf2"

    val BUILT_IN_PRESETS = listOf(
        "built_in://piano" to "Built-in Grand Piano",
        "built_in://epiano" to "Built-in Electric Rhodes",
        "built_in://bass" to "Built-in Synth Sub Bass",
        "built_in://drums" to "Built-in Standard Kit"
    )

    private val BUILT_IN_PRESET_INDICES = mapOf(
        "built_in://mchasf2" to 0,
        "built_in://piano" to 0,
        "built_in://epiano" to 4,
        "built_in://bass" to 38,
        "built_in://drums" to 128
    )

    @Volatile
    private var cachedBuiltInBank: SoundFontBank? = null

    fun isBuiltIn(uri: String): Boolean = uri.isBlank() || uri.startsWith("built_in://")

    fun builtInPresetIndex(uri: String): Int = BUILT_IN_PRESET_INDICES[uri] ?: 0

    fun builtInUriForPresetIndex(index: Int): String = when (index) {
        0 -> "built_in://piano"
        4 -> "built_in://epiano"
        38 -> "built_in://bass"
        128 -> "built_in://drums"
        else -> "built_in://mchasf2"
    }

    fun resolveEffectivePresetIndex(uri: String, presetIndex: Int): Int {
        if (presetIndex > 0) return presetIndex
        return if (isBuiltIn(uri)) builtInPresetIndex(uri) else presetIndex
    }

    /**
     * Resolves the effective SF2 preset index for an individual note event:
     * - Built-in MchaSF2 honors MIDI Ch 10 (channel 9) -> Standard Drum Kit (128)
     *   and per-note GM program numbers (0..127) for merged multi-channel MIDI layers.
     * - Falls back to the layer's selected preset index / legacy URI mapping.
     */
    fun resolvePresetForNote(
        uri: String,
        layerPresetIndex: Int,
        layerChannel: Int,
        noteChannel: Int,
        noteProgramNumber: Int?
    ): Int {
        if (!isBuiltIn(uri)) {
            return resolveEffectivePresetIndex(uri, layerPresetIndex)
        }
        val effectiveCh = if (noteChannel in 0..15) noteChannel else layerChannel
        if (effectiveCh == 9) return 128
        if (noteChannel in 0..15 && noteProgramNumber != null) {
            return noteProgramNumber.coerceIn(0, 127)
        }
        return resolveEffectivePresetIndex(uri, layerPresetIndex)
    }

    fun loadBuiltInBank(context: Context): SoundFontBank? {
        cachedBuiltInBank?.let { return it }
        synchronized(this) {
            cachedBuiltInBank?.let { return it }
            val parsed = try {
                context.assets.open(BUILT_IN_SF2_ASSET).use { stream ->
                    parseBytes(stream.readBytes())
                }
            } catch (_: IOException) {
                null
            }
            if (parsed != null) {
                cachedBuiltInBank = parsed
            }
            return parsed
        }
    }

    fun parseUri(context: Context, uriString: String): SoundFontBank? {
        if (isBuiltIn(uriString)) return loadBuiltInBank(context)
        return try {
            val uri = Uri.parse(uriString)
            val bytes = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                File(uri.path!!).readBytes()
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } ?: return null
            parseBytes(bytes)
        } catch (_: Exception) {
            null
        }
    }

    fun parseBytes(bytes: ByteArray): SoundFontBank? {
        if (bytes.size < 12) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (tag(bytes, 0) != "RIFF" || tag(bytes, 8) != "sfbk") return null

        var bankName = "SoundFont Bank"
        var smplBytesOffset = -1
        var smplBytesSize = 0
        val pdtaChunks = mutableMapOf<String, Pair<Int, Int>>()

        fun scanChunks(start: Int, end: Int) {
            var pos = start
            while (pos + 8 <= end) {
                val id = tag(bytes, pos)
                val size = (buf.getInt(pos + 4).toLong() and 0xFFFFFFFFL).toInt().coerceAtLeast(0)
                val bodyStart = pos + 8
                val bodyEnd = (bodyStart + size).coerceAtMost(end)
                if (id == "LIST" && bodyStart + 4 <= bodyEnd) {
                    val listType = tag(bytes, bodyStart)
                    scanChunks(bodyStart + 4, bodyEnd)
                    if (listType == "INFO" && bankName == "SoundFont Bank") {
                        // Already scanned subchunks below
                    }
                } else {
                    when (id) {
                        "INAM" -> {
                            bankName = readAsciiZ(bytes, bodyStart, bodyEnd - bodyStart).ifBlank { bankName }
                        }
                        "smpl" -> {
                            smplBytesOffset = bodyStart
                            smplBytesSize = bodyEnd - bodyStart
                        }
                        "phdr", "pbag", "pgen", "inst", "ibag", "igen", "shdr" -> {
                            pdtaChunks[id] = bodyStart to (bodyEnd - bodyStart)
                        }
                    }
                }
                val padded = size + (size and 1)
                val next = bodyStart + padded
                if (next <= pos || next > end) break
                pos = next
            }
        }

        scanChunks(12, bytes.size)

        if (smplBytesOffset < 0 || smplBytesSize < 2) return null
        val samplePool = ShortArray(smplBytesSize / 2) { i ->
            buf.getShort(smplBytesOffset + i * 2)
        }

        val phdr = pdtaChunks["phdr"] ?: return null
        val pbag = pdtaChunks["pbag"] ?: return null
        val pgen = pdtaChunks["pgen"] ?: return null
        val inst = pdtaChunks["inst"] ?: return null
        val ibag = pdtaChunks["ibag"] ?: return null
        val igen = pdtaChunks["igen"] ?: return null
        val shdr = pdtaChunks["shdr"] ?: return null

        // Parse sample headers (46 bytes each, last is EOP/EOS)
        data class RawShdr(
            val start: Int, val end: Int, val startLoop: Int, val endLoop: Int,
            val sampleRate: Int, val originalPitch: Int, val correction: Int
        )
        val shdrCount = (shdr.second / 46 - 1).coerceAtLeast(0)
        val samples = List(shdrCount) { idx ->
            val off = shdr.first + idx * 46
            RawShdr(
                start = buf.getInt(off + 20),
                end = buf.getInt(off + 24),
                startLoop = buf.getInt(off + 28),
                endLoop = buf.getInt(off + 32),
                sampleRate = buf.getInt(off + 36).coerceAtLeast(8000),
                originalPitch = (bytes[off + 40].toInt() and 0xFF).let { if (it > 127) 60 else it },
                correction = bytes[off + 41].toInt()
            )
        }

        fun readBagGenIndices(bagPair: Pair<Int, Int>): List<Int> {
            val count = bagPair.second / 4
            return List(count) { i -> buf.getShort(bagPair.first + i * 4).toInt() and 0xFFFF }
        }

        val pBagGenNdx = readBagGenIndices(pbag)
        val iBagGenNdx = readBagGenIndices(ibag)

        data class GenEntry(val oper: Int, val lo: Int, val hi: Int, val uVal: Int, val sVal: Int)
        fun readGens(genPair: Pair<Int, Int>, idxStart: Int, idxEnd: Int): List<GenEntry> {
            val maxGens = genPair.second / 4
            val clampedEnd = idxEnd.coerceIn(0, maxGens)
            val clampedStart = idxStart.coerceIn(0, clampedEnd)
            return (clampedStart until clampedEnd).map { g ->
                val off = genPair.first + g * 4
                val oper = buf.getShort(off).toInt() and 0xFFFF
                val lo = bytes[off + 2].toInt() and 0xFF
                val hi = bytes[off + 3].toInt() and 0xFF
                val uVal = buf.getShort(off + 2).toInt() and 0xFFFF
                val sVal = buf.getShort(off + 2).toInt()
                GenEntry(oper, lo, hi, uVal, sVal)
            }
        }

        // Parse instruments (22 bytes each, last is EOI)
        val instCount = (inst.second / 22 - 1).coerceAtLeast(0)
        val instBagStarts = List(instCount + 1) { i ->
            buf.getShort(inst.first + i * 22 + 20).toInt() and 0xFFFF
        }

        fun resolveInstZones(instIndex: Int): List<SoundFontBank.Sf2Zone> {
            if (instIndex !in 0 until instCount) return emptyList()
            val bagStart = instBagStarts[instIndex].coerceIn(0, iBagGenNdx.size - 1)
            val bagEnd = instBagStarts[instIndex + 1].coerceIn(bagStart, iBagGenNdx.size - 1)
            val zones = mutableListOf<SoundFontBank.Sf2Zone>()
            var globalKeyLow = 0
            var globalKeyHigh = 127
            var globalVelLow = 0
            var globalVelHigh = 127
            var globalRoot: Int? = null
            var globalLoopMode = 0

            for (b in bagStart until bagEnd) {
                val gens = readGens(igen, iBagGenNdx[b], iBagGenNdx[b + 1])
                var keyLow = globalKeyLow
                var keyHigh = globalKeyHigh
                var velLow = globalVelLow
                var velHigh = globalVelHigh
                var rootOverride = globalRoot
                var loopMode = globalLoopMode
                var sampleId: Int? = null

                for (g in gens) {
                    when (g.oper) {
                        43 -> { keyLow = g.lo; keyHigh = g.hi } // keyRange
                        44 -> { velLow = g.lo; velHigh = g.hi } // velRange
                        53 -> sampleId = g.uVal                  // sampleID
                        54 -> loopMode = g.uVal and 0x03         // sampleModes
                        58 -> if (g.sVal in 0..127) rootOverride = g.sVal // overridingRootKey
                    }
                }

                if (sampleId == null) {
                    // Global instrument zone
                    globalKeyLow = keyLow
                    globalKeyHigh = keyHigh
                    globalVelLow = velLow
                    globalVelHigh = velHigh
                    globalRoot = rootOverride
                    globalLoopMode = loopMode
                } else if (sampleId in samples.indices) {
                    val s = samples[sampleId]
                    zones.add(
                        SoundFontBank.Sf2Zone(
                            keyLow = keyLow,
                            keyHigh = keyHigh,
                            velLow = velLow,
                            velHigh = velHigh,
                            sampleStart = s.start,
                            sampleEnd = s.end,
                            loopStart = s.startLoop,
                            loopEnd = s.endLoop,
                            sampleRate = s.sampleRate,
                            rootKey = rootOverride ?: s.originalPitch,
                            loopMode = loopMode,
                            correctionCents = s.correction
                        )
                    )
                }
            }
            return zones
        }

        // Parse presets (38 bytes each, last is EOP)
        val presetCount = (phdr.second / 38 - 1).coerceAtLeast(0)
        if (presetCount <= 0) return null

        val presets = mutableListOf<SoundFontPresetInfo>()
        val presetZones = mutableMapOf<Int, List<SoundFontBank.Sf2Zone>>()

        for (p in 0 until presetCount) {
            val off = phdr.first + p * 38
            val nextOff = phdr.first + (p + 1) * 38
            val pName = readAsciiZ(bytes, off, 20).ifBlank { "Preset ${p + 1}" }
            val presetNum = buf.getShort(off + 20).toInt() and 0xFFFF
            val bankNum = buf.getShort(off + 22).toInt() and 0xFFFF
            val bagStart = (buf.getShort(off + 24).toInt() and 0xFFFF).coerceIn(0, pBagGenNdx.size - 1)
            val bagEnd = (buf.getShort(nextOff + 24).toInt() and 0xFFFF).coerceIn(bagStart, pBagGenNdx.size - 1)

            presets.add(SoundFontPresetInfo(pName, bankNum, presetNum, p))
            val resolvedForPreset = mutableListOf<SoundFontBank.Sf2Zone>()
            for (pb in bagStart until bagEnd) {
                val pGens = readGens(pgen, pBagGenNdx[pb], pBagGenNdx[pb + 1])
                var pKeyLow = 0
                var pKeyHigh = 127
                var instIdx: Int? = null
                for (g in pGens) {
                    when (g.oper) {
                        43 -> { pKeyLow = g.lo; pKeyHigh = g.hi }
                        41 -> instIdx = g.uVal // instrument
                    }
                }
                if (instIdx != null) {
                    resolveInstZones(instIdx).forEach { iz ->
                        val lo = maxOf(iz.keyLow, pKeyLow)
                        val hi = minOf(iz.keyHigh, pKeyHigh)
                        if (lo <= hi) {
                            resolvedForPreset.add(iz.copy(keyLow = lo, keyHigh = hi))
                        }
                    }
                }
            }
            if (resolvedForPreset.isNotEmpty()) {
                presetZones[p] = resolvedForPreset
            }
        }

        if (presetZones.isEmpty() && samples.isNotEmpty()) {
            // Fallback single-sample mapping if preset bag lacked explicit inst linkage
            val s = samples.first()
            presetZones[0] = listOf(
                SoundFontBank.Sf2Zone(
                    keyLow = 0, keyHigh = 127, velLow = 0, velHigh = 127,
                    sampleStart = s.start, sampleEnd = s.end,
                    loopStart = s.startLoop, loopEnd = s.endLoop,
                    sampleRate = s.sampleRate, rootKey = s.originalPitch,
                    loopMode = 0, correctionCents = s.correction
                )
            )
        }

        return SoundFontBank(
            bankName = bankName,
            presets = presets,
            samplePool = samplePool,
            presetZones = presetZones
        )
    }

    private fun tag(bytes: ByteArray, offset: Int): String {
        if (offset + 4 > bytes.size) return ""
        return String(bytes, offset, 4, Charsets.US_ASCII)
    }

    private fun readAsciiZ(bytes: ByteArray, offset: Int, maxLen: Int): String {
        val end = (offset + maxLen).coerceAtMost(bytes.size)
        var zeroIdx = end
        for (i in offset until end) {
            if (bytes[i] == 0.toByte()) {
                zeroIdx = i
                break
            }
        }
        return String(bytes, offset, (zeroIdx - offset).coerceAtLeast(0), Charsets.US_ASCII).trim()
    }
}
