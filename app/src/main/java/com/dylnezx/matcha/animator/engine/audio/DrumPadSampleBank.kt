package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.content.res.AssetManager
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

data class DrumSampleRef(
    val label: String,
    val assetPath: String
)

data class DrumSampleData(
    val samples: FloatArray,
    val sampleRate: Int
)

/**
 * Loads, parses, and caches the CC0 one-shot WAV drum samples from
 * https://github.com/Boochi44/free-drum-samples bundled under
 * assets/drumpad_samples/.
 */
object DrumPadSampleBank {
    private const val ASSET_ROOT = "drumpad_samples"

    @Volatile
    private var assetManager: AssetManager? = null

    private val cache = ConcurrentHashMap<String, DrumSampleData>()

    // 41 unique canonical WAV files mapped cleanly across the 3 kits x 8 pads.
    private val kitPadCatalog: Map<DrumPadKit, List<List<DrumSampleRef>>> = mapOf(
        DrumPadKit.HARD_TRAP to listOf(
            // 0: Kick
            listOf(
                DrumSampleRef("Hard Kick 1", "01-hard-trap/kicks/hard-kick-01.wav"),
                DrumSampleRef("Hard Kick 2", "01-hard-trap/kicks/hard-kick-02.wav"),
                DrumSampleRef("Hard Kick 3", "01-hard-trap/kicks/hard-kick-03.wav")
            ),
            // 1: Snare
            listOf(
                DrumSampleRef("Hard Snare 1", "01-hard-trap/snares/hard-snare-01.wav"),
                DrumSampleRef("Hard Snare 2", "01-hard-trap/snares/hard-snare-02.wav"),
                DrumSampleRef("Hard Snare 3", "01-hard-trap/snares/hard-snare-03.wav")
            ),
            // 2: Clap
            listOf(
                DrumSampleRef("Trap Clap", "01-hard-trap/claps/clap-01.wav")
            ),
            // 3: Closed HH
            listOf(
                DrumSampleRef("Closed Hat", "01-hard-trap/hi-hats/hi-hat-closed-01.wav")
            ),
            // 4: Open HH
            listOf(
                DrumSampleRef("Open Hat", "01-hard-trap/open-hats/open-hat-01.wav")
            ),
            // 5: 808 Bass
            listOf(
                DrumSampleRef("808 Dist", "01-hard-trap/808s/808-bass-dist.wav"),
                DrumSampleRef("808 Sub", "01-hard-trap/808s/808-bass-sub.wav")
            ),
            // 6: FX Cymbal
            listOf(
                DrumSampleRef("FX Cymbal", "01-hard-trap/fx/fx-cymbal.wav")
            ),
            // 7: Perc
            listOf(
                DrumSampleRef("Cowbell", "01-hard-trap/percs/perc-cowbell.wav"),
                DrumSampleRef("Low Tom", "01-hard-trap/percs/perc-low-tom.wav"),
                DrumSampleRef("Rimshot", "01-hard-trap/percs/perc-rimshot.wav")
            )
        ),
        DrumPadKit.BOUNCE to listOf(
            // 0: Kick
            listOf(
                DrumSampleRef("Bounce Kick 1", "02-bounce/kicks/bounce-kick-01.wav"),
                DrumSampleRef("Bounce Kick 2", "02-bounce/kicks/bounce-kick-02.wav"),
                DrumSampleRef("Bounce Kick 3", "02-bounce/kicks/bounce-kick-03.wav")
            ),
            // 1: Snare (bounce-snare-02 is byte-identical to 01-hard-trap/snares/hard-snare-03.wav)
            listOf(
                DrumSampleRef("Bounce Snare 1", "02-bounce/snares/bounce-snare-01.wav"),
                DrumSampleRef("Bounce Snare 2", "01-hard-trap/snares/hard-snare-03.wav"),
                DrumSampleRef("Bounce Snare 3", "02-bounce/snares/bounce-snare-03.wav")
            ),
            // 2: Clap
            listOf(
                DrumSampleRef("Bounce Clap", "02-bounce/claps/clap-01.wav")
            ),
            // 3: Closed HH (byte-identical to 01-hard-trap/hi-hats/hi-hat-closed-01.wav)
            listOf(
                DrumSampleRef("Closed Hat", "01-hard-trap/hi-hats/hi-hat-closed-01.wav")
            ),
            // 4: Open HH
            listOf(
                DrumSampleRef("Open Hat", "02-bounce/open-hats/open-hat-01.wav")
            ),
            // 5: 808 Bass
            listOf(
                DrumSampleRef("808 Long", "02-bounce/808s/808-bass-long.wav"),
                DrumSampleRef("808 Punch", "02-bounce/808s/808-bass-punch.wav")
            ),
            // 6: FX Cymbal
            listOf(
                DrumSampleRef("FX Cymbal", "02-bounce/fx/fx-cymbal.wav")
            ),
            // 7: Perc
            listOf(
                DrumSampleRef("Low Tom", "02-bounce/percs/perc-low-tom.wav"),
                DrumSampleRef("High Tom", "02-bounce/percs/perc-high-tom.wav")
            )
        ),
        DrumPadKit.SOULFUL_VINTAGE to listOf(
            // 0: Kick
            listOf(
                DrumSampleRef("Vintage Kick 1", "03-soulful-vintage/kicks/vintage-kick-01.wav"),
                DrumSampleRef("Vintage Kick 2", "03-soulful-vintage/kicks/vintage-kick-02.wav"),
                DrumSampleRef("Vintage Kick 3", "03-soulful-vintage/kicks/vintage-kick-03.wav")
            ),
            // 1: Snare
            listOf(
                DrumSampleRef("Vintage Snare 1", "03-soulful-vintage/snares/vintage-snare-01.wav"),
                DrumSampleRef("Vintage Snare 2", "03-soulful-vintage/snares/vintage-snare-02.wav"),
                DrumSampleRef("Vintage Snare 3", "03-soulful-vintage/snares/vintage-snare-03.wav")
            ),
            // 2: Clap
            listOf(
                DrumSampleRef("Vintage Clap", "03-soulful-vintage/claps/vintage-clap-01.wav")
            ),
            // 3: Closed HH
            listOf(
                DrumSampleRef("Lo-Fi Hat", "03-soulful-vintage/hi-hats/ch-lofi.wav")
            ),
            // 4: Open HH
            listOf(
                DrumSampleRef("Lo-Fi Open Hat", "03-soulful-vintage/open-hats/oh00-lofi.wav")
            ),
            // 5: 808 Bass
            listOf(
                DrumSampleRef("Lo-Fi 808", "03-soulful-vintage/808s/808-bass-lofi.wav")
            ),
            // 6: FX Cymbal
            listOf(
                DrumSampleRef("Lo-Fi Cymbal", "03-soulful-vintage/fx/fx-cymbal.wav")
            ),
            // 7: Perc
            listOf(
                DrumSampleRef("Maraca", "03-soulful-vintage/percs/perc-maraca.wav"),
                DrumSampleRef("Low Tom", "03-soulful-vintage/percs/perc-low-tom.wav"),
                DrumSampleRef("High Tom", "03-soulful-vintage/percs/perc-high-tom.wav")
            )
        )
    )

    fun init(context: Context) {
        assetManager = context.applicationContext.assets
    }

    fun samplesForPad(kit: DrumPadKit, padIndex: Int): List<DrumSampleRef> {
        val pads = kitPadCatalog[kit] ?: kitPadCatalog.getValue(DrumPadKit.HARD_TRAP)
        return pads[padIndex.coerceIn(0, pads.lastIndex)]
    }

    fun allAssetPaths(): Set<String> =
        kitPadCatalog.values.flatten().flatten().mapTo(LinkedHashSet()) { it.assetPath }

    fun selectedRef(kit: DrumPadKit, padIndex: Int, sampleIndex: Int): DrumSampleRef {
        val options = samplesForPad(kit, padIndex)
        return options[sampleIndex.coerceIn(0, options.lastIndex)]
    }

    fun getSample(kit: DrumPadKit, padIndex: Int, sampleIndex: Int = 0): DrumSampleData? {
        val ref = selectedRef(kit, padIndex, sampleIndex)
        return loadByAssetPath(ref.assetPath)
    }

    fun preloadKit(context: Context, kit: DrumPadKit) {
        init(context)
        for (padIdx in 0 until DrumPadEngine.PAD_COUNT) {
            for (ref in samplesForPad(kit, padIdx)) {
                loadByAssetPath(ref.assetPath)
            }
        }
    }

    fun loadByAssetPath(relativePath: String): DrumSampleData? {
        cache[relativePath]?.let { return it }
        val am = assetManager ?: return null
        val fullPath = "$ASSET_ROOT/$relativePath"
        val loaded = try {
            am.open(fullPath).use { stream ->
                parseWavBytes(stream.readBytes())
            }
        } catch (_: IOException) {
            null
        }
        if (loaded != null) {
            cache[relativePath] = loaded
        }
        return loaded
    }

    fun clearCache() {
        cache.clear()
    }

    /**
     * Parses a standard RIFF/WAVE PCM (16-bit or 24-bit integer) byte array into normalized mono floats.
     */
    fun parseWavBytes(bytes: ByteArray): DrumSampleData? {
        if (bytes.size < 44) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (readTag(bytes, 0) != "RIFF" || readTag(bytes, 8) != "WAVE") return null

        var audioFormat = 0
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = readTag(bytes, pos)
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 0) break
            val payloadStart = pos + 8
            val available = (bytes.size - payloadStart).coerceAtLeast(0)
            val safeSize = chunkSize.coerceAtMost(available)

            when (id) {
                "fmt " -> if (safeSize >= 16) {
                    audioFormat = buf.getShort(payloadStart).toInt() and 0xFFFF
                    channels = buf.getShort(payloadStart + 2).toInt() and 0xFFFF
                    sampleRate = buf.getInt(payloadStart + 4)
                    bitsPerSample = buf.getShort(payloadStart + 14).toInt() and 0xFFFF
                }
                "data" -> {
                    dataOffset = payloadStart
                    dataSize = safeSize
                }
            }
            // RIFF chunks are padded to even byte boundaries
            val step = chunkSize.toLong() + (chunkSize and 1).toLong()
            val next = payloadStart.toLong() + step
            if (next > Int.MAX_VALUE || next <= pos) break
            pos = next.toInt()
        }

        if (audioFormat != 1 || channels !in 1..2 || sampleRate <= 0 || dataOffset < 0 || dataSize <= 0) {
            return null
        }

        val bytesPerSample = when (bitsPerSample) {
            16 -> 2
            24 -> 3
            else -> return null
        }
        val frameSize = bytesPerSample * channels
        val frameCount = dataSize / frameSize
        if (frameCount <= 0) return null

        val out = FloatArray(frameCount)
        var readPos = dataOffset
        if (bitsPerSample == 16) {
            for (i in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until channels) {
                    sum += buf.getShort(readPos).toFloat() / 32768f
                    readPos += 2
                }
                out[i] = sum / channels
            }
        } else {
            for (i in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until channels) {
                    val b0 = bytes[readPos].toInt() and 0xFF
                    val b1 = bytes[readPos + 1].toInt() and 0xFF
                    val b2 = bytes[readPos + 2].toInt()
                    val v = (b2 shl 16) or (b1 shl 8) or b0
                    sum += v / 8388608f
                    readPos += 3
                }
                out[i] = sum / channels
            }
        }
        return DrumSampleData(samples = out, sampleRate = sampleRate)
    }

    private fun readTag(bytes: ByteArray, offset: Int): String =
        if (offset + 4 <= bytes.size) {
            String(bytes, offset, 4, Charsets.US_ASCII)
        } else {
            ""
        }
}
