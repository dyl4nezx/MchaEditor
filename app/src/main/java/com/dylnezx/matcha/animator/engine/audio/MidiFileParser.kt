package com.dylnezx.matcha.animator.engine.audio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.dylnezx.matcha.animator.data.model.MidiNoteEvent
import com.dylnezx.matcha.animator.data.model.SamplerMode
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.round

data class ParsedMidiTrack(
    val trackIndex: Int,
    val name: String,
    val channel: Int,
    val programNumber: Int?,
    val notes: List<MidiNoteEvent>,
    val leadingSilenceBeats: Float = 0f,
    val eotBeat: Float = 0f,
    val beatsPerBar: Int = 4,
    val loopLengthBeats: Float = 0f
) {
    val lastNoteEndBeat: Float
        get() = notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f

    val trailingRestBeats: Float
        get() = (totalBeats - lastNoteEndBeat).coerceAtLeast(0f)

    val totalBeats: Float
        get() = when {
            loopLengthBeats > 0.01f -> loopLengthBeats
            else -> MidiFileParser.computeLoopLengthBeats(
                lastNoteEndBeat = lastNoteEndBeat,
                eotBeat = eotBeat,
                beatsPerBar = beatsPerBar
            )
        }
}

data class ParsedMidiFile(
    val fileName: String,
    val format: Int,
    val ticksPerQuarterNote: Int,
    val detectedBpm: Float,
    val tracks: List<ParsedMidiTrack>,
    val beatsPerBar: Int = 4,
    val globalLeadingSilenceBeats: Float = 0f,
    val fileEndBeats: Float = 0f
) {
    val allMergedNotes: List<MidiNoteEvent>
        get() = tracks.flatMap { track ->
            val shift = (track.leadingSilenceBeats - globalLeadingSilenceBeats).coerceAtLeast(0f)
            track.notes.map { n -> n.copy(startBeat = (n.startBeat + shift).coerceAtLeast(0f)) }
        }.sortedWith(compareBy<MidiNoteEvent> { it.startBeat }.thenBy { it.midiNote })

    val mergedLoopLengthBeats: Float
        get() {
            val merged = allMergedNotes
            val lastEnd = merged.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f
            val effectiveEot = max(fileEndBeats, tracks.maxOfOrNull {
                val shift = (it.leadingSilenceBeats - globalLeadingSilenceBeats).coerceAtLeast(0f)
                shift + it.eotBeat
            } ?: lastEnd)
            return MidiFileParser.computeLoopLengthBeats(
                lastNoteEndBeat = lastEnd,
                eotBeat = effectiveEot,
                beatsPerBar = beatsPerBar
            )
        }

    val totalBeats: Float
        get() = mergedLoopLengthBeats

    fun trackTimelineOffsetBeats(track: ParsedMidiTrack): Float {
        return (track.leadingSilenceBeats - globalLeadingSilenceBeats).coerceAtLeast(0f)
    }
}

data class MidiChannelInstrumentMapping(
    val channel: Int,
    val isDrumChannel: Boolean,
    val samplerMode: SamplerMode,
    val soundFontUri: String,
    val soundFontPresetIndex: Int,
    val soundFontName: String,
    val drumKit: DrumPadKit,
    val displayLabel: String
)

/**
 * Pure Kotlin Standard MIDI File (.mid / .midi) parser supporting SMF Formats 0, 1, and 2,
 * running status, variable-length delta times, tempo meta events, track names, per-channel
 * program changes, and automatic channel splitting for multi-channel tracks.
 */
object MidiFileParser {

    private data class ActiveNote(
        val channel: Int,
        val midiNote: Int,
        val startTick: Long,
        val velocity: Int,
        val programNumber: Int?
    )

    fun resolveDisplayName(context: Context, uri: Uri, fallback: String = "MIDI Track.mid"): String {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: fallback
        } catch (_: Exception) {
            fallback
        }
    }

    fun parseUri(context: Context, uri: Uri): ParsedMidiFile? {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (total < 16 * 1024 * 1024) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    total += read
                }
                out.toByteArray()
            } ?: return null
            val name = resolveDisplayName(context, uri)
            parseBytes(bytes, name)
        } catch (_: Exception) {
            null
        }
    }

    fun parseBytes(bytes: ByteArray, fileName: String = "Imported MIDI"): ParsedMidiFile? {
        if (bytes.size < 14) return null

        // Locate MThd header (handles raw SMF or RIFF RMID-wrapped .mid files)
        var pos = findChunk(bytes, "MThd", 0)
        if (pos < 0 || pos + 14 > bytes.size) return null

        val headerLength = readInt32BE(bytes, pos + 4)
        if (headerLength < 6 || pos + 8 + headerLength > bytes.size) return null

        val format = readUInt16BE(bytes, pos + 8)
        val numTracks = readUInt16BE(bytes, pos + 10)
        val division = readUInt16BE(bytes, pos + 12)

        val isSmpte = (division and 0x8000) != 0
        val tpqn: Int
        val smpteTicksPerSec: Double?
        if (!isSmpte) {
            tpqn = (division and 0x7FFF).coerceAtLeast(1)
            smpteTicksPerSec = null
        } else {
            val rawFps = ((division ushr 8) and 0xFF).toByte().toInt()
            val fps = when (-rawFps) {
                24 -> 24.0
                25 -> 25.0
                29 -> 29.97
                30 -> 30.0
                else -> 30.0
            }
            val subFrames = (division and 0xFF).coerceAtLeast(1)
            tpqn = 480
            smpteTicksPerSec = fps * subFrames
        }

        pos += 8 + headerLength

        var detectedBpm = 120f
        var foundTempo = false
        var detectedBeatsPerBar = 4
        var foundTimeSig = false
        var maxRawEndBeat = 0f
        val parsedTrackResults = mutableListOf<TrackParseInternal>()
        var trackCounter = 0

        while (pos + 8 <= bytes.size && trackCounter < max(numTracks, 1) + 64) {
            val chunkId = String(bytes, pos, 4, StandardCharsets.US_ASCII)
            val chunkLen = readInt32BE(bytes, pos + 4).coerceAtLeast(0)
            val chunkStart = pos + 8
            val chunkEnd = (chunkStart + chunkLen).coerceAtMost(bytes.size)

            if (chunkId == "MTrk") {
                val trackResults = parseTrackChunk(
                    bytes = bytes,
                    start = chunkStart,
                    end = chunkEnd,
                    trackIndex = trackCounter,
                    tpqn = tpqn,
                    smpteTicksPerSec = smpteTicksPerSec,
                    fallbackBpm = detectedBpm
                )
                for (trackResult in trackResults) {
                    if (!foundTempo && trackResult.firstTempoBpm != null) {
                        detectedBpm = trackResult.firstTempoBpm
                        foundTempo = true
                    }
                    if (!foundTimeSig && trackResult.beatsPerBar != null) {
                        detectedBeatsPerBar = trackResult.beatsPerBar
                        foundTimeSig = true
                    }
                    if (trackResult.rawEndBeat > maxRawEndBeat) {
                        maxRawEndBeat = trackResult.rawEndBeat
                    }
                    if (trackResult.track.notes.isNotEmpty()) {
                        parsedTrackResults.add(trackResult)
                    }
                }
                trackCounter++
            }
            if (chunkEnd <= pos) break
            pos = chunkEnd
        }

        if (parsedTrackResults.isEmpty()) return null

        val bar = detectedBeatsPerBar.coerceIn(1, 16)
        val globalLeading = parsedTrackResults.minOf { it.leadingSilenceBeats }.coerceAtLeast(0f)
        val fileEndTrimmed = (maxRawEndBeat - globalLeading).coerceAtLeast(0f)

        val finalizedTracks = parsedTrackResults.map { res ->
            val trackEot = res.rawTrackEotTrimmed
            val lastNoteEnd = res.track.notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f
            val loopBeats = computeLoopLengthBeats(
                lastNoteEndBeat = lastNoteEnd,
                eotBeat = trackEot,
                beatsPerBar = bar
            )
            res.track.copy(
                beatsPerBar = bar,
                eotBeat = trackEot,
                loopLengthBeats = loopBeats
            )
        }

        return ParsedMidiFile(
            fileName = fileName,
            format = format,
            ticksPerQuarterNote = tpqn,
            detectedBpm = detectedBpm,
            tracks = finalizedTracks,
            beatsPerBar = bar,
            globalLeadingSilenceBeats = globalLeading,
            fileEndBeats = fileEndTrimmed
        )
    }

    /**
     * Computes a musically clean loop length in beats (including trailing rest):
     * - If the MIDI file specifies an explicit trailing rest after the last note (`eotBeat > lastNoteEndBeat`),
     *   preserve it (snapping tiny tick-quantization noise within 0.05 beats of a whole beat).
     * - Otherwise (no rest note at the end), round up to the next full bar of [beatsPerBar] beats so
     *   extended looping stays cleanly on-beat instead of cutting off immediately on the last note.
     */
    fun computeLoopLengthBeats(
        lastNoteEndBeat: Float,
        eotBeat: Float,
        beatsPerBar: Int = 4
    ): Float {
        val bar = beatsPerBar.coerceIn(1, 16).toFloat()
        val safeLast = lastNoteEndBeat.coerceAtLeast(0f)
        if (safeLast <= 0.001f && eotBeat <= 0.001f) return bar
        val hasExplicitRest = eotBeat > safeLast + 0.05f
        return if (hasExplicitRest) {
            val roundedBeat = round(eotBeat)
            val cleanedEot = if (abs(eotBeat - roundedBeat) <= 0.05f) roundedBeat else eotBeat
            cleanedEot.coerceAtLeast(safeLast)
        } else {
            val bars = ceil((safeLast / bar) - 1e-4f).coerceAtLeast(1f)
            (bars * bar).coerceAtLeast(safeLast)
        }
    }

    private data class TrackParseInternal(
        val track: ParsedMidiTrack,
        val firstTempoBpm: Float?,
        val beatsPerBar: Int?,
        val leadingSilenceBeats: Float,
        val rawEndBeat: Float,
        val rawTrackEotTrimmed: Float
    )

    private fun parseTrackChunk(
        bytes: ByteArray,
        start: Int,
        end: Int,
        trackIndex: Int,
        tpqn: Int,
        smpteTicksPerSec: Double?,
        fallbackBpm: Float
    ): List<TrackParseInternal> {
        var cursor = start
        var currentTick = 0L
        var runningStatus = 0
        var trackName = ""
        val programByChannel = arrayOfNulls<Int>(16)
        val firstProgramByChannel = arrayOfNulls<Int>(16)
        var firstTempoBpm: Float? = null
        var detectedBeatsPerBar: Int? = null
        val activeNotes = mutableListOf<ActiveNote>()
        val completedNotes = mutableListOf<MidiNoteEvent>()
        var noteSeq = 0

        fun tickToBeat(tick: Long): Float {
            return if (smpteTicksPerSec != null) {
                val sec = tick.toDouble() / smpteTicksPerSec
                (sec * (firstTempoBpm ?: fallbackBpm) / 60.0).toFloat()
            } else {
                tick.toFloat() / tpqn.toFloat()
            }
        }

        fun closeNote(ch: Int, note: Int, endTick: Long) {
            val idx = activeNotes.indexOfFirst { it.channel == ch && it.midiNote == note }
            if (idx >= 0) {
                val active = activeNotes.removeAt(idx)
                val startBeat = tickToBeat(active.startTick)
                val endBeat = tickToBeat(endTick)
                val durBeats = (endBeat - startBeat).coerceAtLeast(0.0625f)
                completedNotes.add(
                    MidiNoteEvent(
                        id = "imp_${trackIndex}_${ch}_${noteSeq++}_${active.midiNote}",
                        midiNote = active.midiNote.coerceIn(0, 127),
                        startBeat = startBeat.coerceAtLeast(0f),
                        durationBeats = durBeats,
                        velocity = (active.velocity / 127f).coerceIn(0.05f, 1.0f),
                        channel = active.channel.coerceIn(0, 15),
                        programNumber = active.programNumber
                    )
                )
            }
        }

        while (cursor < end) {
            val (delta, afterDelta) = readVlq(bytes, cursor, end)
            cursor = afterDelta
            currentTick += delta.coerceAtLeast(0L)
            if (cursor >= end) break

            val peek = bytes[cursor].toInt() and 0xFF
            val status: Int
            if ((peek and 0x80) != 0) {
                status = peek
                cursor++
                if (status < 0xF0) {
                    runningStatus = status
                } else if (status in 0xF0..0xF7) {
                    runningStatus = 0
                }
            } else {
                if (runningStatus == 0) break
                status = runningStatus
            }

            if (status == 0xFF) {
                if (cursor >= end) break
                val metaType = bytes[cursor++].toInt() and 0xFF
                val (metaLen, afterLen) = readVlq(bytes, cursor, end)
                cursor = afterLen
                val dataEnd = (cursor + metaLen.toInt().coerceAtLeast(0)).coerceAtMost(end)

                when (metaType) {
                    0x03, 0x04 -> {
                        if (trackName.isBlank() && dataEnd > cursor) {
                            trackName = String(bytes, cursor, dataEnd - cursor, StandardCharsets.UTF_8)
                                .trim { it <= ' ' || it == '\u0000' }
                        }
                    }
                    0x51 -> {
                        if (dataEnd - cursor >= 3) {
                            val usPerQuarter = ((bytes[cursor].toInt() and 0xFF) shl 16) or
                                ((bytes[cursor + 1].toInt() and 0xFF) shl 8) or
                                (bytes[cursor + 2].toInt() and 0xFF)
                            if (usPerQuarter > 0) {
                                val bpm = (60_000_000.0 / usPerQuarter.toDouble()).toFloat().coerceIn(20f, 350f)
                                if (firstTempoBpm == null) firstTempoBpm = bpm
                            }
                        }
                    }
                    0x58 -> { // Time Signature
                        if (dataEnd - cursor >= 2 && detectedBeatsPerBar == null) {
                            val numerator = (bytes[cursor].toInt() and 0xFF).coerceIn(1, 32)
                            val denomPow = (bytes[cursor + 1].toInt() and 0xFF).coerceIn(0, 5)
                            val quarterNotesPerBar = numerator * (4f / (1 shl denomPow).toFloat())
                            val roundedBar = round(quarterNotesPerBar).toInt().coerceIn(1, 16)
                            detectedBeatsPerBar = roundedBar
                        }
                    }
                    0x2F -> {
                        cursor = dataEnd
                        break
                    }
                }
                cursor = dataEnd
            } else if (status == 0xF0 || status == 0xF7) {
                val (sysExLen, afterLen) = readVlq(bytes, cursor, end)
                cursor = (afterLen + sysExLen.toInt().coerceAtLeast(0)).coerceAtMost(end)
            } else if (status >= 0xF0) {
                when (status) {
                    0xF1, 0xF3 -> cursor = (cursor + 1).coerceAtMost(end)
                    0xF2 -> cursor = (cursor + 2).coerceAtMost(end)
                }
            } else {
                val statusType = status and 0xF0
                val channel = status and 0x0F
                when (statusType) {
                    0x80 -> { // Note Off
                        if (cursor + 2 > end) break
                        val note = bytes[cursor++].toInt() and 0x7F
                        cursor++ // release velocity
                        closeNote(channel, note, currentTick)
                    }
                    0x90 -> { // Note On
                        if (cursor + 2 > end) break
                        val note = bytes[cursor++].toInt() and 0x7F
                        val vel = bytes[cursor++].toInt() and 0x7F
                        if (vel == 0) {
                            closeNote(channel, note, currentTick)
                        } else {
                            closeNote(channel, note, currentTick)
                            activeNotes.add(ActiveNote(channel, note, currentTick, vel, programByChannel[channel]))
                        }
                    }
                    0xC0 -> { // Program Change
                        if (cursor + 1 > end) break
                        val prog = bytes[cursor++].toInt() and 0x7F
                        programByChannel[channel] = prog
                        if (firstProgramByChannel[channel] == null) {
                            firstProgramByChannel[channel] = prog
                        }
                    }
                    0xD0 -> { // Channel Pressure
                        if (cursor + 1 > end) break
                        cursor++
                    }
                    0xA0, 0xB0, 0xE0 -> { // 2-byte channel messages
                        if (cursor + 2 > end) break
                        cursor += 2
                    }
                    else -> break
                }
            }
        }

        // Close any still-open notes at end of track
        while (activeNotes.isNotEmpty()) {
            val active = activeNotes.first()
            closeNote(active.channel, active.midiNote, max(currentTick, active.startTick + (tpqn / 4)))
        }

        if (completedNotes.isEmpty()) {
            return listOf(
                TrackParseInternal(
                    track = ParsedMidiTrack(
                        trackIndex = trackIndex,
                        name = trackName.ifBlank { "Track ${trackIndex + 1}" },
                        channel = 0,
                        programNumber = firstProgramByChannel.firstOrNull { it != null },
                        notes = emptyList(),
                        beatsPerBar = detectedBeatsPerBar ?: 4
                    ),
                    firstTempoBpm = firstTempoBpm,
                    beatsPerBar = detectedBeatsPerBar,
                    leadingSilenceBeats = 0f,
                    rawEndBeat = tickToBeat(currentTick),
                    rawTrackEotTrimmed = tickToBeat(currentTick)
                )
            )
        }

        val notesByChannel = completedNotes.groupBy { it.channel.coerceIn(0, 15) }
        val isMultiChannelTrack = notesByChannel.size > 1
        val bar = detectedBeatsPerBar ?: 4

        return notesByChannel.entries.sortedBy { it.key }.map { (ch, chNotes) ->
            val chProgram = firstProgramByChannel[ch] ?: chNotes.firstNotNullOfOrNull { it.programNumber }
            val resolvedName = when {
                !isMultiChannelTrack && trackName.isNotBlank() -> trackName
                ch == 9 -> if (trackName.isNotBlank() && isMultiChannelTrack) "$trackName · Drums" else "Drums (Ch 10)"
                trackName.isNotBlank() -> "$trackName · Ch ${ch + 1}"
                else -> {
                    val gmLabel = chProgram?.let { gmInstrumentName(it) }
                    if (gmLabel != null) "$gmLabel (Ch ${ch + 1})" else "Track ${trackIndex + 1} (Ch ${ch + 1})"
                }
            }
            val sortedRawNotes = chNotes.sortedWith(compareBy<MidiNoteEvent> { it.startBeat }.thenBy { it.midiNote })
            val rawEndBeat = tickToBeat(currentTick).coerceAtLeast(
                sortedRawNotes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f
            )
            // Strip leading initial silence from the channel notes so playback starts cleanly on beat 0
            val leadingSilenceBeats = sortedRawNotes.minOfOrNull { it.startBeat }?.coerceAtLeast(0f) ?: 0f
            val trimmedNotes = if (leadingSilenceBeats > 0.0001f) {
                sortedRawNotes.map { n ->
                    n.copy(startBeat = (n.startBeat - leadingSilenceBeats).coerceAtLeast(0f))
                }
            } else {
                sortedRawNotes
            }
            val lastTrimmedNoteEnd = trimmedNotes.maxOfOrNull { it.startBeat + it.durationBeats } ?: 0f
            val trimmedEotBeat = (rawEndBeat - leadingSilenceBeats).coerceAtLeast(lastTrimmedNoteEnd)
            val loopLengthBeats = computeLoopLengthBeats(
                lastNoteEndBeat = lastTrimmedNoteEnd,
                eotBeat = trimmedEotBeat,
                beatsPerBar = bar
            )

            TrackParseInternal(
                track = ParsedMidiTrack(
                    trackIndex = trackIndex,
                    name = resolvedName,
                    channel = ch,
                    programNumber = chProgram,
                    notes = trimmedNotes,
                    leadingSilenceBeats = leadingSilenceBeats,
                    eotBeat = trimmedEotBeat,
                    beatsPerBar = bar,
                    loopLengthBeats = loopLengthBeats
                ),
                firstTempoBpm = firstTempoBpm,
                beatsPerBar = detectedBeatsPerBar,
                leadingSilenceBeats = leadingSilenceBeats,
                rawEndBeat = rawEndBeat,
                rawTrackEotTrimmed = trimmedEotBeat
            )
        }
    }

    /**
     * Resolves a MIDI channel (0..15) and GM program number (0..127) directly to the matching
     * DrumPad kit (Ch 10) and MchaSF2 SoundFont preset (0..127 melodic, 128 Standard Drum Kit).
     */
    fun resolveInstrumentForTrack(
        channel: Int,
        programNumber: Int?,
        trackName: String = "",
        sfBank: SoundFontBank? = null
    ): MidiChannelInstrumentMapping {
        val safeCh = channel.coerceIn(0, 15)
        if (safeCh == 9) {
            val lower = trackName.lowercase()
            val kit = when {
                lower.contains("lofi") || lower.contains("lo-fi") || lower.contains("vintage") ||
                    lower.contains("boom") || lower.contains("soul") -> DrumPadKit.SOULFUL_VINTAGE
                lower.contains("bounce") || lower.contains("funk") || lower.contains("west") -> DrumPadKit.BOUNCE
                else -> DrumPadKit.HARD_TRAP
            }
            val drumPresetName = sfBank?.presets?.firstOrNull { it.index == 128 || it.bank >= 128 }?.name
                ?: "Standard Kit"
            return MidiChannelInstrumentMapping(
                channel = 9,
                isDrumChannel = true,
                samplerMode = SamplerMode.DRUMPAD,
                soundFontUri = "built_in://drums",
                soundFontPresetIndex = 128,
                soundFontName = drumPresetName,
                drumKit = kit,
                displayLabel = "DrumPad (${kit.label})"
            )
        }

        val prog = (programNumber ?: 0).coerceIn(0, 127)
        val uri = SoundFontParser.builtInUriForPresetIndex(prog)
        val presetName = sfBank?.presets?.firstOrNull { it.bank == 0 && it.presetNumber == prog }?.name
            ?: gmInstrumentName(prog)
        return MidiChannelInstrumentMapping(
            channel = safeCh,
            isDrumChannel = false,
            samplerMode = SamplerMode.SOUNDFONT,
            soundFontUri = uri,
            soundFontPresetIndex = prog,
            soundFontName = presetName,
            drumKit = DrumPadKit.HARD_TRAP,
            displayLabel = "$presetName (Ch ${safeCh + 1})"
        )
    }

    /**
     * Maps a General MIDI program number (0..127, or 128 for Drum Kit) to the built-in MchaSF2
     * SoundFont URI & instrument label.
     */
    fun suggestBuiltInSoundFont(programNumber: Int?): Pair<String, String> {
        return when (programNumber) {
            null -> "built_in://piano" to gmInstrumentName(0)
            128 -> "built_in://drums" to "Standard Kit"
            in 4..7 -> "built_in://epiano" to gmInstrumentName(programNumber)
            in 32..39 -> "built_in://bass" to gmInstrumentName(programNumber)
            else -> {
                val safe = programNumber.coerceIn(0, 127)
                SoundFontParser.builtInUriForPresetIndex(safe) to gmInstrumentName(safe)
            }
        }
    }

    fun gmInstrumentName(programNumber: Int): String =
        GM_INSTRUMENT_NAMES.getOrElse(programNumber.coerceIn(0, 127)) { "Acoustic Grand" }

    private val GM_INSTRUMENT_NAMES = arrayOf(
        "Acoustic Grand", "Bright Acoustic", "Electric Grand", "Honky-Tonk Piano",
        "Electric Piano 1", "Electric Piano 2", "Harpsichord", "Clavinet",
        "Celesta", "Glockenspiel", "Music Box", "Vibraphone",
        "Marimba", "Xylophone", "Tubular Bells", "Dulcimer",
        "Drawbar Organ", "Percussive Organ", "Rock Organ", "Church Organ",
        "Reed Organ", "Accordion", "Harmonica", "Tango Accordion",
        "Acoustic Guitar (Nylon)", "Acoustic Guitar (Steel)", "Electric Guitar (Jazz)", "Electric Guitar (Clean)",
        "Electric Guitar (Muted)", "Overdriven Guitar", "Distortion Guitar", "Guitar Harmonics",
        "Acoustic Bass", "Electric Bass (Finger)", "Electric Bass (Pick)", "Fretless Bass",
        "Slap Bass 1", "Slap Bass 2", "Synth Bass 1", "Synth Bass 2",
        "Violin", "Viola", "Cello", "Contrabass",
        "Tremolo Strings", "Pizzicato Strings", "Orchestral Harp", "Timpani",
        "String Ensemble 1", "String Ensemble 2", "Synth Strings 1", "Synth Strings 2",
        "Choir Aahs", "Voice Oohs", "Synth Choir", "Orchestra Hit",
        "Trumpet", "Trombone", "Tuba", "Muted Trumpet",
        "French Horn", "Brass Section", "Synth Brass 1", "Synth Brass 2",
        "Soprano Sax", "Alto Sax", "Tenor Sax", "Baritone Sax",
        "Oboe", "English Horn", "Bassoon", "Clarinet",
        "Piccolo", "Flute", "Recorder", "Pan Flute",
        "Blown Bottle", "Shakuhachi", "Whistle", "Ocarina",
        "Lead 1 (Square)", "Lead 2 (Sawtooth)", "Lead 3 (Calliope)", "Lead 4 (Chiff)",
        "Lead 5 (Charang)", "Lead 6 (Voice)", "Lead 7 (Fifths)", "Lead 8 (Bass + Lead)",
        "Pad 1 (New Age)", "Pad 2 (Warm)", "Pad 3 (Polysynth)", "Pad 4 (Choir)",
        "Pad 5 (Bowed)", "Pad 6 (Metallic)", "Pad 7 (Halo)", "Pad 8 (Sweep)",
        "FX 1 (Rain)", "FX 2 (Soundtrack)", "FX 3 (Crystal)", "FX 4 (Atmosphere)",
        "FX 5 (Brightness)", "FX 6 (Goblins)", "FX 7 (Echoes)", "FX 8 (Sci-Fi)",
        "Sitar", "Banjo", "Shamisen", "Koto",
        "Kalimba", "Bagpipe", "Fiddle", "Shanai",
        "Tinkle Bell", "Agogo", "Steel Drums", "Woodblock",
        "Taiko Drum", "Melodic Tom", "Synth Drum", "Reverse Cymbal",
        "Guitar Fret Noise", "Breath Noise", "Seashore", "Bird Tweet",
        "Telephone Ring", "Helicopter", "Applause", "Gunshot"
    )

    private fun findChunk(bytes: ByteArray, magic: String, from: Int): Int {
        val target = magic.toByteArray(StandardCharsets.US_ASCII)
        outer@ for (i in from..(bytes.size - target.size)) {
            for (j in target.indices) {
                if (bytes[i + j] != target[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun readVlq(bytes: ByteArray, start: Int, end: Int): Pair<Long, Int> {
        var value = 0L
        var cursor = start
        var count = 0
        while (cursor < end && count < 4) {
            val b = bytes[cursor++].toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F).toLong()
            count++
            if ((b and 0x80) == 0) break
        }
        return value to cursor
    }

    private fun readUInt16BE(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun readInt32BE(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }
}
