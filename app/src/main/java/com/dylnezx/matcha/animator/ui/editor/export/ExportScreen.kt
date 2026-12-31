package com.dylnezx.matcha.animator.ui.editor.export

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Gif
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.export.AudioFileExporter
import com.dylnezx.matcha.animator.engine.export.GifExporter
import com.dylnezx.matcha.animator.engine.export.MotionPhotoExporter
import com.dylnezx.matcha.animator.engine.export.Mp4Exporter
import com.dylnezx.matcha.animator.engine.export.PngSequenceExporter
import com.dylnezx.matcha.animator.engine.export.ProjectFileExporter
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

enum class InterpolationMode { OFF, FRAME_BLENDING, OPTICAL_FLOW }

enum class ExportResolution(val label: String, val targetHeight: Int) {
    P360("360p", 360),
    P480("480p", 480),
    P720("720p", 720),
    P1080("1080p", 1080),
    P1440("1440p", 1440),
    P2160("4K", 2160),
    NATIVE("Original", -1) // replaced dynamically below
}

enum class ExportQuality(val label: String, val bitsPerPixel: Float) {
    LOW("Low", 0.07f),
    RECOMMENDED("Recommended", 0.10f),
    HIGH("High", 0.15f)
}

enum class ExportVideoBitrate(val label: String, val bitrateBps: Int?) {
    AUTO("Auto", null),
    MBPS_4("4 Mbps", 4_000_000),
    MBPS_8("8 Mbps", 8_000_000),
    MBPS_12("12 Mbps", 12_000_000),
    MBPS_20("20 Mbps", 20_000_000),
    MBPS_35("35 Mbps", 35_000_000),
    MBPS_50("50 Mbps", 50_000_000)
}

val AUDIO_BITRATE_SNAPS_KBPS = intArrayOf(
    32, 48, 64, 96, 128, 160, 192, 256, 320, 448, 512, 640, 768, 896, 1024
)

enum class ExportCodec(val id: String, val label: String) {
    AVC("avc", "H.264"),
    HEVC("hevc", "H.265 (HEVC)")
}

private fun even(v: Int): Int = (v and 1.inv()).coerceAtLeast(2)

fun computeExportDimensions(projectWidth: Int, projectHeight: Int, resolution: ExportResolution): Pair<Int, Int> {
    if (resolution == ExportResolution.NATIVE) {
        return even(projectWidth) to even(projectHeight)
    }
    val safeHeight = projectHeight.coerceAtLeast(1)
    val aspect = projectWidth.toFloat() / safeHeight.toFloat()
    val h = even(resolution.targetHeight)
    return even((h * aspect).toInt()) to h
}

enum class ExportFormat(val displayName: String, val extension: String, val mimeType: String) {
    MP4("Video (MP4)", "mp4", "video/mp4"),
    MOTION_PHOTO("Motion Photo (JPG)", "jpg", "image/jpeg"),
    GIF("Animated GIF", "gif", "image/gif"),
    ACID_WAV("Acidized WAV", "wav", "audio/wav"),
    MP3("MP3 Audio", "mp3", "audio/mpeg"),
    OGG("OGG Audio", "ogg", "audio/ogg"),
    PNG_SEQUENCE("PNG Sequence", "zip", "application/zip"),
    PROJECT("MchaEditor Project", "mcha", "application/octet-stream")
}

fun buildExportFilename(projectName: String, format: ExportFormat): String {
    val clean = projectName.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "matcha" }
    return if (format == ExportFormat.MOTION_PHOTO) {
        "${clean}_export_MP.${format.extension}"
    } else {
        "${clean}_export.${format.extension}"
    }
}

fun mediaStoreRelativePathFor(format: ExportFormat): String = when (format) {
    ExportFormat.MP4 -> "Movies/MchaEditor"
    ExportFormat.MOTION_PHOTO, ExportFormat.GIF -> "Pictures/MchaEditor"
    ExportFormat.ACID_WAV, ExportFormat.MP3, ExportFormat.OGG -> "Music/MchaEditor"
    ExportFormat.PNG_SEQUENCE, ExportFormat.PROJECT -> "Documents/MchaEditor"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(
    projectId: String,
    repository: ProjectRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var activeProject by remember { mutableStateOf<Project?>(null) }
    var selectedResolution by remember { mutableStateOf(ExportResolution.NATIVE) }
    var selectedFps by remember { mutableIntStateOf(30) }
    var selectedQuality by remember { mutableStateOf(ExportQuality.RECOMMENDED) }
    var selectedVideoBitrate by remember { mutableStateOf(ExportVideoBitrate.AUTO) }
    var audioBitrateKbps by remember { mutableFloatStateOf(192f) }
    var selectedCodec by remember { mutableStateOf(ExportCodec.AVC) }
    var selectedInterpolationMode by remember { mutableStateOf(InterpolationMode.OFF) }

    LaunchedEffect(projectId) {
        val entity = repository.getProjectById(projectId)
        if (entity != null) {
            val loaded = ProjectSerializer.deserializeProject(
                entity.serializedData,
                entity.id,
                entity.name,
                entity.width,
                entity.height,
                entity.fps
            )
            activeProject = loaded
            selectedFps = loaded.fps.coerceIn(12, 120)
        }
    }

    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf(0f) }
    var exportingFormat by remember { mutableStateOf<ExportFormat?>(null) }
    var activeExportCancelFlag by remember { mutableStateOf<AtomicBoolean?>(null) }

    var completedExportUri by remember { mutableStateOf<Uri?>(null) }
    var completedExportFormat by remember { mutableStateOf<ExportFormat?>(null) }
    var showCompletionDialog by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            activeExportCancelFlag?.set(true)
            activeExportCancelFlag = null
        }
    }

    fun cancelActiveExport() {
        activeExportCancelFlag?.set(true)
        activeExportCancelFlag = null
        isExporting = false
        Toast.makeText(context, "Export cancelled", Toast.LENGTH_SHORT).show()
    }

    val mp4Exporter = remember { Mp4Exporter(context) }
    val motionPhotoExporter = remember { MotionPhotoExporter(context) }
    val audioFileExporter = remember { AudioFileExporter(context) }
    val gifExporter = remember { GifExporter(context) }
    val pngExporter = remember { PngSequenceExporter(context) }
    val projectExporter = remember { ProjectFileExporter(context) }

    val hevcSupported = remember { Mp4Exporter.isCodecAvailable("hevc") }

    val fpsChoices = remember(activeProject?.fps) {
        val projFps = activeProject?.fps ?: 30
        (listOf(24, 30, 60) + projFps).distinct().sorted()
    }

    val currentDims = remember(activeProject, selectedResolution) {
        val p = activeProject
        if (p != null) computeExportDimensions(p.width, p.height, selectedResolution) else (1080 to 1920)
    }

    LaunchedEffect(activeProject, selectedCodec, selectedFps) {
        val p = activeProject ?: return@LaunchedEffect
        val (curW, curH) = computeExportDimensions(p.width, p.height, selectedResolution)
        if (!Mp4Exporter.isResolutionSupported(selectedCodec.id, curW, curH, selectedFps)) {
            val fallback = ExportResolution.NATIVE.takeIf {
                val (nw, nh) = computeExportDimensions(p.width, p.height, it)
                Mp4Exporter.isResolutionSupported(selectedCodec.id, nw, nh, selectedFps)
            } ?: ExportResolution.entries.firstOrNull { res ->
                val (rw, rh) = computeExportDimensions(p.width, p.height, res)
                Mp4Exporter.isResolutionSupported(selectedCodec.id, rw, rh, selectedFps)
            }
            if (fallback != null && fallback != selectedResolution) {
                selectedResolution = fallback
            }
        }
    }

    fun deleteUriSafely(uri: Uri) {
        runCatching {
            if (context.contentResolver.delete(uri, null, null) == 0) {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            }
        }
    }

    fun runExport(uri: Uri, format: ExportFormat) {
        val proj = activeProject ?: return
        val dims = computeExportDimensions(proj.width, proj.height, selectedResolution)

        activeExportCancelFlag?.set(true)
        val cancelFlag = AtomicBoolean(false)
        activeExportCancelFlag = cancelFlag

        isExporting = true
        exportProgress = 0f
        exportingFormat = format

        val onProgress: (Float) -> Unit = { p ->
            if (!cancelFlag.get()) {
                exportProgress = p
            }
        }

        val onComplete: () -> Unit = {
            if (cancelFlag.get()) {
                deleteUriSafely(uri)
            } else {
                coroutineScope.launch(Dispatchers.Main) {
                    if (cancelFlag.get()) return@launch
                    activeExportCancelFlag = null
                    try {
                        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                        val size = pfd?.statSize ?: 0L
                        pfd?.close()
                        if (size > 0L) {
                            isExporting = false
                            completedExportUri = uri
                            completedExportFormat = format
                            showCompletionDialog = true
                        } else {
                            isExporting = false
                            Toast.makeText(context, "Export Failed: File is empty or corrupt", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        isExporting = false
                        Toast.makeText(context, "Export Failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        val onError: (Exception) -> Unit = { e ->
            val wasCancelled = cancelFlag.get() || e is CancellationException
            if (wasCancelled) {
                deleteUriSafely(uri)
            }
            coroutineScope.launch(Dispatchers.Main) {
                if (activeExportCancelFlag === cancelFlag) {
                    activeExportCancelFlag = null
                }
                isExporting = false
                if (!wasCancelled) {
                    Toast.makeText(context, "Export Failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        val isCancelledCheck: () -> Boolean = { cancelFlag.get() }

        when (format) {
            ExportFormat.MP4 -> mp4Exporter.export(
                project = proj,
                targetWidth = dims.first,
                targetHeight = dims.second,
                interpolationMode = selectedInterpolationMode,
                outputUri = uri,
                onProgress = onProgress,
                onComplete = onComplete,
                onError = onError,
                targetFps = selectedFps,
                bitsPerPixel = selectedQuality.bitsPerPixel,
                codec = selectedCodec.id,
                videoBitrateBps = selectedVideoBitrate.bitrateBps,
                audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                isCancelled = isCancelledCheck
            )
            ExportFormat.MOTION_PHOTO -> motionPhotoExporter.export(
                project = proj,
                targetWidth = dims.first,
                targetHeight = dims.second,
                interpolationMode = selectedInterpolationMode,
                outputUri = uri,
                onProgress = onProgress,
                onComplete = onComplete,
                onError = onError,
                targetFps = selectedFps,
                bitsPerPixel = selectedQuality.bitsPerPixel,
                codec = selectedCodec.id,
                videoBitrateBps = selectedVideoBitrate.bitrateBps,
                audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                isCancelled = isCancelledCheck
            )
            ExportFormat.GIF -> gifExporter.export(proj, uri, onProgress, onComplete, onError, isCancelled = isCancelledCheck)
            ExportFormat.ACID_WAV -> audioFileExporter.exportAcidizedWav(proj, uri, onProgress, onComplete, onError, isCancelled = isCancelledCheck)
            ExportFormat.MP3 -> audioFileExporter.exportMp3(
                project = proj,
                outputUri = uri,
                audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                onProgress = onProgress,
                onComplete = onComplete,
                onError = onError,
                isCancelled = isCancelledCheck
            )
            ExportFormat.OGG -> audioFileExporter.exportOgg(
                project = proj,
                outputUri = uri,
                audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                onProgress = onProgress,
                onComplete = onComplete,
                onError = onError,
                isCancelled = isCancelledCheck
            )
            ExportFormat.PNG_SEQUENCE -> pngExporter.export(proj, uri, onProgress, onComplete, onError, isCancelled = isCancelledCheck)
            ExportFormat.PROJECT -> projectExporter.export(proj, uri, onProgress, onComplete, onError, isCancelled = isCancelledCheck)
        }
    }

    val pngLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> if (uri != null) runExport(uri, ExportFormat.PNG_SEQUENCE) }

    val projectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) runExport(uri, ExportFormat.PROJECT) }

    fun exportToMediaStore(format: ExportFormat) {
        val proj = activeProject ?: return
        val filename = buildExportFilename(proj.name, format)
        val relativePath = mediaStoreRelativePathFor(format)

        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, format.mimeType)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val collectionUri = when (format) {
            ExportFormat.MP4 -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            ExportFormat.ACID_WAV, ExportFormat.MP3, ExportFormat.OGG -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    android.provider.MediaStore.Audio.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            else -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
        }

        val uri = context.contentResolver.insert(collectionUri, values)
        if (uri != null) {
            val projRef = activeProject ?: return
            activeExportCancelFlag?.set(true)
            val cancelFlag = AtomicBoolean(false)
            activeExportCancelFlag = cancelFlag

            isExporting = true
            exportProgress = 0f
            exportingFormat = format

            val onProgress: (Float) -> Unit = { p ->
                if (!cancelFlag.get()) {
                    exportProgress = p
                }
            }

            val onComplete: () -> Unit = {
                if (cancelFlag.get()) {
                    deleteUriSafely(uri)
                } else {
                    coroutineScope.launch(Dispatchers.Main) {
                        if (cancelFlag.get()) {
                            deleteUriSafely(uri)
                            return@launch
                        }
                        activeExportCancelFlag = null
                        val sizeOk = try {
                            context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize > 0L } ?: false
                        } catch (_: Exception) {
                            false
                        }

                        if (!sizeOk) {
                            deleteUriSafely(uri)
                            isExporting = false
                            Toast.makeText(context, "Export Failed: output file is empty or corrupt", Toast.LENGTH_LONG).show()
                            return@launch
                        }

                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            values.clear()
                            values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                            context.contentResolver.update(uri, values, null, null)
                        }

                        isExporting = false
                        completedExportUri = uri
                        completedExportFormat = format
                        showCompletionDialog = true
                    }
                }
            }

            val onError: (Exception) -> Unit = { e ->
                deleteUriSafely(uri)
                val wasCancelled = cancelFlag.get() || e is CancellationException
                coroutineScope.launch(Dispatchers.Main) {
                    if (activeExportCancelFlag === cancelFlag) {
                        activeExportCancelFlag = null
                    }
                    isExporting = false
                    if (!wasCancelled) {
                        Toast.makeText(context, "Export Failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }

            val isCancelledCheck: () -> Boolean = { cancelFlag.get() }
            val dims = computeExportDimensions(projRef.width, projRef.height, selectedResolution)
            when (format) {
                ExportFormat.MP4 -> mp4Exporter.export(
                    project = projRef,
                    targetWidth = dims.first,
                    targetHeight = dims.second,
                    interpolationMode = selectedInterpolationMode,
                    outputUri = uri,
                    onProgress = onProgress,
                    onComplete = onComplete,
                    onError = onError,
                    targetFps = selectedFps,
                    bitsPerPixel = selectedQuality.bitsPerPixel,
                    codec = selectedCodec.id,
                    videoBitrateBps = selectedVideoBitrate.bitrateBps,
                    audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                    isCancelled = isCancelledCheck
                )
                ExportFormat.MOTION_PHOTO -> motionPhotoExporter.export(
                    project = projRef,
                    targetWidth = dims.first,
                    targetHeight = dims.second,
                    interpolationMode = selectedInterpolationMode,
                    outputUri = uri,
                    onProgress = onProgress,
                    onComplete = onComplete,
                    onError = onError,
                    targetFps = selectedFps,
                    bitsPerPixel = selectedQuality.bitsPerPixel,
                    codec = selectedCodec.id,
                    videoBitrateBps = selectedVideoBitrate.bitrateBps,
                    audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                    isCancelled = isCancelledCheck
                )
                ExportFormat.ACID_WAV -> audioFileExporter.exportAcidizedWav(
                    project = projRef,
                    outputUri = uri,
                    onProgress = onProgress,
                    onComplete = onComplete,
                    onError = onError,
                    isCancelled = isCancelledCheck
                )
                ExportFormat.MP3 -> audioFileExporter.exportMp3(
                    project = projRef,
                    outputUri = uri,
                    audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                    onProgress = onProgress,
                    onComplete = onComplete,
                    onError = onError,
                    isCancelled = isCancelledCheck
                )
                ExportFormat.OGG -> audioFileExporter.exportOgg(
                    project = projRef,
                    outputUri = uri,
                    audioBitrateBps = (audioBitrateKbps * 1000f).toInt(),
                    onProgress = onProgress,
                    onComplete = onComplete,
                    onError = onError,
                    isCancelled = isCancelledCheck
                )
                else -> gifExporter.export(projRef, uri, onProgress, onComplete, onError, isCancelled = isCancelledCheck)
            }
        } else {
            Toast.makeText(context, "Could not create MediaStore entry", Toast.LENGTH_SHORT).show()
        }
    }

    if (isExporting) {
        ExportProgressDialog(
            formatName = exportingFormat?.displayName.orEmpty(),
            progress = exportProgress,
            onCancel = { cancelActiveExport() }
        )
    }

    if (showCompletionDialog && completedExportUri != null && completedExportFormat != null) {
        val uri = completedExportUri!!
        val format = completedExportFormat!!

        AlertDialog(
            onDismissRequest = {
                showCompletionDialog = false
                onBack()
            },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )
            },
            title = {
                Text("Export Complete!", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Format: ${format.displayName}")
                    Text("Saved to selected file destination.")
                }
            },
            confirmButton = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, format.mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            try {
                                context.startActivity(Intent.createChooser(intent, "Open with"))
                            } catch (_: Exception) {
                                Toast.makeText(
                                    context,
                                    "Saved to ${mediaStoreRelativePathFor(format)}, but no app on this device can open/share it directly.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        modifier = Modifier.testTag("open_file_button")
                    ) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Open")
                    }

                    Button(
                        onClick = {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = format.mimeType
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            try {
                                context.startActivity(Intent.createChooser(intent, "Share file"))
                            } catch (_: Exception) {
                                Toast.makeText(
                                    context,
                                    "Saved to ${mediaStoreRelativePathFor(format)}, but no app on this device can open/share it directly.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        modifier = Modifier.testTag("share_file_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Share")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCompletionDialog = false
                        onBack()
                    }
                ) {
                    Text("Done")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)
            ) {
                Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            Text(
                                "Export Project",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 1.dp
                        )
                    }
                }
            },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            // Resolution
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Resolution (${currentDims.first}×${currentDims.second})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ExportResolution.entries.size) { index ->
                        val res = ExportResolution.entries[index]
                        val resSupported = remember(activeProject, selectedCodec, selectedFps, res) {
                            val p = activeProject ?: return@remember true
                            val (w, h) = computeExportDimensions(p.width, p.height, res)
                            Mp4Exporter.isResolutionSupported(selectedCodec.id, w, h, selectedFps)
                        }
                        val resLabel = if (res == ExportResolution.NATIVE) {
                            val projH = activeProject?.height?.coerceAtLeast(2) ?: 1920
                            "${even(projH)}p"
                        } else {
                            res.label
                        }
                        ExportCompactChip(
                            label = resLabel,
                            selected = selectedResolution == res,
                            enabled = resSupported,
                            testTag = "export_res_${res.name.lowercase()}",
                            onClick = { selectedResolution = res }
                        )
                    }
                }
                if (selectedResolution == ExportResolution.P1440 || selectedResolution == ExportResolution.P2160) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "High-res exports use ~33 MB per 4K frame. Keep Frame Interpolation Off on low-memory devices.",
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }

            // Frame Rate
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Frame Rate",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(fpsChoices.size) { idx ->
                        val fps = fpsChoices[idx]
                        ExportCompactChip(
                            label = "$fps fps",
                            selected = selectedFps == fps,
                            enabled = true,
                            testTag = "export_fps_$fps",
                            onClick = { selectedFps = fps }
                        )
                    }
                }
            }

            // Quality (Bitrate Tier) & Explicit Video / Audio Bitrate
            val effectiveVideoBps = selectedVideoBitrate.bitrateBps ?: Mp4Exporter.computeTargetBitrate(
                width = currentDims.first,
                height = currentDims.second,
                fps = selectedFps,
                bitsPerPixel = selectedQuality.bitsPerPixel
            )
            val effectiveVideoMbpsLabel = String.format("%.1f Mbps", effectiveVideoBps / 1_000_000f)

            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Video Quality ($effectiveVideoMbpsLabel)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ExportQuality.entries.size) { idx ->
                        val q = ExportQuality.entries[idx]
                        ExportCompactChip(
                            label = q.label,
                            selected = selectedQuality == q && selectedVideoBitrate == ExportVideoBitrate.AUTO,
                            enabled = true,
                            testTag = "export_quality_${q.name.lowercase()}",
                            onClick = {
                                selectedQuality = q
                                selectedVideoBitrate = ExportVideoBitrate.AUTO
                            }
                        )
                    }
                }
            }

            // Video Bitrate
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Video Bitrate",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ExportVideoBitrate.entries.size) { idx ->
                        val br = ExportVideoBitrate.entries[idx]
                        ExportCompactChip(
                            label = br.label,
                            selected = selectedVideoBitrate == br,
                            enabled = true,
                            testTag = "export_video_bitrate_${br.name.lowercase()}",
                            onClick = { selectedVideoBitrate = br }
                        )
                    }
                }
            }

            // Audio Bitrate (1 kbps to 1024 kbps with snapping)
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Audio Bitrate",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TypeableValueChip(
                        value = audioBitrateKbps,
                        label = "Audio Bitrate",
                        range = 1f..1024f,
                        unit = "kbps",
                        snapToInt = true,
                        onValueCommitted = { audioBitrateKbps = it }
                    )
                }
                SnappingSlider(
                    value = audioBitrateKbps,
                    onValueChange = { audioBitrateKbps = it },
                    valueRange = 1f..1024f,
                    paramName = "Audio Bitrate",
                    customSnapPoints = AUDIO_BITRATE_SNAPS_KBPS.map { it.toFloat() },
                    snapToInt = true,
                    modifier = Modifier.fillMaxWidth().height(28.dp).testTag("export_audio_bitrate_slider")
                )
            }

            // Codec
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Codec",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ExportCodec.entries.size) { idx ->
                        val codec = ExportCodec.entries[idx]
                        val enabled = codec == ExportCodec.AVC || hevcSupported
                        ExportCompactChip(
                            label = codec.label,
                            selected = selectedCodec == codec,
                            enabled = enabled,
                            testTag = "export_codec_${codec.id}",
                            onClick = { selectedCodec = codec }
                        )
                    }
                }
            }

            // Frame Interpolation
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Frame Interpolation",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        ExportCompactChip(
                            label = "Off",
                            selected = selectedInterpolationMode == InterpolationMode.OFF,
                            enabled = true,
                            testTag = "export_interp_off",
                            onClick = { selectedInterpolationMode = InterpolationMode.OFF }
                        )
                    }
                    item {
                        ExportCompactChip(
                            label = "Frame Blending",
                            selected = selectedInterpolationMode == InterpolationMode.FRAME_BLENDING,
                            enabled = true,
                            testTag = "export_interp_blend",
                            onClick = { selectedInterpolationMode = InterpolationMode.FRAME_BLENDING }
                        )
                    }
                    item {
                        ExportCompactChip(
                            label = "Optical Flow (Slow)",
                            selected = selectedInterpolationMode == InterpolationMode.OPTICAL_FLOW,
                            enabled = true,
                            testTag = "export_interp_flow",
                            onClick = { selectedInterpolationMode = InterpolationMode.OPTICAL_FLOW }
                        )
                    }
                }

                val hintText = when (selectedInterpolationMode) {
                    InterpolationMode.OFF -> "No interpolation. Fastest and sharpest export."
                    InterpolationMode.FRAME_BLENDING -> "Blends adjacent frames (~2x render time; may cause ghosting on fast motion)."
                    InterpolationMode.OPTICAL_FLOW -> "FlowKit DIS optical flow — smooth slow motion (slower CPU render)."
                }
                Text(
                    hintText,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                thickness = 1.dp
            )

            Text(
                "Export format",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )

            val projName = activeProject?.name ?: projectId
            val projBpm = activeProject?.bpm?.toInt() ?: 120
            val effectiveAudioBitrateLabel = "${audioBitrateKbps.toInt()} kbps"

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportOptionButton(
                        title = "Video (MP4)",
                        subtitle = "${selectedCodec.label} · ${currentDims.first}×${currentDims.second} @ ${selectedFps}fps",
                        icon = Icons.Rounded.Movie,
                        testTag = "export_mp4_button",
                        onClick = { exportToMediaStore(ExportFormat.MP4) },
                        isSecondary = false,
                        modifier = Modifier.weight(1f)
                    )
                    ExportOptionButton(
                        title = "Motion Photo",
                        subtitle = "JPG + MP4 · ${currentDims.first}×${currentDims.second}",
                        icon = Icons.Rounded.MotionPhotosOn,
                        testTag = "export_motion_photo_button",
                        onClick = { exportToMediaStore(ExportFormat.MOTION_PHOTO) },
                        isSecondary = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportOptionButton(
                        title = "Animated GIF",
                        subtitle = "Looping web format",
                        icon = Icons.Rounded.Gif,
                        testTag = "export_gif_button",
                        onClick = { exportToMediaStore(ExportFormat.GIF) },
                        isSecondary = true,
                        modifier = Modifier.weight(1f)
                    )
                    ExportOptionButton(
                        title = "Acidized WAV",
                        subtitle = "44.1 kHz · $projBpm BPM",
                        icon = Icons.Rounded.GraphicEq,
                        testTag = "export_acid_wav_button",
                        onClick = { exportToMediaStore(ExportFormat.ACID_WAV) },
                        isSecondary = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportOptionButton(
                        title = "MP3 Audio",
                        subtitle = "44.1 kHz · $effectiveAudioBitrateLabel",
                        icon = Icons.Rounded.AudioFile,
                        testTag = "export_mp3_button",
                        onClick = { exportToMediaStore(ExportFormat.MP3) },
                        isSecondary = true,
                        modifier = Modifier.weight(1f)
                    )
                    ExportOptionButton(
                        title = "OGG Audio",
                        subtitle = "48 kHz Opus · $effectiveAudioBitrateLabel",
                        icon = Icons.Rounded.LibraryMusic,
                        testTag = "export_ogg_button",
                        onClick = { exportToMediaStore(ExportFormat.OGG) },
                        isSecondary = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportOptionButton(
                        title = "PNG Sequence",
                        subtitle = "Lossless frames (.zip)",
                        icon = Icons.Rounded.Image,
                        testTag = "export_png_button",
                        onClick = { pngLauncher.launch(buildExportFilename(projName, ExportFormat.PNG_SEQUENCE)) },
                        isSecondary = true,
                        modifier = Modifier.weight(1f)
                    )
                    ExportOptionButton(
                        title = "Project (.mcha)",
                        subtitle = "Archive for editing later",
                        icon = Icons.Rounded.FolderZip,
                        testTag = "export_project_button",
                        onClick = { projectLauncher.launch(buildExportFilename(projName, ExportFormat.PROJECT)) },
                        isSecondary = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun ExportProgressDialog(
    formatName: String,
    progress: Float,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { },
        title = { Text("Exporting $formatName") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            ) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_export_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ExportCompactChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .heightIn(min = 24.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun ExportOptionButton(
    title: String,
    subtitle: String,
    icon: ImageVector,
    testTag: String = "",
    onClick: () -> Unit,
    isSecondary: Boolean = false,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isSecondary) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primary
    val contentColor = if (isSecondary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary
    val borderStroke = if (isSecondary) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        contentColor = contentColor,
        border = borderStroke,
        modifier = modifier
            .fillMaxWidth()
            .height(42.dp)
            .let { if (testTag.isNotEmpty()) it.testTag(testTag) else it }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSecondary) MaterialTheme.colorScheme.primary else contentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    fontSize = 11.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    color = if (isSecondary) MaterialTheme.colorScheme.onSurfaceVariant else contentColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
