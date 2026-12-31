package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.floor

/**
 * Parsed MatchaSynthDraw VST2 FXP chunk preset (FPCh, fxID = "MtsD").
 *
 * Binary layout (8,308 bytes):
 * - 0..60: Big-endian FXP header (`CcnK`, byteSize, `FPCh`, version, `MtsD`, fxVersion, numPrograms=14, prgName[28], chunkSize)
 * - 60..116: 14 little-endian IEEE 754 float32 synth parameters matching [MchaSDrawParams] field order
 * - 116..8308: 2048 little-endian IEEE 754 float32 single-cycle wavetable samples
 */
data class MchaSDrawFxpPreset(
    val id: String,
    val name: String,
    val fileName: String,
    val params: MchaSDrawParams,
    val wavetableUi: List<Float>
) {
    fun applyTo(layer: MidiNoteLayer): MidiNoteLayer {
        return layer.copy(
            drawWavetable = wavetableUi,
            drawAttack = params.attack,
            drawDecay = params.decay,
            drawSustain = params.sustain,
            drawRelease = params.release,
            drawCutoff = params.cutoff,
            drawReso = params.reso,
            drawUnison = params.unison,
            drawDetune = params.detune,
            drawVibRate = params.vibRate,
            drawVibDep = params.vibDep,
            drawDlyTime = params.dlyTime,
            drawDlyMix = params.dlyMix,
            drawGlide = params.glide,
            drawVolume = params.volume
        )
    }

    fun matchesLayer(layer: MidiNoteLayer, epsilon: Float = 0.002f): Boolean {
        if (abs(layer.drawAttack - params.attack) > epsilon) return false
        if (abs(layer.drawDecay - params.decay) > epsilon) return false
        if (abs(layer.drawSustain - params.sustain) > epsilon) return false
        if (abs(layer.drawRelease - params.release) > epsilon) return false
        if (abs(layer.drawCutoff - params.cutoff) > epsilon) return false
        if (abs(layer.drawReso - params.reso) > epsilon) return false
        if (abs(layer.drawUnison - params.unison) > epsilon) return false
        if (abs(layer.drawDetune - params.detune) > epsilon) return false
        if (abs(layer.drawVibRate - params.vibRate) > epsilon) return false
        if (abs(layer.drawVibDep - params.vibDep) > epsilon) return false
        if (abs(layer.drawDlyTime - params.dlyTime) > epsilon) return false
        if (abs(layer.drawDlyMix - params.dlyMix) > epsilon) return false
        if (abs(layer.drawGlide - params.glide) > epsilon) return false
        if (abs(layer.drawVolume - params.volume) > epsilon) return false
        if (layer.drawWavetable.size != wavetableUi.size) return false
        val step = (wavetableUi.size / 8).coerceAtLeast(1)
        for (i in wavetableUi.indices step step) {
            if (abs(layer.drawWavetable[i] - wavetableUi[i]) > 0.01f) return false
        }
        return true
    }
}

object MchaSDrawPresetLibrary {
    const val ASSET_DIR = "mchasdraw_presets"
    const val FXP_HEADER_SIZE = 60
    const val PARAM_COUNT = 14
    const val TABLE_SIZE = MchaSDrawEngine.TABLE_SIZE
    const val EXPECTED_PAYLOAD_BYTES = (PARAM_COUNT + TABLE_SIZE) * 4
    const val EXPECTED_FILE_SIZE = FXP_HEADER_SIZE + EXPECTED_PAYLOAD_BYTES

    val PRESET_FILES = listOf(
        "Default.fxp",
        "Accordion.fxp",
        "Brass.fxp",
        "Guitar.fxp",
        "Piano.fxp",
        "Stringpad.fxp"
    )

    @Volatile
    private var cachedPresets: List<MchaSDrawFxpPreset>? = null

    fun parseFxpBytes(
        bytes: ByteArray,
        fileName: String,
        fallbackName: String = fileName.removeSuffix(".fxp")
    ): MchaSDrawFxpPreset {
        require(bytes.size >= EXPECTED_FILE_SIZE) {
            "FXP file '$fileName' is too small: ${bytes.size} bytes (expected at least $EXPECTED_FILE_SIZE)"
        }

        val header = ByteBuffer.wrap(bytes, 0, FXP_HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
        val magic = header.readAscii(4)
        require(magic == "CcnK") { "Invalid FXP magic '$magic' in '$fileName'" }

        header.int // byteSize
        val fxMagic = header.readAscii(4)
        require(fxMagic == "FPCh") { "Unsupported FXP chunk type '$fxMagic' in '$fileName' (expected FPCh)" }

        header.int // version
        val fxId = header.readAscii(4)
        require(fxId == "MtsD") { "Unexpected plugin ID '$fxId' in '$fileName' (expected MtsD)" }

        header.int // fxVersion
        val numPrograms = header.int
        require(numPrograms == PARAM_COUNT) {
            "Unexpected parameter count $numPrograms in '$fileName' (expected $PARAM_COUNT)"
        }

        val rawNameBytes = ByteArray(28)
        header.get(rawNameBytes)
        val nullIdx = rawNameBytes.indexOf(0.toByte()).let { if (it >= 0) it else rawNameBytes.size }
        val parsedName = String(rawNameBytes, 0, nullIdx, StandardCharsets.US_ASCII).trim()
        val displayName = parsedName.ifEmpty { fallbackName }

        val chunkSize = header.int
        require(chunkSize >= EXPECTED_PAYLOAD_BYTES) {
            "FXP chunk size $chunkSize is smaller than required $EXPECTED_PAYLOAD_BYTES bytes in '$fileName'"
        }

        val payload = ByteBuffer.wrap(bytes, FXP_HEADER_SIZE, EXPECTED_PAYLOAD_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)

        fun nextUnitFloat(): Float {
            val v = payload.float
            return if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        }

        val attack = nextUnitFloat()
        val decay = nextUnitFloat()
        val sustain = nextUnitFloat()
        val release = nextUnitFloat()
        val cutoff = nextUnitFloat()
        val reso = nextUnitFloat()
        val unison = nextUnitFloat()
        val detune = nextUnitFloat()
        val vibRate = nextUnitFloat()
        val vibDep = nextUnitFloat()
        val dlyTime = nextUnitFloat()
        val dlyMix = nextUnitFloat()
        val glide = nextUnitFloat()
        val volume = nextUnitFloat()

        val table2048 = FloatArray(TABLE_SIZE) {
            val s = payload.float
            if (s.isFinite()) s.coerceIn(-1f, 1f) else 0f
        }

        val id = fileName.removeSuffix(".fxp")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')

        return MchaSDrawFxpPreset(
            id = id,
            name = displayName,
            fileName = fileName,
            params = MchaSDrawParams(
                table2048 = table2048,
                attack = attack,
                decay = decay,
                sustain = sustain,
                release = release,
                cutoff = cutoff,
                reso = reso,
                unison = unison,
                detune = detune,
                vibRate = vibRate,
                vibDep = vibDep,
                dlyTime = dlyTime,
                dlyMix = dlyMix,
                glide = glide,
                volume = volume
            ),
            wavetableUi = resampleToUi(table2048, MchaSDrawEngine.UI_TABLE_SIZE)
        )
    }

    fun resampleToUi(
        table2048: FloatArray,
        targetSize: Int = MchaSDrawEngine.UI_TABLE_SIZE
    ): List<Float> {
        if (table2048.isEmpty()) {
            return MchaSDrawEngine.generatePreset(MchaSDrawPreset.SINE, targetSize)
        }
        val n = table2048.size
        val outSize = targetSize.coerceIn(8, TABLE_SIZE)
        return List(outSize) { i ->
            val pos = (i.toDouble() / outSize.toDouble()) * n.toDouble()
            val i0 = floor(pos).toInt() % n
            val i1 = (i0 + 1) % n
            val frac = (pos - floor(pos)).toFloat()
            val s0 = table2048[i0]
            val s1 = table2048[i1]
            (s0 + (s1 - s0) * frac).coerceIn(-1f, 1f)
        }
    }

    fun loadBuiltInPresets(context: Context): List<MchaSDrawFxpPreset> {
        cachedPresets?.let { return it }
        synchronized(this) {
            cachedPresets?.let { return it }
            val loaded = PRESET_FILES.mapNotNull { fileName ->
                try {
                    context.assets.open("$ASSET_DIR/$fileName").use { stream ->
                        parseFxpBytes(stream.readBytes(), fileName)
                    }
                } catch (_: IOException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            if (loaded.isNotEmpty()) {
                cachedPresets = loaded
            }
            return loaded
        }
    }

    private fun ByteBuffer.readAscii(length: Int): String {
        val buf = ByteArray(length)
        get(buf)
        return String(buf, StandardCharsets.US_ASCII)
    }
}
