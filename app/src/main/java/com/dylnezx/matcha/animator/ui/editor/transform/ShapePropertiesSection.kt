package com.dylnezx.matcha.animator.ui.editor.transform

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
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
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.WAVEFORM_ALL_AUDIO_ID
import com.dylnezx.matcha.animator.data.model.getEffectTime
import com.dylnezx.matcha.animator.data.model.updateEffectPropertyVal
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysis
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCombiner
import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.engine.vector.BezierPath
import com.dylnezx.matcha.animator.engine.vector.ShapeTools
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusFilled
import com.dylnezx.matcha.animator.ui.editor.common.KeyframeRhombusOutlined
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import com.dylnezx.matcha.animator.ui.editor.keyframe.SpeedCurveGraphEditorDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun ShapePropertiesSection(
    layer: ShapeLayer,
    currentTimeMs: Long,
    onLayerUpdated: (ShapeLayer) -> Unit,
    onEditPath: () -> Unit,
    onSeek: ((Long) -> Unit)? = null,
    availableLayers: List<Layer> = emptyList(),
    projectBpm: Float = 120f
) {
    val isVector = ShapeTools.isVectorCustomizable(layer.shapeType)
    val isWaveform = layer.shapeType.equals("waveform", ignoreCase = true)
    val paramSpecs = ShapeTools.getShapeParamSpecs(layer.shapeType)
    val shapeTimeMs = getEffectTime(layer, currentTimeMs)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    if (isWaveform) {
        val candidateAudioLayers = remember(availableLayers) {
            val distinct = availableLayers.distinctBy { it.id }
            val audio = distinct.filterIsInstance<AudioLayer>()
            val midi = distinct.filterIsInstance<MidiNoteLayer>()
            val media = distinct.filterIsInstance<MediaLayer>()
            audio + midi + media
        }
        val isAllAudioSelected = layer.waveformAudioLayerId == WAVEFORM_ALL_AUDIO_ID
        val linkedLayer = remember(layer.waveformAudioLayerId, candidateAudioLayers, isAllAudioSelected) {
            if (isAllAudioSelected) null else candidateAudioLayers.find { it.id == layer.waveformAudioLayerId }
        }
        val linkedUri = remember(linkedLayer) {
            when (linkedLayer) {
                is AudioLayer -> linkedLayer.uri
                is MediaLayer -> linkedLayer.uri
                else -> null
            }
        }
        var pickerExpanded by remember { mutableStateOf(false) }
        var isAnalyzing by remember(layer.id, layer.waveformAudioLayerId, linkedUri) { mutableStateOf(false) }
        var analysisState by remember(layer.id, layer.waveformAudioLayerId, linkedUri) { mutableStateOf<AudioAnalysis?>(null) }
        var combinedOverview by remember(layer.id, layer.waveformAudioLayerId, candidateAudioLayers) {
            mutableStateOf<List<Float>?>(null)
        }
        var analysisTrigger by remember { mutableIntStateOf(0) }

        LaunchedEffect(layer.waveformAudioLayerId, linkedLayer?.id, linkedUri, candidateAudioLayers, projectBpm, analysisTrigger) {
            if (isAllAudioSelected) {
                analysisState = null
                if (candidateAudioLayers.isEmpty()) {
                    combinedOverview = null
                    isAnalyzing = false
                } else {
                    isAnalyzing = true
                    val sources = withContext(Dispatchers.IO) {
                        candidateAudioLayers.mapNotNull { candidate ->
                            val analysis = when (candidate) {
                                is MidiNoteLayer -> AudioAnalysisCache.getOrAnalyzeMidi(candidate, projectBpm)
                                is AudioLayer -> {
                                    val uri = candidate.uri
                                    if (uri.isNotBlank() && !uri.startsWith("missing_")) {
                                        AudioAnalysisCache.getOrAnalyzeBlocking(context, uri)
                                    } else null
                                }
                                is MediaLayer -> {
                                    val uri = candidate.uri
                                    if (uri.isNotBlank() && !uri.startsWith("missing_")) {
                                        AudioAnalysisCache.getOrAnalyzeBlocking(context, uri)
                                    } else null
                                }
                                else -> null
                            }
                            if (analysis != null) candidate to analysis else null
                        }
                    }
                    combinedOverview = if (sources.isNotEmpty()) {
                        AudioAnalysisCombiner.combineStaticOverview(
                            sources = sources,
                            barCount = 48,
                            sensitivityPct = 100f,
                            thresholdPct = 0f,
                            beatsEnabled = true,
                            projectBpm = projectBpm
                        )
                    } else null
                    isAnalyzing = false
                }
            } else {
                combinedOverview = null
                when (linkedLayer) {
                    null -> {
                        analysisState = null
                        isAnalyzing = false
                    }
                    is MidiNoteLayer -> {
                        isAnalyzing = false
                        analysisState = AudioAnalysisCache.getOrAnalyzeMidi(linkedLayer, projectBpm)
                    }
                    else -> {
                        val uri = linkedUri
                        if (uri.isNullOrBlank() || uri.startsWith("missing_")) {
                            analysisState = null
                            isAnalyzing = false
                        } else {
                            isAnalyzing = true
                            val res = withContext(Dispatchers.IO) {
                                AudioAnalysisCache.getOrAnalyzeBlocking(context, uri)
                            }
                            analysisState = res
                            isAnalyzing = false
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Audio Waveform Source",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                isAnalyzing && isAllAudioSelected -> "Analyzing all audio sources..."
                                isAnalyzing -> "Analyzing ${linkedLayer?.name ?: "audio"}..."
                                isAllAudioSelected && candidateAudioLayers.isEmpty() ->
                                    "All existing audio (add an audio layer)"
                                isAllAudioSelected ->
                                    "Synced to all ${candidateAudioLayers.size} audio sources"
                                linkedLayer != null -> "Synced to ${linkedLayer.name}"
                                else -> "Pick an audio layer to drive the waveform"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (linkedLayer != null || (isAllAudioSelected && candidateAudioLayers.isNotEmpty())) {
                        IconButton(
                            onClick = {
                                if (isAllAudioSelected) {
                                    candidateAudioLayers.forEach { candidate ->
                                        val cUri = when (candidate) {
                                            is AudioLayer -> candidate.uri
                                            is MediaLayer -> candidate.uri
                                            else -> null
                                        }
                                        if (!cUri.isNullOrBlank()) {
                                            AudioAnalysisCache.invalidate(cUri, context)
                                        }
                                    }
                                    Toast.makeText(context, "Re-analyzing all existing audio...", Toast.LENGTH_SHORT).show()
                                } else {
                                    if (!linkedUri.isNullOrBlank()) {
                                        AudioAnalysisCache.invalidate(linkedUri, context)
                                    }
                                    Toast.makeText(context, "Re-analyzing ${linkedLayer?.name ?: "audio"}...", Toast.LENGTH_SHORT).show()
                                }
                                analysisTrigger++
                            },
                            enabled = !isAnalyzing,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("waveform_refresh_audio_button")
                        ) {
                            if (isAnalyzing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Re-analyze audio"
                                )
                            }
                        }
                    }
                }

                // Mini overview preview of analyzed audio (or flat resting baseline before analysis/link)
                val previewSamples = remember(analysisState, combinedOverview, isAllAudioSelected) {
                    if (isAllAudioSelected) {
                        combinedOverview ?: List(48) { 0f }
                    } else {
                        analysisState?.staticOverview(barCount = 48, sensitivityPct = 100f, thresholdPct = 0f)?.toList()
                            ?: List(48) { 0f }
                    }
                }
                val previewColor = MaterialTheme.colorScheme.primary
                val previewBg = MaterialTheme.colorScheme.surface
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(previewBg)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val barCount = previewSamples.size.coerceAtMost(72)
                        if (barCount > 0) {
                            val step = previewSamples.size.toFloat() / barCount
                            val slotW = size.width / barCount
                            val barW = (slotW * 0.65f).coerceAtLeast(1.5f)
                            val centerY = size.height / 2f
                            for (i in 0 until barCount) {
                                val idx = (i * step).toInt().coerceIn(0, previewSamples.lastIndex)
                                val amp = previewSamples[idx].coerceIn(0.06f, 1f)
                                val h = size.height * amp
                                val x = i * slotW + (slotW - barW) * 0.5f
                                drawRoundRect(
                                    color = previewColor,
                                    topLeft = Offset(x, centerY - h * 0.5f),
                                    size = Size(barW, h),
                                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                                )
                            }
                        }
                    }
                }

                // Audio Layer Picker Button + Dropdown
                Box(modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = { pickerExpanded = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("waveform_pick_audio_button")
                    ) {
                        if (isAnalyzing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Analyzing Audio...")
                        } else {
                            Icon(
                                imageVector = if (isAllAudioSelected) Icons.Filled.LibraryMusic else Icons.Filled.MusicNote,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isAllAudioSelected -> "All Existing Audio"
                                    linkedLayer != null -> linkedLayer.name
                                    else -> "Pick Audio Layer"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Rounded.ArrowDropDown,
                                contentDescription = "Select Audio Layer"
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = pickerExpanded,
                        onDismissRequest = { pickerExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("No Audio (Resting Baseline)") },
                            leadingIcon = {
                                Icon(Icons.Filled.GraphicEq, contentDescription = null)
                            },
                            trailingIcon = if (layer.waveformAudioLayerId == null) {
                                { Icon(Icons.Filled.Check, contentDescription = "Selected") }
                            } else null,
                            onClick = {
                                pickerExpanded = false
                                onLayerUpdated(layer.copy(waveformAudioLayerId = null))
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("waveform_source_procedural")
                        )
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text("All Existing Audio", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = if (candidateAudioLayers.isEmpty()) {
                                            "Combines all audio, MIDI & media in scene"
                                        } else {
                                            "Mixes all ${candidateAudioLayers.size} audio, MIDI & media layers"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.LibraryMusic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            trailingIcon = if (isAllAudioSelected) {
                                { Icon(Icons.Filled.Check, contentDescription = "Selected") }
                            } else null,
                            onClick = {
                                pickerExpanded = false
                                onLayerUpdated(layer.copy(waveformAudioLayerId = WAVEFORM_ALL_AUDIO_ID))
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("waveform_source_all_audio")
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        if (candidateAudioLayers.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("No individual audio layers in scene yet") },
                                enabled = false,
                                onClick = {}
                            )
                        } else {
                            candidateAudioLayers.forEach { candidate ->
                                val typeLabel = when (candidate) {
                                    is AudioLayer -> "Audio"
                                    is MidiNoteLayer -> "MIDI"
                                    is MediaLayer -> "Video/Media"
                                    else -> "Layer"
                                }
                                val itemIcon = when (candidate) {
                                    is MediaLayer -> Icons.Filled.Movie
                                    else -> Icons.Filled.MusicNote
                                }
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(candidate.name, fontWeight = FontWeight.Medium)
                                            Text(
                                                text = "$typeLabel • ${String.format("%.1fs", candidate.durationMs / 1000f)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    leadingIcon = { Icon(itemIcon, contentDescription = null) },
                                    trailingIcon = if (linkedLayer?.id == candidate.id) {
                                        { Icon(Icons.Filled.Check, contentDescription = "Selected") }
                                    } else null,
                                    onClick = {
                                        pickerExpanded = false
                                        onLayerUpdated(layer.copy(waveformAudioLayerId = candidate.id))
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("waveform_source_${candidate.id}")
                                )
                            }
                        }
                    }
                }

                // Waveform Visual Style Selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Waveform Style",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("bars" to "Bars", "wave" to "Wave", "line" to "Line").forEach { (styleKey, styleLabel) ->
                            val selected = layer.waveformStyle.equals(styleKey, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val nextStroke = if (styleKey == "line" && layer.strokeWidth <= 0f) 6f else layer.strokeWidth
                                    onLayerUpdated(layer.copy(waveformStyle = styleKey, strokeWidth = nextStroke))
                                },
                                label = { Text(styleLabel) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("waveform_style_$styleKey")
                            )
                        }
                    }
                }

                // Waveform Analysis Mode Selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Waveform Mode",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val normalizedMode = when (layer.waveformMode.lowercase()) {
                        "live", "scroll" -> "scroll"
                        "level" -> "level"
                        "static" -> "static"
                        else -> "spectrum"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "spectrum" to "Spectrum",
                            "level" to "Level",
                            "scroll" to "Scroll",
                            "static" to "Static"
                        ).forEach { (modeKey, modeLabel) ->
                            val selected = normalizedMode == modeKey
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val nextSignal = if (modeKey == "level") "rms" else "spectrum"
                                    onLayerUpdated(layer.copy(waveformMode = modeKey, waveformSignal = nextSignal))
                                },
                                label = { Text(modeLabel, maxLines = 1) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("waveform_mode_$modeKey")
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isVector) "Custom Vector Path" else "Shape Adjustments",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (!isVector) {
                        Text(
                            text = if (isWaveform) "Adjustable waveform geometry & bars" else "Adjustable parameters • Parametric shape",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = if (layer.bezierPathKeyframes.size > 1) {
                                "${layer.bezierPathKeyframes.size} vector morph keyframes"
                            } else {
                                "Keyframable node & tangent morphing"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!isVector && layer.shapeParams.isNotEmpty()) {
                    IconButton(
                        onClick = { onLayerUpdated(layer.copy(shapeParams = emptyMap())) },
                        modifier = Modifier.testTag("reset_shape_params_button")
                    ) {
                        Icon(
                            Icons.Rounded.RestartAlt,
                            contentDescription = "Reset Shape Adjustments",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (isVector) {
                val activeJson = BezierPath.evaluateKeyframesToJson(
                    layer.bezierPathKeyframes,
                    layer.bezierPathData,
                    shapeTimeMs
                )
                val parsed = if (activeJson.isNotBlank()) {
                    BezierPath.fromJson(activeJson)
                } else {
                    BezierPath.createDefaultPath()
                }
                val kfs = layer.bezierPathKeyframes
                val isAnimated = kfs.size > 1
                val activeKf = kfs.firstOrNull { abs(it.timeMs - shapeTimeMs) <= 75L }
                val hasKeyframeNear = activeKf != null
                var editingVectorKeyframe by remember { mutableStateOf<Keyframe<String>?>(null) }

                if (editingVectorKeyframe != null) {
                    SpeedCurveGraphEditorDialog(
                        curve = editingVectorKeyframe!!.curve,
                        title = "Vector Morph Curve",
                        onCurveSelected = { newCurve ->
                            val updated = BezierPath.updateKeyframeCurve(
                                kfs,
                                editingVectorKeyframe!!.timeMs,
                                newCurve
                            )
                            onLayerUpdated(layer.copy(bezierPathKeyframes = updated))
                            editingVectorKeyframe = null
                        },
                        onDismiss = { editingVectorKeyframe = null }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${parsed.knots.size} anchor knots • ${if (parsed.isClosed) "Closed" else "Open"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = onEditPath,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("edit_vector_path_button")
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Customize Vector", style = MaterialTheme.typography.labelLarge)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Vector Path Keyframes",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Playhead: ${String.format("%.2fs", shapeTimeMs / 1000f)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (activeKf != null) {
                            IconButton(
                                onClick = { editingVectorKeyframe = activeKf },
                                modifier = Modifier.testTag("vector_path_curve_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Timeline,
                                    contentDescription = "Edit Vector Morph Curve",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                val nextKfs = BezierPath.toggleKeyframe(
                                    keyframes = kfs,
                                    timeMs = shapeTimeMs,
                                    currentPathJson = activeJson.ifBlank { parsed.toJson() },
                                    baselinePathJson = layer.bezierPathData.ifBlank { parsed.toJson() }
                                )
                                if (nextKfs.size <= 1) {
                                    val staticData = nextKfs.firstOrNull()?.value ?: activeJson
                                    onLayerUpdated(
                                        layer.copy(
                                            bezierPathData = staticData,
                                            bezierPathKeyframes = emptyList()
                                        )
                                    )
                                } else {
                                    onLayerUpdated(layer.copy(bezierPathKeyframes = nextKfs))
                                }
                            },
                            modifier = Modifier.testTag("vector_path_keyframe_toggle")
                        ) {
                            Icon(
                                imageVector = if (isAnimated && hasKeyframeNear) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                contentDescription = "Toggle Vector Path Keyframe",
                                tint = when {
                                    isAnimated && hasKeyframeNear -> MaterialTheme.colorScheme.primary
                                    isAnimated -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (kfs.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        kfs.sortedBy { it.timeMs }.forEach { kf ->
                            val isCur = abs(kf.timeMs - shapeTimeMs) <= 75L
                            Surface(
                                color = if (isCur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                shape = CircleShape,
                                modifier = Modifier
                                    .clickable {
                                        onSeek?.invoke(layer.startTimeMs + kf.timeMs)
                                        editingVectorKeyframe = kf
                                    }
                                    .testTag("vector_kf_chip_${kf.timeMs}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "${String.format("%.2f", kf.timeMs / 1000f)}s",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (kfs.size > 1) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove vector keyframe",
                                            tint = if (isCur) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clickable {
                                                    val remaining = BezierPath.deleteKeyframe(kfs, kf.timeMs)
                                                    if (remaining.size <= 1) {
                                                        val staticData = remaining.firstOrNull()?.value ?: activeJson
                                                        onLayerUpdated(
                                                            layer.copy(
                                                                bezierPathData = staticData,
                                                                bezierPathKeyframes = emptyList()
                                                            )
                                                        )
                                                    } else {
                                                        onLayerUpdated(layer.copy(bezierPathKeyframes = remaining))
                                                    }
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val activeMode = layer.waveformMode.lowercase()
                val visibleSpecs = if (isWaveform) {
                    paramSpecs.filter { spec ->
                        when (spec.key) {
                            "lowHz", "highHz", "peakHold" -> activeMode !in setOf("level", "scroll", "live", "static")
                            "windowSec" -> activeMode == "scroll" || activeMode == "live"
                            "smoothing" -> activeMode !in setOf("scroll", "live", "static")
                            else -> true
                        }
                    }
                } else {
                    paramSpecs
                }
                visibleSpecs.forEach { spec ->
                    val kfs = layer.shapeParams[spec.key] ?: listOf(Keyframe(0L, spec.defaultVal))
                    val rawEvaluated = KeyframeInterpolator.evaluateFloat(kfs, shapeTimeMs, spec.defaultVal)
                        .coerceIn(spec.minVal, spec.maxVal)
                    val displayVal = if (spec.isInteger) rawEvaluated.roundToInt().toFloat() else rawEvaluated
                    val isAnimated = kfs.size > 1
                    val hasKeyframeAtCursor = kfs.any { abs(it.timeMs - shapeTimeMs) <= 75L }

                    val formattedValue = when {
                        spec.isInteger && spec.unit.isNotEmpty() -> "${displayVal.roundToInt()}${spec.unit}"
                        spec.isInteger -> "${displayVal.roundToInt()}"
                        spec.unit == "x" -> String.format("%.2fx", displayVal)
                        spec.unit == "s" -> String.format("%.1fs", displayVal)
                        spec.unit.isNotEmpty() -> "${displayVal.roundToInt()}${spec.unit}"
                        else -> "${displayVal.roundToInt()}"
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = spec.label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            TypeableValueChip(
                                value = displayVal,
                                label = spec.label,
                                range = spec.minVal..spec.maxVal,
                                unit = spec.unit,
                                formattedText = formattedValue,
                                snapToInt = spec.isInteger,
                                onValueCommitted = { newVal ->
                                    val finalVal = if (spec.isInteger) newVal.roundToInt().toFloat() else newVal
                                    val updatedKfs = updateEffectPropertyVal(
                                        keyframes = kfs,
                                        currentTimeMs = shapeTimeMs,
                                        newValue = finalVal,
                                        isAnimated = isAnimated
                                    )
                                    val newMap = layer.shapeParams.toMutableMap()
                                    newMap[spec.key] = updatedKfs
                                    onLayerUpdated(layer.copy(shapeParams = newMap))
                                }
                            )
                            IconButton(
                                onClick = {
                                    val updatedKfs = if (isAnimated) {
                                        if (hasKeyframeAtCursor && kfs.size > 1) {
                                            val remaining = kfs.filterNot { abs(it.timeMs - shapeTimeMs) <= 75L }
                                            if (remaining.isEmpty()) listOf(Keyframe(0L, displayVal)) else remaining
                                        } else {
                                            updateEffectPropertyVal(kfs, shapeTimeMs, displayVal, isAnimated = true)
                                        }
                                    } else {
                                        // Enable animation by keeping static start + adding current point (or toggling at 0ms)
                                        if (shapeTimeMs <= 75L) {
                                            listOf(Keyframe(0L, displayVal), Keyframe(500L, displayVal))
                                        } else {
                                            listOf(Keyframe(0L, kfs.firstOrNull()?.value ?: spec.defaultVal), Keyframe(shapeTimeMs, displayVal))
                                        }
                                    }
                                    val newMap = layer.shapeParams.toMutableMap()
                                    newMap[spec.key] = updatedKfs
                                    onLayerUpdated(layer.copy(shapeParams = newMap))
                                },
                                modifier = Modifier.testTag("shape_param_kf_${spec.key}")
                            ) {
                                Icon(
                                    imageVector = if (isAnimated && hasKeyframeAtCursor) KeyframeRhombusFilled else KeyframeRhombusOutlined,
                                    contentDescription = "Toggle keyframe for ${spec.label}",
                                    tint = when {
                                        isAnimated && hasKeyframeAtCursor -> MaterialTheme.colorScheme.primary
                                        isAnimated -> MaterialTheme.colorScheme.secondary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        SnappingSlider(
                            value = displayVal,
                            onValueChange = { raw ->
                                val newVal = if (spec.isInteger) raw.roundToInt().toFloat() else raw
                                val updatedKfs = updateEffectPropertyVal(
                                    keyframes = kfs,
                                    currentTimeMs = shapeTimeMs,
                                    newValue = newVal,
                                    isAnimated = isAnimated
                                )
                                val newMap = layer.shapeParams.toMutableMap()
                                newMap[spec.key] = updatedKfs
                                onLayerUpdated(layer.copy(shapeParams = newMap))
                            },
                            valueRange = spec.minVal..spec.maxVal,
                            paramName = spec.label,
                            snapToInt = spec.isInteger,
                            steps = if (spec.isInteger) (spec.maxVal - spec.minVal).toInt() - 1 else 0,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shape_param_slider_${spec.key}")
                        )
                    }
                }
            }
        }
    }
}
