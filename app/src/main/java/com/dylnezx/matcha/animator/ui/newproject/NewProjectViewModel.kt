package com.dylnezx.matcha.animator.ui.newproject

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.data.project.DEFAULT_PROJECT_NAME
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.AudioDecoder
import com.dylnezx.matcha.animator.engine.audio.StammerConfig
import com.dylnezx.matcha.animator.engine.audio.StammerEngine
import com.dylnezx.matcha.animator.engine.audio.StammerProgress
import com.dylnezx.matcha.animator.engine.audio.WavFileWriter
import com.dylnezx.matcha.animator.engine.export.Mp4Exporter
import com.dylnezx.matcha.animator.ui.editor.export.InterpolationMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

sealed class StammerUiState {
    data object Idle : StammerUiState()
    data class Processing(val progress: StammerProgress) : StammerUiState()
    data class Completed(
        val outputUri: Uri,
        val fileName: String,
        val durationMs: Long,
        val sliceCount: Int
    ) : StammerUiState()
    data class Error(val message: String) : StammerUiState()
}

class NewProjectViewModel(private val repository: ProjectRepository) : ViewModel() {

    private val _defaultProjectName = MutableStateFlow(DEFAULT_PROJECT_NAME)
    val defaultProjectName: StateFlow<String> = _defaultProjectName.asStateFlow()

    private val _defaultStammerName = MutableStateFlow("Stammer")
    val defaultStammerName: StateFlow<String> = _defaultStammerName.asStateFlow()

    private val _stammerUiState = MutableStateFlow<StammerUiState>(StammerUiState.Idle)
    val stammerUiState: StateFlow<StammerUiState> = _stammerUiState.asStateFlow()

    private var stammerJob: Job? = null
    private var stammerCancelFlag: AtomicBoolean? = null

    init {
        refreshDefaultProjectName()
    }

    fun refreshDefaultProjectName() {
        viewModelScope.launch {
            _defaultProjectName.value = repository.resolveUniqueName(DEFAULT_PROJECT_NAME)
            _defaultStammerName.value = "Stammer"
        }
    }

    fun createProject(
        name: String,
        width: Int,
        height: Int,
        fps: Int,
        backgroundColor: Int = 0xFF141416.toInt(),
        onSuccess: (String) -> Unit
    ) {
        viewModelScope.launch {
            val uniqueName = repository.resolveUniqueName(name)
            val projectId = "project_${UUID.randomUUID()}"
            val currentTime = System.currentTimeMillis()

            val scene = Scene(
                id = "scene_1",
                durationMs = 5000L,
                layers = emptyList()
            )

            val project = Project(
                id = projectId,
                name = uniqueName,
                lastEdited = currentTime,
                width = width,
                height = height,
                fps = fps,
                scenes = listOf(scene),
                backgroundColor = backgroundColor
            )

            val serialized = ProjectSerializer.serializeProject(project)

            val entity = ProjectEntity(
                id = projectId,
                name = uniqueName,
                lastEdited = project.lastEdited,
                width = width,
                height = height,
                fps = fps,
                serializedData = serialized
            )
            repository.insertProject(entity)
            onSuccess(projectId)
        }
    }

    fun cancelStammer() {
        stammerCancelFlag?.set(true)
        stammerJob?.cancel()
        stammerJob = null
        stammerCancelFlag = null
        _stammerUiState.value = StammerUiState.Idle
    }

    fun resetStammerState() {
        if (_stammerUiState.value !is StammerUiState.Processing) {
            _stammerUiState.value = StammerUiState.Idle
        }
    }

    fun exportStammerVideo(
        context: Context,
        name: String,
        carrierVideoUri: Uri,
        modulatorUri: Uri,
        config: StammerConfig
    ) {
        stammerCancelFlag?.set(true)
        stammerJob?.cancel()
        val cancelFlag = AtomicBoolean(false)
        stammerCancelFlag = cancelFlag
        val appContext = context.applicationContext

        stammerJob = viewModelScope.launch {
            val workId = UUID.randomUUID().toString()
            val workDir = File(appContext.cacheDir, "stammer_export/$workId")
            var outputUri: Uri? = null
            try {
                _stammerUiState.value = StammerUiState.Processing(
                    StammerProgress("Importing carrier video...", 0.04f, "Reading input clip")
                )

                val (carrierFile, width, height, carrierDurationMs) = withContext(Dispatchers.IO) {
                    workDir.mkdirs()
                    val mime = appContext.contentResolver.getType(carrierVideoUri)
                    val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.takeIf { it.isNotBlank() } ?: "mp4"
                    val outFile = File(workDir, "carrier_video.$ext")
                    appContext.contentResolver.openInputStream(carrierVideoUri)?.use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Could not read carrier video file.")

                    var vw = 1080
                    var vh = 1920
                    var dur = 0L
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(outFile.absolutePath)
                        val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
                        val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
                        val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        if (rot == 90 || rot == 270) {
                            vw = rawH; vh = rawW
                        } else {
                            vw = rawW; vh = rawH
                        }
                    } catch (_: Exception) {
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {
                        }
                    }
                    val evenW = (vw.coerceAtLeast(2) / 2) * 2
                    val evenH = (vh.coerceAtLeast(2) / 2) * 2
                    Quad(outFile, evenW, evenH, dur)
                }

                _stammerUiState.value = StammerUiState.Processing(
                    StammerProgress("Decoding carrier audio...", 0.10f, "Extracting PCM stream")
                )
                val decoder = AudioDecoder(appContext)
                val carrierAudio = withContext(Dispatchers.IO) {
                    decoder.decodeAudioToPcm(Uri.fromFile(carrierFile), maxDurationMs = 90_000L)
                } ?: error("Carrier video has no audio track to match.")

                _stammerUiState.value = StammerUiState.Processing(
                    StammerProgress("Decoding modulator audio...", 0.16f, "Extracting target spectrum")
                )
                val modulatorAudio = withContext(Dispatchers.IO) {
                    decoder.decodeAudioToPcm(modulatorUri, maxDurationMs = 90_000L)
                } ?: error("Modulator input has no decodable audio track.")

                val result = withContext(Dispatchers.Default) {
                    StammerEngine.process(
                        carrierPcm = carrierAudio.pcm,
                        carrierSampleRate = carrierAudio.sampleRate,
                        carrierChannels = carrierAudio.channelCount,
                        modulatorPcm = modulatorAudio.pcm,
                        modulatorSampleRate = modulatorAudio.sampleRate,
                        modulatorChannels = modulatorAudio.channelCount,
                        config = config,
                        onProgress = { progress ->
                            // Scale StammerEngine progress (0.25..0.85) into overall 0.18..0.52 range
                            val mapped = (0.18f + ((progress.fraction - 0.25f) / 0.60f).coerceIn(0f, 1f) * 0.34f)
                            _stammerUiState.value = StammerUiState.Processing(
                                progress.copy(fraction = mapped)
                            )
                        }
                    )
                }

                _stammerUiState.value = StammerUiState.Processing(
                    StammerProgress("Synthesizing Stammer audio...", 0.54f, "Preparing audio track")
                )
                val wavFile = File(workDir, "stammer_audio.wav")
                withContext(Dispatchers.IO) {
                    val writer = WavFileWriter(
                        file = wavFile,
                        sampleRate = result.sampleRate,
                        channels = result.channelCount
                    )
                    try {
                        writer.writeSamples(result.outputPcm, result.outputPcm.size)
                    } finally {
                        writer.close()
                    }
                }

                val safeBase = name.trim().ifBlank { "Stammer" }
                    .replace(Regex("[^a-zA-Z0-9._-]+"), "_")
                    .trim('_')
                    .ifBlank { "Stammer" }
                val fileName = "${safeBase}_${System.currentTimeMillis()}.mp4"
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/MchaEditor")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }
                val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
                val createdUri = withContext(Dispatchers.IO) {
                    appContext.contentResolver.insert(collectionUri, contentValues)
                } ?: error("Could not create video destination in Movies/MchaEditor.")
                outputUri = createdUri

                val sceneDurMs = result.modulatorDurationMs.coerceAtLeast(1000L)
                val tempProject = Project(
                    id = "stammer_temp_$workId",
                    name = safeBase,
                    lastEdited = System.currentTimeMillis(),
                    width = width,
                    height = height,
                    fps = 30,
                    scenes = listOf(
                        Scene(
                            id = "scene_1",
                            durationMs = sceneDurMs,
                            layers = listOf(
                                MediaLayer(
                                    id = "stammer_video",
                                    name = "Stammer Video",
                                    transform = Transform(),
                                    startTimeMs = 0L,
                                    durationMs = sceneDurMs,
                                    volume = 0f,
                                    isMuted = true,
                                    uri = Uri.fromFile(carrierFile).toString(),
                                    originalPath = carrierFile.absolutePath,
                                    sourceDurationMs = maxOf(carrierDurationMs, result.carrierDurationMs),
                                    isStillImage = false,
                                    timeRemapMs = result.videoTimeRemapMs,
                                    timeRemapFrameMs = result.frameLengthMs
                                ),
                                AudioLayer(
                                    id = "stammer_audio",
                                    name = "Stammer Audio",
                                    transform = Transform(),
                                    startTimeMs = 0L,
                                    durationMs = sceneDurMs,
                                    volume = 1f,
                                    isMuted = false,
                                    uri = Uri.fromFile(wavFile).toString(),
                                    originalPath = wavFile.absolutePath,
                                    sourceDurationMs = sceneDurMs
                                )
                            )
                        )
                    )
                )

                _stammerUiState.value = StammerUiState.Processing(
                    StammerProgress("Exporting MP4 video...", 0.58f, "Encoding ${result.matches.size} slices")
                )
                withContext(Dispatchers.IO) {
                    Mp4Exporter(appContext).exportSync(
                        project = tempProject,
                        targetWidth = width,
                        targetHeight = height,
                        interpolationMode = InterpolationMode.OFF,
                        outputUri = createdUri,
                        onProgress = { p ->
                            if (!cancelFlag.get()) {
                                val mapped = (0.58f + p.coerceIn(0f, 1f) * 0.40f)
                                val encPct = (p.coerceIn(0f, 1f) * 100f).roundToInt()
                                _stammerUiState.value = StammerUiState.Processing(
                                    StammerProgress("Exporting MP4 video...", mapped, "Encoding video ($encPct%)")
                                )
                            }
                        },
                        targetFps = 30,
                        isCancelled = { cancelFlag.get() }
                    )
                }

                if (cancelFlag.get()) {
                    withContext(Dispatchers.IO) { deleteUriQuietly(appContext, createdUri) }
                    _stammerUiState.value = StammerUiState.Idle
                    return@launch
                }

                val sizeOk = withContext(Dispatchers.IO) {
                    try {
                        appContext.contentResolver.openFileDescriptor(createdUri, "r")?.use { it.statSize > 0L } ?: false
                    } catch (_: Exception) {
                        false
                    }
                }
                if (!sizeOk) {
                    withContext(Dispatchers.IO) { deleteUriQuietly(appContext, createdUri) }
                    error("Export failed: output video file was empty.")
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    withContext(Dispatchers.IO) {
                        val finishValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }
                        appContext.contentResolver.update(createdUri, finishValues, null, null)
                    }
                }

                _stammerUiState.value = StammerUiState.Completed(
                    outputUri = createdUri,
                    fileName = fileName,
                    durationMs = sceneDurMs,
                    sliceCount = result.matches.size
                )
            } catch (ce: CancellationException) {
                outputUri?.let { uri -> withContext(Dispatchers.IO) { deleteUriQuietly(appContext, uri) } }
                _stammerUiState.value = StammerUiState.Idle
                throw ce
            } catch (e: Exception) {
                outputUri?.let { uri -> withContext(Dispatchers.IO) { deleteUriQuietly(appContext, uri) } }
                _stammerUiState.value = StammerUiState.Error(
                    e.message ?: "Failed to export Stammer video."
                )
            } finally {
                withContext(Dispatchers.IO) { workDir.deleteRecursively() }
                stammerJob = null
                stammerCancelFlag = null
            }
        }
    }

    private fun deleteUriQuietly(context: Context, uri: Uri) {
        try {
            context.contentResolver.delete(uri, null, null)
        } catch (_: Exception) {
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    companion object {
        fun provideFactory(repository: ProjectRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return NewProjectViewModel(repository) as T
            }
        }
    }
}
