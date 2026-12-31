package com.dylnezx.matcha.animator.ui.newproject

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.engine.audio.StammerConfig
import com.dylnezx.matcha.animator.engine.audio.StammerMatcherMode
import com.dylnezx.matcha.animator.engine.audio.StammerProgress
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

data class SelectedMediaMeta(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0
)

private fun formatDurationLabel(ms: Long): String {
    if (ms <= 0L) return "Unknown length"
    val totalSec = ms / 1000.0
    val mins = (totalSec / 60).toInt()
    val secs = totalSec % 60
    return if (mins > 0) {
        String.format("%d:%04.1f", mins, secs)
    } else {
        String.format("%.1fs", secs)
    }
}

private suspend fun inspectPickedMedia(
    context: Context,
    uri: Uri,
    isVideo: Boolean
): SelectedMediaMeta = withContext(Dispatchers.IO) {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: if (isVideo) "Carrier Video" else "Modulator Input"
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
            }
        }
    } catch (_: Exception) {
    }

    var durationMs = 0L
    var width = 0
    var height = 0
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        if (isVideo) {
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                width = rawH
                height = rawW
            } else {
                width = rawW
                height = rawH
            }
        }
    } catch (_: Exception) {
    } finally {
        try {
            retriever.release()
        } catch (_: Exception) {
        }
    }
    SelectedMediaMeta(
        uri = uri,
        displayName = name,
        durationMs = durationMs,
        width = width,
        height = height
    )
}

/**
 * Template gallery shown inside NewProjectMenu when the user switches to the "Template" tab.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemplateGalleryContent(
    onSelectStammer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Templates",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Pre-configured video processing pipelines.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        StammerTemplateCard(onClick = onSelectStammer)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StammerTemplateCard(onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outlineVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("template_card_stammer"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, outline)
    ) {
        Column {
            // Flat drafting-grid spectral matcher diagram
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(128.dp)
                    .background(surfaceVariant)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    // Subtle hairline drafting rules
                    val ruleColor = outline.copy(alpha = 0.7f)
                    for (r in 0..2) {
                        val y = size.height * (r / 2f) * 0.54f
                        drawLine(
                            color = ruleColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1f
                        )
                    }

                    // Modulator spectrum bars (calm monochrome Matcha)
                    val barCount = 24
                    val gap = size.width * 0.015f
                    val barW = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(3f)
                    val heights = floatArrayOf(
                        0.28f, 0.52f, 0.80f, 0.44f, 0.92f, 0.65f, 0.38f, 0.74f,
                        0.96f, 0.58f, 0.34f, 0.86f, 0.62f, 0.46f, 0.90f, 0.72f,
                        0.40f, 0.68f, 0.84f, 0.48f, 0.32f, 0.76f, 0.54f, 0.30f
                    )
                    val topZoneH = size.height * 0.54f
                    for (i in 0 until barCount) {
                        val h = topZoneH * heights[i]
                        val x = i * (barW + gap)
                        val isPeak = heights[i] >= 0.82f
                        drawRoundRect(
                            color = if (isPeak) primary else primary.copy(alpha = 0.36f),
                            topLeft = Offset(x, topZoneH - h),
                            size = Size(barW, h),
                            cornerRadius = CornerRadius(2f, 2f)
                        )
                    }

                    // Hairline frame-cut ruler & ticks
                    val rulerY = size.height * 0.66f
                    drawLine(
                        color = outline,
                        start = Offset(0f, rulerY),
                        end = Offset(size.width, rulerY),
                        strokeWidth = 1f
                    )
                    val sliceCount = 8
                    val sliceGap = 6f
                    val sliceW = (size.width - sliceGap * (sliceCount - 1)) / sliceCount
                    for (s in 0..sliceCount) {
                        val tickX = (s * (sliceW + sliceGap)).coerceAtMost(size.width)
                        drawLine(
                            color = outline,
                            start = Offset(tickX, rulerY - 5f),
                            end = Offset(tickX, rulerY + 5f),
                            strokeWidth = 1f
                        )
                    }

                    // Rearranged carrier video slices
                    val sliceY = size.height * 0.78f
                    val sliceH = size.height * 0.20f
                    val sliceWeights = floatArrayOf(0.85f, 0.32f, 0.55f, 0.26f, 0.72f, 0.40f, 0.90f, 0.35f)
                    for (s in sliceWeights.indices) {
                        drawRoundRect(
                            color = primary.copy(alpha = sliceWeights[s]),
                            topLeft = Offset(s * (sliceW + sliceGap), sliceY),
                            size = Size(sliceW, sliceH),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                    }
                }
            }

            HorizontalDivider(color = outline, thickness = 1.dp)

            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "Stammer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Video + Modulator · Mel-binned FFT · Direct MP4 export",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Text(
                    text = "Recreate a modulator sound by slicing and rearranging a carrier video's frames to match its spectrum.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StammerMatcherMode.entries.forEach { mode ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, outline)
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = outline, thickness = 1.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Open template",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Open Stammer template",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Stammer Template configuration & processing screen.
 * Allows picking required carrier video + modulator input, tweaking FFT matcher settings,
 * and shows live progress while Stammer synthesizes the project.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StammerTemplateSetupScreen(
    defaultProjectName: String,
    uiState: StammerUiState,
    onBack: () -> Unit,
    onGenerate: (
        name: String,
        carrierUri: Uri,
        modulatorUri: Uri,
        config: StammerConfig
    ) -> Unit,
    onCancel: () -> Unit,
    onDismissError: () -> Unit,
    onDismissComplete: () -> Unit = onDismissError,
    initialCarrierMedia: SelectedMediaMeta? = null,
    initialModulatorMedia: SelectedMediaMeta? = null
) {
    val context = LocalContext.current
    val isProcessing = uiState is StammerUiState.Processing

    BackHandler {
        if (isProcessing) {
            onCancel()
        } else {
            onBack()
        }
    }

    var projectName by remember { mutableStateOf(defaultProjectName) }
    var hasEditedName by remember { mutableStateOf(false) }
    LaunchedEffect(defaultProjectName) {
        if (!hasEditedName) projectName = defaultProjectName
    }

    var carrierMedia by remember { mutableStateOf(initialCarrierMedia) }
    var modulatorMedia by remember { mutableStateOf(initialModulatorMedia) }
    var pendingCarrierUri by remember { mutableStateOf<Uri?>(null) }
    var pendingModulatorUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(pendingCarrierUri) {
        val uri = pendingCarrierUri ?: return@LaunchedEffect
        carrierMedia = inspectPickedMedia(context, uri, isVideo = true)
        pendingCarrierUri = null
    }
    LaunchedEffect(pendingModulatorUri) {
        val uri = pendingModulatorUri ?: return@LaunchedEffect
        modulatorMedia = inspectPickedMedia(context, uri, isVideo = false)
        pendingModulatorUri = null
    }

    var matcherMode by remember { mutableStateOf(StammerMatcherMode.WEIGHTED) }
    var frameLengthMs by remember { mutableFloatStateOf(80f) }
    var bandCount by remember { mutableFloatStateOf(32f) }
    var crossfadeMs by remember { mutableFloatStateOf(6f) }
    var normalizeVolume by remember { mutableStateOf(true) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pendingCarrierUri = uri
        }
    }

    val modulatorPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingModulatorUri = uri
        }
    }

    val canCreate = carrierMedia != null && modulatorMedia != null && !isProcessing

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("stammer_setup_screen")
    ) {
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
                                .height(52.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { if (isProcessing) onCancel() else onBack() },
                                modifier = Modifier.testTag("stammer_back_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            Text(
                                text = "Stammer Template",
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (uiState is StammerUiState.Error) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stammer_error_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = uiState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onDismissError) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss error",
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = projectName,
                    onValueChange = {
                        projectName = it
                        hasEditedName = true
                    },
                    label = { Text("Output Video Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stammer_project_name_input")
                )

                Text(
                    text = "Required Inputs",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )

                MediaInputPickerCard(
                    title = "Carrier Video Input",
                    subtitle = "Video whose audio & frames get rearranged",
                    icon = Icons.Rounded.Movie,
                    media = carrierMedia,
                    onPick = {
                        videoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                        )
                    },
                    testTag = "stammer_pick_video_button"
                )

                MediaInputPickerCard(
                    title = "Modulator Input",
                    subtitle = "Target audio or video to recreate",
                    icon = Icons.Rounded.AudioFile,
                    media = modulatorMedia,
                    onPick = {
                        modulatorPicker.launch(arrayOf("audio/*", "video/*"))
                    },
                    testTag = "stammer_pick_modulator_button"
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                Text(
                    text = "Matcher Mode",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StammerMatcherMode.entries.forEach { mode ->
                        val selected = mode == matcherMode
                        FilterChip(
                            selected = selected,
                            onClick = { matcherMode = mode },
                            label = { Text(mode.label, fontSize = 12.sp, maxLines = 1) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("stammer_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = matcherMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Spectral Settings",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )

                        SettingSliderRow(
                            label = "Frame Length",
                            valueText = "${frameLengthMs.roundToInt()} ms",
                            value = frameLengthMs,
                            onValueChange = { frameLengthMs = it },
                            valueRange = 30f..400f,
                            snapPoints = listOf(40f, 60f, 80f, 100f, 120f, 160f, 200f, 300f),
                            testTag = "stammer_frame_length_slider"
                        )

                        SettingSliderRow(
                            label = "Frequency Bands",
                            valueText = "${bandCount.roundToInt()} Mel bins",
                            value = bandCount,
                            onValueChange = { bandCount = it },
                            valueRange = 16f..64f,
                            snapPoints = listOf(16f, 24f, 32f, 48f, 64f),
                            testTag = "stammer_bands_slider"
                        )

                        SettingSliderRow(
                            label = "Frame Crossfade",
                            valueText = "${crossfadeMs.roundToInt()} ms",
                            value = crossfadeMs,
                            onValueChange = { crossfadeMs = it },
                            valueRange = 0f..25f,
                            snapPoints = listOf(0f, 5f, 6f, 10f, 15f, 20f),
                            testTag = "stammer_crossfade_slider"
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Match Modulator Volume",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Scale each carrier slice to modulator loudness",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = normalizeVolume,
                                onCheckedChange = { normalizeVolume = it },
                                modifier = Modifier.testTag("stammer_normalize_switch")
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    enabled = canCreate,
                    onClick = {
                        val c = carrierMedia ?: return@Button
                        val m = modulatorMedia ?: return@Button
                        val finalName = projectName.trim().ifBlank { defaultProjectName }
                        onGenerate(
                            finalName,
                            c.uri,
                            m.uri,
                            StammerConfig(
                                mode = matcherMode,
                                frameLengthMs = frameLengthMs.roundToInt(),
                                bandCount = bandCount.roundToInt(),
                                crossfadeMs = crossfadeMs.roundToInt(),
                                normalizeVolume = normalizeVolume
                            )
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("stammer_create_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (canCreate) "Generate & Export Video" else "Select Video & Modulator",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }

        AnimatedVisibility(
            visible = uiState is StammerUiState.Processing,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180))
        ) {
            val progress = (uiState as? StammerUiState.Processing)?.progress
                ?: StammerProgress("Starting Stammer...", 0.05f)
            StammerLoadingOverlay(
                progress = progress,
                onCancel = onCancel
            )
        }

        if (uiState is StammerUiState.Completed) {
            StammerExportCompleteDialog(
                completed = uiState,
                onOpen = {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uiState.outputUri, "video/mp4")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(Intent.createChooser(intent, "Open video"))
                    } catch (_: Exception) {
                        Toast.makeText(
                            context,
                            "Saved to Movies/MchaEditor, but no app can open it directly.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onShare = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uiState.outputUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(Intent.createChooser(intent, "Share Stammer video"))
                    } catch (_: Exception) {
                        Toast.makeText(
                            context,
                            "Saved to Movies/MchaEditor, but no app can share it directly.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onExportAnother = onDismissComplete,
                onDone = {
                    onDismissComplete()
                    onBack()
                }
            )
        }
    }
}

@Composable
private fun MediaInputPickerCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    media: SelectedMediaMeta?,
    onPick: () -> Unit,
    testTag: String
) {
    val isSelected = media != null
    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val containerColor = MaterialTheme.colorScheme.surface

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onPick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Rounded.CheckCircle else icon,
                    contentDescription = title,
                    tint = if (isSelected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (media != null) {
                    Text(
                        text = media.displayName,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaParts = buildList {
                        if (media.width > 0 && media.height > 0) add("${media.width}×${media.height}")
                        if (media.durationMs > 0L) add(formatDurationLabel(media.durationMs))
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" • "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedButton(
                onClick = onPick,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                if (media == null) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Pick", fontSize = 12.sp)
                } else {
                    Text("Change", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun SettingSliderRow(
    label: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    snapPoints: List<Float>,
    testTag: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        SnappingSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            paramName = label,
            customSnapPoints = snapPoints,
            snapToInt = true,
            modifier = Modifier
                .height(34.dp)
                .testTag(testTag)
        )
    }
}

@Composable
private fun StammerLoadingOverlay(
    progress: StammerProgress,
    onCancel: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val infiniteTransition = rememberInfiniteTransition(label = "stammer_loading_bars")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "stammer_wave_phase"
    )
    val clampedProgress = progress.fraction.coerceIn(0f, 1f)
    val pct = (clampedProgress * 100f).roundToInt()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f))
            .clickable(enabled = false) {}
            .testTag("stammer_loading_view"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .padding(horizontal = 24.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                ) {
                    val bars = 16
                    val gap = 6f
                    val barW = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(4f)
                    val midY = size.height / 2f
                    for (i in 0 until bars) {
                        val wave = abs(sin(phase + i * 0.45f))
                        val barH = (size.height * (0.22f + 0.72f * wave)).coerceAtLeast(8f)
                        drawRoundRect(
                            color = if (i % 3 == 0) tertiary else primary,
                            topLeft = Offset(i * (barW + gap), midY - barH / 2f),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                    }
                }

                Text(
                    text = progress.stage,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (progress.detail.isNotBlank()) {
                    Text(
                        text = progress.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { clampedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Processing & exporting MP4",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("stammer_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun StammerExportCompleteDialog(
    completed: StammerUiState.Completed,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onExportAnother: () -> Unit,
    onDone: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onExportAnother,
        shape = RoundedCornerShape(14.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("stammer_export_complete_view"),
        icon = {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = "Video exported",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = completed.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Saved to Movies/MchaEditor",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${formatDurationLabel(completed.durationMs)} • ${completed.sliceCount} matched slices",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        confirmButton = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpen,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("stammer_open_video_button")
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Open")
                }
                Button(
                    onClick = onShare,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("stammer_share_video_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Share")
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onExportAnother,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("stammer_export_another_button")
                ) {
                    Text("Another")
                }
                TextButton(
                    onClick = onDone,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("stammer_done_button")
                ) {
                    Text("Done")
                }
            }
        }
    )
}
