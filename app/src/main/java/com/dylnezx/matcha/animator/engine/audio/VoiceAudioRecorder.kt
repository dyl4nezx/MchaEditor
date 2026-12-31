package com.dylnezx.matcha.animator.engine.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.sqrt

/**
 * Writes uncompressed 16-bit PCM WAV files cleanly with proper RIFF chunk sizes.
 */
class WavFileWriter(
    private val file: File,
    private val sampleRate: Int = 44100,
    private val channels: Int = 1
) {
    private var out: BufferedOutputStream? = null
    private var dataBytesWritten: Long = 0L

    init {
        file.parentFile?.mkdirs()
        out = BufferedOutputStream(FileOutputStream(file))
        writePlaceholderHeader()
    }

    private fun writePlaceholderHeader() {
        val byteRate = sampleRate * channels * 2
        val blockAlign = channels * 2
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, 36)
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16)
        writeShortLE(header, 20, 1) // PCM
        writeShortLE(header, 22, channels)
        writeIntLE(header, 24, sampleRate)
        writeIntLE(header, 28, byteRate)
        writeShortLE(header, 32, blockAlign)
        writeShortLE(header, 34, 16) // Bits per sample
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, 0)
        out?.write(header)
    }

    fun writeSamples(samples: ShortArray, count: Int) {
        val stream = out ?: return
        val byteBuf = ByteArray(count * 2)
        for (i in 0 until count) {
            val s = samples[i].toInt()
            byteBuf[i * 2] = (s and 0xFF).toByte()
            byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        stream.write(byteBuf)
        dataBytesWritten += byteBuf.size
    }

    fun durationMs(): Long {
        val bytesPerSec = (sampleRate * channels * 2L).coerceAtLeast(1L)
        return (dataBytesWritten * 1000L) / bytesPerSec
    }

    fun close() {
        try {
            out?.flush()
            out?.close()
        } catch (_: Exception) {
        } finally {
            out = null
        }
        try {
            RandomAccessFile(file, "rw").use { raf ->
                val riffSize = (36L + dataBytesWritten).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val dataSize = dataBytesWritten.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                raf.seek(4L)
                raf.write(intLE(riffSize))
                raf.seek(40L)
                raf.write(intLE(dataSize))
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private fun intLE(v: Int): ByteArray = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte()
        )

        private fun writeIntLE(dst: ByteArray, offset: Int, v: Int) {
            dst[offset] = (v and 0xFF).toByte()
            dst[offset + 1] = ((v ushr 8) and 0xFF).toByte()
            dst[offset + 2] = ((v ushr 16) and 0xFF).toByte()
            dst[offset + 3] = ((v ushr 24) and 0xFF).toByte()
        }

        private fun writeShortLE(dst: ByteArray, offset: Int, v: Int) {
            dst[offset] = (v and 0xFF).toByte()
            dst[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        }
    }
}

class VoiceAudioRecorder(
    private val context: Context,
    val sampleRate: Int = 44100
) {
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _waveformBars = MutableStateFlow<List<Float>>(emptyList())
    val waveformBars: StateFlow<List<Float>> = _waveformBars.asStateFlow()

    private val _clipWaveformBars = MutableStateFlow<List<Float>>(emptyList())
    val clipWaveformBars: StateFlow<List<Float>> = _clipWaveformBars.asStateFlow()

    private val _recordedFile = MutableStateFlow<File?>(null)
    val recordedFile: StateFlow<File?> = _recordedFile.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    @Volatile
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var captureThread: Thread? = null
    @Volatile
    private var activeWriter: WavFileWriter? = null

    @SuppressLint("MissingPermission")
    fun startRecording() {
        if (_isRecording.value) return
        _errorMessage.value = null
        _waveformBars.value = emptyList()
        _clipWaveformBars.value = emptyList()
        _elapsedMs.value = 0L
        _amplitude.value = 0f

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (e: Exception) {
            _errorMessage.value = "Unable to access microphone: ${e.message}"
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            _errorMessage.value = "Microphone failed to initialize."
            return
        }

        val dir = File(context.filesDir, "recordings").apply { mkdirs() }
        val file = File(dir, "voice_${System.currentTimeMillis()}.wav")
        val writer = try {
            WavFileWriter(file, sampleRate = sampleRate, channels = 1)
        } catch (e: Exception) {
            recorder.release()
            _errorMessage.value = "Failed to open recording file: ${e.message}"
            return
        }

        _recordedFile.value = file
        audioRecord = recorder
        activeWriter = writer
        _isRecording.value = true

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            _isRecording.value = false
            writer.close()
            recorder.release()
            audioRecord = null
            activeWriter = null
            _errorMessage.value = "Could not start recording: ${e.message}"
            return
        }

        val thread = Thread({
            val buf = ShortArray(2048)
            val bars = ArrayList<Float>(128)
            val fullBars = ArrayList<Float>(256)
            val startWallMs = System.currentTimeMillis()
            try {
                while (_isRecording.value) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        writer.writeSamples(buf, read)
                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val s = buf[i] / 32768.0
                            sumSq += s * s
                        }
                        val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                        val visualAmp = (rms * 3.5f).coerceIn(0.05f, 1f)
                        _amplitude.value = visualAmp
                        _elapsedMs.value = writer.durationMs().coerceAtLeast(System.currentTimeMillis() - startWallMs)
                        bars.add(visualAmp)
                        if (bars.size > 80) bars.removeAt(0)
                        _waveformBars.value = bars.toList()
                        fullBars.add(visualAmp)
                        if (fullBars.size > MAX_CLIP_WAVEFORM_BARS * 2) {
                            val compacted = downsampleWaveformPairwise(fullBars, MAX_CLIP_WAVEFORM_BARS)
                            fullBars.clear()
                            fullBars.addAll(compacted)
                        }
                        _clipWaveformBars.value = fullBars.toList()
                    } else if (read < 0) {
                        break
                    }
                }
            } catch (e: Exception) {
                _errorMessage.value = "Recording error: ${e.message}"
            } finally {
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                } catch (_: Exception) {
                }
                try {
                    recorder.release()
                } catch (_: Exception) {
                }
                writer.close()
                _elapsedMs.value = writer.durationMs()
                _isRecording.value = false
                audioRecord = null
                activeWriter = null
            }
        }, "Matcha-VoiceRecorder")
        captureThread = thread
        thread.start()
    }

    fun stopRecording() {
        _isRecording.value = false
        try {
            captureThread?.join(500L)
        } catch (_: Exception) {
        }
        captureThread = null
    }

    fun discardRecording() {
        stopRecording()
        _recordedFile.value?.let { file ->
            try {
                if (file.exists()) file.delete()
            } catch (_: Exception) {
            }
        }
        resetState()
    }

    fun resetAfterSave() {
        stopRecording()
        resetState()
    }

    private fun resetState() {
        _recordedFile.value = null
        _elapsedMs.value = 0L
        _amplitude.value = 0f
        _waveformBars.value = emptyList()
        _clipWaveformBars.value = emptyList()
        _errorMessage.value = null
    }

    fun release() {
        stopRecording()
    }

    companion object {
        const val MAX_CLIP_WAVEFORM_BARS = 160

        fun downsampleWaveformPairwise(bars: List<Float>, maxBars: Int = MAX_CLIP_WAVEFORM_BARS): List<Float> {
            if (bars.size <= maxBars || maxBars <= 0) return bars
            val result = ArrayList<Float>(maxBars)
            val step = bars.size.toFloat() / maxBars.toFloat()
            for (i in 0 until maxBars) {
                val start = (i * step).toInt().coerceIn(0, bars.lastIndex)
                val end = ((i + 1) * step).toInt().coerceIn(start + 1, bars.size)
                var peak = 0f
                for (j in start until end) {
                    if (bars[j] > peak) peak = bars[j]
                }
                result.add(peak)
            }
            return result
        }

        fun formatVoiceElapsedTime(elapsedMs: Long): String {
            val safeMs = elapsedMs.coerceAtLeast(0L)
            val secs = (safeMs / 1000L).toInt()
            val mins = secs / 60
            val remSecs = secs % 60
            val tenths = ((safeMs % 1000L) / 100L).toInt()
            return String.format("%02d:%02d.%d", mins, remSecs, tenths)
        }
    }
}
