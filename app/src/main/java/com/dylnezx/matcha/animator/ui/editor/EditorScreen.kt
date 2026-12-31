package com.dylnezx.matcha.animator.ui.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.data.project.import.MediaRelinker
import com.dylnezx.matcha.animator.engine.render.RenderSurfaceView
import com.dylnezx.matcha.animator.ui.editor.audio.MidiImportTrackDialog
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordBar
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordPhase
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordUiState
import com.dylnezx.matcha.animator.ui.editor.common.CanvasBackgroundSelectorSection
import com.dylnezx.matcha.animator.ui.editor.model3d.Import3DDialog
import com.dylnezx.matcha.animator.ui.editor.relink.RelinkMediaDialog
import com.dylnezx.matcha.animator.ui.editor.shapes.ShapePickerModal
import com.dylnezx.matcha.animator.ui.editor.text.TextLayerDialog
import com.dylnezx.matcha.animator.ui.editor.timeline.MIN_PX_PER_MS
import com.dylnezx.matcha.animator.ui.editor.timeline.TimelineView
import com.dylnezx.matcha.animator.ui.editor.timeline.applySnapping
import com.dylnezx.matcha.animator.ui.editor.timeline.computeFitPxPerMs
import com.dylnezx.matcha.animator.ui.editor.timeline.formatTime
import com.dylnezx.matcha.animator.engine.audio.AcidWavParser
import com.dylnezx.matcha.animator.engine.audio.AudioAnalysisCache
import com.dylnezx.matcha.animator.engine.audio.AudioBpmDetector
import com.dylnezx.matcha.animator.engine.audio.AudioDspPlayer
import com.dylnezx.matcha.animator.engine.audio.MidiFileParser
import com.dylnezx.matcha.animator.engine.audio.ParsedMidiFile
import com.dylnezx.matcha.animator.engine.audio.SoundFontParser
import com.dylnezx.matcha.animator.engine.audio.VoiceAudioRecorder
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onExport: () -> Unit,
    onBack: () -> Unit
) {
    val project by viewModel.project.collectAsState()
    val canUndo by viewModel.canUndo.collectAsState()
    val canRedo by viewModel.canRedo.collectAsState()
    var selectedLayerId by remember { mutableStateOf<String?>(null) }
    var selectedLayerIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var isDrawerOpen by rememberSaveable { mutableStateOf(false) }
    var forceAddMode by rememberSaveable { mutableStateOf(false) }
    var activeDrawerTileName by rememberSaveable { mutableStateOf<String?>(null) }
    var timelinePxPerMs by rememberSaveable { mutableFloatStateOf(-1f) }
    var clipEditMode by rememberSaveable { mutableStateOf(true) }
    var snapEnabled by rememberSaveable { mutableStateOf(true) }
    val activeDrawerTile = remember(activeDrawerTileName) {
        activeDrawerTileName?.let { name -> runCatching { DrawerTile.valueOf(name) }.getOrNull() }
    }
    var showShapePicker by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var showRenameProjectDialog by remember { mutableStateOf(false) }
    var renameProjectInput by remember { mutableStateOf("") }
    var showRelinkDialog by remember { mutableStateOf(false) }
    var showAudioTypeSheet by remember { mutableStateOf(false) }
    var voiceRecordPhase by remember { mutableStateOf(TimelineVoiceRecordPhase.IDLE) }
    var voiceRecordStartTimeMs by remember { mutableLongStateOf(0L) }
    var voiceRecordLayerName by remember { mutableStateOf("Voice 1") }
    var isVoicePreviewPlaying by remember { mutableStateOf(false) }
    var playbackReadySignal by remember { mutableLongStateOf(0L) }
    var showImport3DDialog by remember { mutableStateOf(false) }
    var showCanvasBackgroundDialog by remember { mutableStateOf(false) }
    var pendingImportedMidi by remember { mutableStateOf<ParsedMidiFile?>(null) }
    var isHoldingBeatMarker by remember { mutableStateOf(false) }
    val beatTapTimestamps = remember { mutableStateListOf<Long>() }
    var suggestedTapBpm by remember { mutableStateOf<Float?>(null) }
    val context = LocalContext.current

    if (project == null) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val voiceRecorder = remember(context) { VoiceAudioRecorder(context) }
    val voiceRecorderElapsedMs by voiceRecorder.elapsedMs.collectAsState()
    val voiceRecorderAmplitude by voiceRecorder.amplitude.collectAsState()
    val voiceRecorderClipBars by voiceRecorder.clipWaveformBars.collectAsState()
    val voiceRecorderFile by voiceRecorder.recordedFile.collectAsState()
    val voiceRecorderError by voiceRecorder.errorMessage.collectAsState()
    val voiceRecorderIsRecording by voiceRecorder.isRecording.collectAsState()

    val voicePreviewPlayer = remember(context) {
        AudioDspPlayer(context).apply {
            setListeners(
                onPlayState = { playing -> isVoicePreviewPlaying = playing },
                onPosition = { _ -> }
            )
        }
    }

    val voiceRecordPhaseState = rememberUpdatedState(voiceRecordPhase)
    val isTimelineVoiceCapturingState = rememberUpdatedState(
        voiceRecordPhase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK ||
            voiceRecordPhase == TimelineVoiceRecordPhase.RECORDING
    )

    val currentScene = project!!.scenes.firstOrNull() ?: Scene("empty", 5000L, emptyList())
    val layers = currentScene.layers
    val selectedLayer = layers.findLayerRecursive(selectedLayerId)
    val isSingleLayerSelected = if (isMultiSelectMode) {
        selectedLayerIds.size == 1 && layers.findLayerRecursive(selectedLayerIds.first()) != null
    } else {
        selectedLayer != null
    }
    val singleActiveLayer = if (isMultiSelectMode) {
        if (selectedLayerIds.size == 1) layers.findLayerRecursive(selectedLayerIds.first()) else null
    } else {
        selectedLayer
    }
    var currentTimeMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var playbackEpoch by remember { mutableLongStateOf(0L) }
    var renderSurfaceViewRef by remember { mutableStateOf<RenderSurfaceView?>(null) }
    var showSyncTelemetry by remember { mutableStateOf(false) }
    var syncTelemetryText by remember { mutableStateOf("") }
    val uiTimeMs by remember {
        derivedStateOf {
            if (isPlaying) (currentTimeMs / 100L) * 100L else currentTimeMs
        }
    }
    val coroutineScope = rememberCoroutineScope()

    val audioPlayers = remember { mutableMapOf<String, AudioDspPlayer>() }
    val currentLayersState = rememberUpdatedState(layers)
    val leafLayers = remember(layers) { layers.flattenLeafLayers() }
    val leafAudioMedia = remember(leafLayers) {
        leafLayers.filter { it is AudioLayer || it is MediaLayer || it is MidiNoteLayer }
            .sortedBy { it.startTimeMs }
    }
    val leafAudioMediaState = rememberUpdatedState(leafAudioMedia)
    val carrierSources = remember(leafLayers) {
        leafLayers.mapNotNull { l ->
            when (l) {
                is AudioLayer -> if (l.uri.isNotBlank()) com.dylnezx.matcha.animator.engine.audio.CarrierSourceRef(l.id, l.uri, l.startTimeMs, effectiveVolume(l)) else null
                is MediaLayer -> if (l.uri.isNotBlank()) com.dylnezx.matcha.animator.engine.audio.CarrierSourceRef(l.id, l.uri, l.startTimeMs, effectiveVolume(l)) else null
                else -> null
            }
        }.associateBy { it.layerId }
    }
    val carrierSourcesState = rememberUpdatedState(carrierSources)
    val lifecycleOwner = LocalLifecycleOwner.current

    fun stopTimelineVoiceRecording() {
        voicePreviewPlayer.pause()
        voiceRecorder.stopRecording()
        isPlaying = false
        val file = voiceRecorder.recordedFile.value
        val elapsed = voiceRecorder.elapsedMs.value
        val err = voiceRecorder.errorMessage.value
        voiceRecordPhase = if ((file != null && file.exists() && elapsed > 50L) || err != null) {
            TimelineVoiceRecordPhase.REVIEW
        } else {
            voiceRecorder.discardRecording()
            TimelineVoiceRecordPhase.IDLE
        }
    }

    fun startTimelineVoicePlaybackAndArm(preserveStartMs: Long? = null, preserveName: String? = null) {
        showAudioTypeSheet = false
        isDrawerOpen = false
        forceAddMode = false
        activeDrawerTileName = null
        voicePreviewPlayer.pause()
        val targetStartMs = preserveStartMs ?: currentTimeMs
        voiceRecordStartTimeMs = targetStartMs
        if (preserveName != null) {
            voiceRecordLayerName = preserveName
        } else {
            val voiceCount = currentLayersState.value.count { it is AudioLayer } + 1
            voiceRecordLayerName = "Voice $voiceCount"
        }
        currentTimeMs = targetStartMs
        renderSurfaceViewRef?.setCurrentTimeMs(targetStartMs)
        voiceRecordPhase = TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK
        isPlaying = true
        playbackEpoch++
    }

    val voicePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startTimelineVoicePlaybackAndArm()
        } else {
            voiceRecordPhase = TimelineVoiceRecordPhase.NEEDS_PERMISSION
        }
    }

    fun beginTimelineVoiceRecording() {
        showAudioTypeSheet = false
        isDrawerOpen = false
        forceAddMode = false
        activeDrawerTileName = null
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startTimelineVoicePlaybackAndArm()
        } else {
            isPlaying = false
            voiceRecordPhase = TimelineVoiceRecordPhase.NEEDS_PERMISSION
            voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun discardTimelineVoiceRecording() {
        voicePreviewPlayer.pause()
        val restoreMs = voiceRecordStartTimeMs
        val wasOnTimeline = voiceRecordPhase.let {
            it == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK ||
                it == TimelineVoiceRecordPhase.RECORDING ||
                it == TimelineVoiceRecordPhase.REVIEW
        }
        voiceRecorder.discardRecording()
        isPlaying = false
        voiceRecordPhase = TimelineVoiceRecordPhase.IDLE
        if (wasOnTimeline) {
            val clamped = restoreMs.coerceIn(0L, currentScene.durationMs)
            currentTimeMs = clamped
            renderSurfaceViewRef?.setCurrentTimeMs(clamped)
        }
    }

    fun saveTimelineVoiceRecording() {
        voicePreviewPlayer.pause()
        val file = voiceRecorder.recordedFile.value ?: return
        val duration = voiceRecorder.elapsedMs.value.coerceAtLeast(100L)
        val fallbackName = "Voice ${currentLayersState.value.count { it is AudioLayer } + 1}"
        val finalName = voiceRecordLayerName.ifBlank { fallbackName }
        val newLayer = AudioLayer(
            id = "voice_${System.currentTimeMillis()}",
            name = finalName,
            transform = com.dylnezx.matcha.animator.data.model.Transform(),
            effects = emptyList(),
            startTimeMs = voiceRecordStartTimeMs,
            durationMs = duration,
            uri = Uri.fromFile(file).toString(),
            originalPath = finalName,
            syncToProjectBpm = false,
            sourceDurationMs = duration
        )
        viewModel.addLayer(newLayer, duration)
        selectedLayerId = newLayer.id
        voiceRecorder.resetAfterSave()
        voiceRecordPhase = TimelineVoiceRecordPhase.IDLE
    }

    LaunchedEffect(playbackReadySignal) {
        if (playbackReadySignal > 0L &&
            voiceRecordPhase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK &&
            isPlaying
        ) {
            voiceRecordStartTimeMs = currentTimeMs
            voiceRecordPhase = TimelineVoiceRecordPhase.RECORDING
            voiceRecorder.startRecording()
        }
    }

    LaunchedEffect(isPlaying) {
        if (!isPlaying && voiceRecordPhase == TimelineVoiceRecordPhase.RECORDING) {
            stopTimelineVoiceRecording()
        }
    }

    LaunchedEffect(voiceRecorderIsRecording, voiceRecorderError) {
        if (voiceRecordPhase == TimelineVoiceRecordPhase.RECORDING &&
            !voiceRecorderIsRecording &&
            voiceRecorderError != null
        ) {
            stopTimelineVoiceRecording()
        }
    }

    BackHandler(enabled = voiceRecordPhase != TimelineVoiceRecordPhase.IDLE) {
        if (voiceRecordPhase == TimelineVoiceRecordPhase.RECORDING ||
            voiceRecordPhase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK
        ) {
            stopTimelineVoiceRecording()
        } else {
            discardTimelineVoiceRecording()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                if (voiceRecordPhaseState.value == TimelineVoiceRecordPhase.RECORDING ||
                    voiceRecordPhaseState.value == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK
                ) {
                    stopTimelineVoiceRecording()
                }
                isPlaying = false
                isBuffering = false
                audioPlayers.values.forEach { it.pause() }
                voicePreviewPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            voiceRecorder.release()
            voicePreviewPlayer.release()
            audioPlayers.values.forEach { it.release() }
            audioPlayers.clear()
        }
    }

    LaunchedEffect(leafAudioMedia) {
        val activeIds = leafAudioMedia.map { it.id }.toSet()
        audioPlayers.entries.removeIf { (id, player) ->
            if (!activeIds.contains(id)) {
                player.release()
                true
            } else {
                false
            }
        }
        leafAudioMedia.forEach { layer ->
            if (!audioPlayers.containsKey(layer.id)) {
                audioPlayers[layer.id] = AudioDspPlayer(context)
            }
        }
    }

    val currentSceneDurationState = rememberUpdatedState(currentScene.durationMs)
    val projectBpm = project?.bpm ?: 120f
    val beatsEnabled = project?.beatsAndMeasuresEnabled ?: false
    val currentBpmState = rememberUpdatedState(projectBpm)
    val currentBeatsEnabledState = rememberUpdatedState(beatsEnabled)

    fun audioStretchRatio(layer: Layer, bpm: Float, isBeatsOn: Boolean): Float {
        return layer.effectiveAudioStretchRatio(isBeatsOn, bpm)
    }

    fun seekTo(timeMs: Long) {
        val clamped = timeMs.coerceIn(0L, currentScene.durationMs)
        currentTimeMs = clamped
        renderSurfaceViewRef?.setCurrentTimeMs(clamped)
        if (isPlaying) {
            playbackEpoch++
        }
    }

    LaunchedEffect(currentScene.durationMs) {
        if (currentTimeMs > currentScene.durationMs) {
            currentTimeMs = currentScene.durationMs
        }
    }

    // Event-driven debounced audio DSP / MIDI updates (never runs inside the 60 Hz frame loop)
    LaunchedEffect(leafAudioMedia, carrierSources, projectBpm, beatsEnabled) {
        delay(150L)
        leafAudioMedia.forEach { layer ->
            val player = audioPlayers[layer.id] ?: return@forEach
            when (layer) {
                is AudioLayer -> player.updateEffects(
                    effects = layer.effects,
                    volume = effectiveVolume(layer),
                    carrierSources = carrierSources,
                    layerStartTimeMs = layer.startTimeMs,
                    tempoStretchRatio = audioStretchRatio(layer, projectBpm, beatsEnabled),
                    projectBpm = projectBpm,
                    pitchSemitones = layer.pitchSemitones,
                    pan = layer.pan,
                    pitchRegions = layer.pitchRegions,
                    pitchCorrectionMethod = layer.pitchCorrectionMethod
                )
                is MediaLayer -> player.updateEffects(
                    effects = layer.effects,
                    volume = effectiveVolume(layer),
                    carrierSources = carrierSources,
                    layerStartTimeMs = layer.startTimeMs,
                    tempoStretchRatio = audioStretchRatio(layer, projectBpm, beatsEnabled),
                    projectBpm = projectBpm,
                    pitchSemitones = layer.pitchSemitones,
                    pan = layer.pan
                )
                is MidiNoteLayer -> player.updateMidi(
                    layer = layer,
                    projectBpm = projectBpm,
                    beatsEnabled = beatsEnabled,
                    carrierSources = carrierSources
                )
                else -> {}
            }
        }
    }

    // Push timeline position and playing state to RenderSurfaceView without recomposing AndroidView
    LaunchedEffect(renderSurfaceViewRef) {
        val view = renderSurfaceViewRef ?: return@LaunchedEffect
        snapshotFlow { currentTimeMs }.collect { time ->
            view.setCurrentTimeMs(time)
        }
    }
    LaunchedEffect(renderSurfaceViewRef, isPlaying) {
        renderSurfaceViewRef?.setIsPlaying(isPlaying)
    }

    // Synchronized two-phase playback loop with audio hardware master clock
    LaunchedEffect(isPlaying, playbackEpoch) {
        if (!isPlaying) {
            isBuffering = false
            audioPlayers.values.forEach { it.pause() }
            return@LaunchedEffect
        }

        audioPlayers.values.forEach { it.pause() }
        val startTimeMs = currentTimeMs
        val activeCarriers = carrierSourcesState.value
        val initBpm = currentBpmState.value
        val initBeats = currentBeatsEnabledState.value
        val audioMediaList = leafAudioMediaState.value

        isBuffering = true
        val preparedPlayerIds = mutableSetOf<String>()
        val preparingPlayerIds = mutableSetOf<String>()
        val activeAtStart = audioMediaList.filter { layer ->
            startTimeMs >= layer.startTimeMs && startTimeMs < layer.startTimeMs + layer.durationMs
        }

        withTimeoutOrNull(2500L) {
            coroutineScope {
                val audioPrepJobs = activeAtStart.mapNotNull { layer ->
                    val player = audioPlayers[layer.id] ?: return@mapNotNull null
                    val timelineOffsetMs = (startTimeMs - layer.startTimeMs).coerceAtLeast(0L)
                    val pcmOffsetMs = layer.stretchedPcmOffsetMs(startTimeMs, initBeats, initBpm)
                    val stretchRatio = audioStretchRatio(layer, initBpm, initBeats)
                    async(Dispatchers.IO) {
                        val ready = when (layer) {
                            is AudioLayer -> player.prepareForPlayback(
                                uriString = layer.uri,
                                effects = layer.effects,
                                startOffsetMs = pcmOffsetMs,
                                volume = effectiveVolume(layer),
                                carrierSources = activeCarriers,
                                layerStartTimeMs = layer.startTimeMs,
                                tempoStretchRatio = stretchRatio,
                                projectBpm = initBpm,
                                pitchSemitones = layer.pitchSemitones,
                                pan = layer.pan,
                                timelineOffsetMs = timelineOffsetMs,
                                pitchRegions = layer.pitchRegions,
                                pitchCorrectionMethod = layer.pitchCorrectionMethod,
                                loopEnabled = layer.isLoopingAudio(),
                                loopCycleMs = if (layer.isLoopingAudio()) layer.loopCycleDurationMs(initBeats, initBpm) else 0L
                            )
                            is MediaLayer -> player.prepareForPlayback(
                                uriString = layer.uri,
                                effects = layer.effects,
                                startOffsetMs = pcmOffsetMs,
                                volume = effectiveVolume(layer),
                                carrierSources = activeCarriers,
                                layerStartTimeMs = layer.startTimeMs,
                                tempoStretchRatio = stretchRatio,
                                projectBpm = initBpm,
                                pitchSemitones = layer.pitchSemitones,
                                pan = layer.pan,
                                timelineOffsetMs = timelineOffsetMs
                            )
                            is MidiNoteLayer -> if (initBeats) {
                                player.prepareMidiForPlayback(
                                    layer = layer,
                                    projectBpm = initBpm,
                                    beatsEnabled = true,
                                    startOffsetMs = timelineOffsetMs,
                                    carrierSources = activeCarriers
                                )
                            } else false
                            else -> false
                        }
                        layer.id to ready
                    }
                }
                val videoPrepJob = async(Dispatchers.IO) {
                    renderSurfaceViewRef?.prepareAtBlocking(startTimeMs, 2000L)
                }

                val results = audioPrepJobs.awaitAll()
                videoPrepJob.await()
                results.forEach { (id, ready) ->
                    if (ready) preparedPlayerIds.add(id)
                }
            }
        }

        if (!isActive || !isPlaying) {
            isBuffering = false
            return@LaunchedEffect
        }

        isBuffering = false

        // Phase 2: Start all prepared audio players synchronously with the preview clock
        activeAtStart.forEach { layer ->
            if (preparedPlayerIds.remove(layer.id)) {
                audioPlayers[layer.id]?.go()
            }
        }
        renderSurfaceViewRef?.setCurrentTimeMs(startTimeMs)
        playbackReadySignal++

        var lastFrameNs = withFrameNanos { it }
        var lastSyncLogNs = lastFrameNs

        while (isActive && isPlaying) {
            val shouldWrap = withFrameNanos { frameTime ->
                val sceneDuration = currentSceneDurationState.value.coerceAtLeast(100L)
                val deltaMs = ((frameTime - lastFrameNs) / 1_000_000L).coerceAtLeast(0L)
                lastFrameNs = frameTime

                val prevTimeMs = currentTimeMs
                val wallNextMs = prevTimeMs + deltaMs
                val frameCarriers = carrierSourcesState.value
                val frameBpm = currentBpmState.value
                val frameBeats = currentBeatsEnabledState.value
                val list = leafAudioMediaState.value

                var masterAudioMs: Long? = null
                for (layer in list) {
                    val player = audioPlayers[layer.id] ?: continue
                    if (player.isPlaying) {
                        val pos = player.currentTimelinePositionMs()
                        if (pos != null && pos >= layer.startTimeMs && pos <= layer.startTimeMs + layer.durationMs) {
                            masterAudioMs = pos
                            break
                        }
                    }
                }

                val reconciledMs = AudioDspPlayer.reconcileClockWithMaster(
                    wallNextMs = wallNextMs,
                    masterAudioMs = masterAudioMs,
                    thresholdMs = 40L
                )
                val rawNextMs = if (masterAudioMs != null) {
                    reconciledMs.coerceAtLeast(prevTimeMs)
                } else {
                    wallNextMs
                }

                if (rawNextMs >= sceneDuration && !isTimelineVoiceCapturingState.value) {
                    currentTimeMs = 0L
                    renderSurfaceViewRef?.setCurrentTimeMs(0L)
                    true
                } else {
                    val nextTimeMs = rawNextMs
                    currentTimeMs = nextTimeMs
                    renderSurfaceViewRef?.setCurrentTimeMs(nextTimeMs)

                    list.forEach { layer ->
                        val player = audioPlayers[layer.id] ?: return@forEach
                        val layerEnd = layer.startTimeMs + layer.durationMs
                        val isActiveNow = nextTimeMs >= layer.startTimeMs && nextTimeMs < layerEnd
                        val wasActive = prevTimeMs >= layer.startTimeMs && prevTimeMs < layerEnd
                        val msUntilStart = layer.startTimeMs - nextTimeMs

                        if (layer is MidiNoteLayer && !frameBeats) {
                            if (player.isPlaying) player.pause()
                            preparedPlayerIds.remove(layer.id)
                        } else if (wasActive && !isActiveNow) {
                            player.pause()
                            preparedPlayerIds.remove(layer.id)
                        } else if (!isActiveNow && msUntilStart in 1L..600L &&
                            !preparedPlayerIds.contains(layer.id) &&
                            !preparingPlayerIds.contains(layer.id)
                        ) {
                            preparingPlayerIds.add(layer.id)
                            val prewarmPcmOffsetMs = layer.stretchedPcmOffsetMs(layer.startTimeMs, frameBeats, frameBpm)
                            val prewarmStretchRatio = audioStretchRatio(layer, frameBpm, frameBeats)
                            launch(Dispatchers.IO) {
                                val ready = when (layer) {
                                    is AudioLayer -> player.prepareForPlayback(
                                        uriString = layer.uri,
                                        effects = layer.effects,
                                        startOffsetMs = prewarmPcmOffsetMs,
                                        volume = effectiveVolume(layer),
                                        carrierSources = frameCarriers,
                                        layerStartTimeMs = layer.startTimeMs,
                                        tempoStretchRatio = prewarmStretchRatio,
                                        projectBpm = frameBpm,
                                        pitchSemitones = layer.pitchSemitones,
                                        pan = layer.pan,
                                        timelineOffsetMs = 0L,
                                        pitchRegions = layer.pitchRegions,
                                        pitchCorrectionMethod = layer.pitchCorrectionMethod,
                                        loopEnabled = layer.isLoopingAudio(),
                                        loopCycleMs = if (layer.isLoopingAudio()) layer.loopCycleDurationMs(frameBeats, frameBpm) else 0L
                                    )
                                    is MediaLayer -> player.prepareForPlayback(
                                        uriString = layer.uri,
                                        effects = layer.effects,
                                        startOffsetMs = prewarmPcmOffsetMs,
                                        volume = effectiveVolume(layer),
                                        carrierSources = frameCarriers,
                                        layerStartTimeMs = layer.startTimeMs,
                                        tempoStretchRatio = prewarmStretchRatio,
                                        projectBpm = frameBpm,
                                        pitchSemitones = layer.pitchSemitones,
                                        pan = layer.pan,
                                        timelineOffsetMs = 0L
                                    )
                                    is MidiNoteLayer -> player.prepareMidiForPlayback(
                                        layer = layer,
                                        projectBpm = frameBpm,
                                        beatsEnabled = frameBeats,
                                        startOffsetMs = 0L,
                                        carrierSources = frameCarriers
                                    )
                                    else -> false
                                }
                                withContext(Dispatchers.Main) {
                                    preparingPlayerIds.remove(layer.id)
                                    if (ready && isPlaying && currentTimeMs < layerEnd) {
                                        if (currentTimeMs >= layer.startTimeMs && !player.isPlaying) {
                                            player.go()
                                        } else {
                                            preparedPlayerIds.add(layer.id)
                                        }
                                    }
                                }
                            }
                        } else if (!wasActive && isActiveNow) {
                            if (preparedPlayerIds.remove(layer.id)) {
                                player.go()
                            } else if (!preparingPlayerIds.contains(layer.id) && !player.isPlaying) {
                                val timelineOffset = (nextTimeMs - layer.startTimeMs).coerceAtLeast(0L)
                                val pcmOffset = layer.stretchedPcmOffsetMs(nextTimeMs, frameBeats, frameBpm)
                                val stretchRatio = audioStretchRatio(layer, frameBpm, frameBeats)
                                when (layer) {
                                    is AudioLayer -> player.play(
                                        uriString = layer.uri,
                                        effects = layer.effects,
                                        startOffsetMs = pcmOffset,
                                        volume = effectiveVolume(layer),
                                        carrierSources = frameCarriers,
                                        layerStartTimeMs = layer.startTimeMs,
                                        tempoStretchRatio = stretchRatio,
                                        projectBpm = frameBpm,
                                        pitchSemitones = layer.pitchSemitones,
                                        pan = layer.pan,
                                        timelineOffsetMs = timelineOffset,
                                        pitchRegions = layer.pitchRegions,
                                        pitchCorrectionMethod = layer.pitchCorrectionMethod,
                                        loopEnabled = layer.isLoopingAudio(),
                                        loopCycleMs = if (layer.isLoopingAudio()) layer.loopCycleDurationMs(frameBeats, frameBpm) else 0L
                                    )
                                    is MediaLayer -> player.play(
                                        uriString = layer.uri,
                                        effects = layer.effects,
                                        startOffsetMs = pcmOffset,
                                        volume = effectiveVolume(layer),
                                        carrierSources = frameCarriers,
                                        layerStartTimeMs = layer.startTimeMs,
                                        tempoStretchRatio = stretchRatio,
                                        projectBpm = frameBpm,
                                        pitchSemitones = layer.pitchSemitones,
                                        pan = layer.pan,
                                        timelineOffsetMs = timelineOffset
                                    )
                                    is MidiNoteLayer -> if (frameBeats) player.playMidi(layer, frameBpm, true, timelineOffset, frameCarriers)
                                    else -> {}
                                }
                            }
                        }
                    }

                    if (com.dylnezx.matcha.animator.BuildConfig.DEBUG &&
                        (frameTime - lastSyncLogNs) >= 1_000_000_000L
                    ) {
                        lastSyncLogNs = frameTime
                        val renderSnap = renderSurfaceViewRef?.getSyncSnapshot()
                        val audioSummary = list.mapNotNull { l ->
                            val p = audioPlayers[l.id] ?: return@mapNotNull null
                            if (!p.isPlaying) null else "${l.id.takeLast(4)}:${p.currentTimelinePositionMs() ?: (l.startTimeMs + p.playbackPositionMs)}ms"
                        }.joinToString(",")
                        val driftStr = masterAudioMs?.let { "${it - wallNextMs}ms" } ?: "wall"
                        val msg = "t=${nextTimeMs}ms drift=$driftStr audio=[$audioSummary] video=[${renderSnap?.videoPtsSummary ?: "-"}] dec=${renderSnap?.activeDecoders ?: 0} render=${"%.1f".format(renderSnap?.lastRenderMs ?: 0f)}ms"
                        android.util.Log.d("MatchaSync", msg)
                        if (showSyncTelemetry) {
                            syncTelemetryText = msg
                        }
                    }

                    false
                }
            }

            if (shouldWrap) {
                playbackEpoch++
                break
            }
        }
    }

    // Auto-select first layer if none selected
    LaunchedEffect(layers) {
        if (selectedLayerId == null && layers.isNotEmpty() && !isMultiSelectMode) {
            selectedLayerId = layers.first().id
        }
    }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
            
            var mediaWidth = 0f
            var mediaHeight = 0f
            var mediaDurationMs = if (layers.isNotEmpty()) {
                currentSceneDurationState.value.coerceIn(100L, 5000L)
            } else {
                5000L
            }
            val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            var isStillImage = mimeType?.startsWith("image/") == true
            var sourceDurationMs = 0L
            try {
                val retriever = android.media.MediaMetadataRetriever()
                retriever.setDataSource(context, uri)
                val widthStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val heightStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val durationStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                if (widthStr != null && heightStr != null) {
                    mediaWidth = widthStr.toFloat()
                    mediaHeight = heightStr.toFloat()
                } else {
                    val options = android.graphics.BitmapFactory.Options()
                    options.inJustDecodeBounds = true
                    val inputStream = context.contentResolver.openInputStream(uri)
                    android.graphics.BitmapFactory.decodeStream(inputStream, null, options)
                    inputStream?.close()
                    mediaWidth = options.outWidth.toFloat()
                    mediaHeight = options.outHeight.toFloat()
                }
                if (durationStr != null) {
                    val parsedDur = durationStr.toLong().coerceAtLeast(100L)
                    mediaDurationMs = parsedDur
                    if (!isStillImage) {
                        sourceDurationMs = parsedDur
                    }
                } else if (mimeType == null) {
                    isStillImage = true
                }
                retriever.release()
            } catch (e: Exception) {
                android.util.Log.e("EditorScreen", "Failed reading media metadata", e)
            }

            var scaleX = 1f
            var scaleY = 1f
            val proj = project
            if (mediaWidth > 0 && mediaHeight > 0 && proj != null) {
                val projWidth = proj.width.toFloat()
                val projHeight = proj.height.toFloat()
                val scale = kotlin.math.min(projWidth / mediaWidth, projHeight / mediaHeight)
                scaleX = scale
                scaleY = scale
            }

            val initialTransform = com.dylnezx.matcha.animator.data.model.Transform(
                scaleX = listOf(com.dylnezx.matcha.animator.data.model.Keyframe(0L, scaleX)),
                scaleY = listOf(com.dylnezx.matcha.animator.data.model.Keyframe(0L, scaleY))
            )

            val originalFileName = queryDisplayName(context, uri)
            val layerName = originalFileName?.ifBlank { null } ?: "Media ${layers.count { it is MediaLayer } + 1}"

            val newLayer = MediaLayer(
                effects = emptyList(),
                id = "media_${System.currentTimeMillis()}",
                name = layerName,
                transform = initialTransform,
                uri = uri.toString(),
                durationMs = mediaDurationMs,
                sourceDurationMs = sourceDurationMs,
                isStillImage = isStillImage,
                originalPath = originalFileName
            )
            viewModel.addLayer(newLayer, mediaDurationMs)
            selectedLayerId = newLayer.id
            isDrawerOpen = true
            forceAddMode = false
            activeDrawerTileName = DrawerTile.MOVE_TRANSFORM.name
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
            coroutineScope.launch {
                val inspection = withContext(Dispatchers.IO) {
                    AudioBpmDetector.inspectAudioUri(context, uri)
                }
                val currentBpm = project?.bpm ?: 120f
                val isBeatsOn = project?.beatsAndMeasuresEnabled ?: false
                val rawDurationMs = if (inspection.durationMs > 0L) {
                    inspection.durationMs.coerceAtLeast(100L)
                } else if (currentLayersState.value.isNotEmpty()) {
                    currentSceneDurationState.value.coerceIn(100L, 5000L)
                } else {
                    5000L
                }
                val sourceBpm = inspection.detectedBpm.takeIf { it in 20f..350f } ?: inspection.acidBpm
                val syncedDurationMs = when {
                    isBeatsOn && inspection.isAcidized && inspection.acidBeats > 0 && currentBpm > 0f ->
                        ((inspection.acidBeats * 60000.0) / currentBpm).toLong().coerceAtLeast(100L)
                    isBeatsOn && sourceBpm in 20f..350f && currentBpm > 0f ->
                        (rawDurationMs * (sourceBpm.toDouble() / currentBpm.toDouble())).toLong().coerceAtLeast(100L)
                    else -> rawDurationMs
                }

                val originalFileName = queryDisplayName(context, uri)
                val layerName = originalFileName?.ifBlank { null } ?: "Audio ${layers.count { it is AudioLayer } + 1}"

                val baseLayer = AudioLayer(
                    effects = emptyList(),
                    id = "audio_${System.currentTimeMillis()}",
                    name = layerName,
                    transform = com.dylnezx.matcha.animator.data.model.Transform(),
                    uri = uri.toString(),
                    durationMs = syncedDurationMs,
                    originalPath = originalFileName,
                    isAcidized = inspection.isAcidized,
                    acidBpm = inspection.acidBpm,
                    acidBeats = inspection.acidBeats,
                    syncToProjectBpm = true,
                    detectedBpm = inspection.detectedBpm,
                    sourceDurationMs = rawDurationMs
                )
                val finalDurationMs = if (isBeatsOn && baseLayer.isLoopingAudio()) {
                    baseLayer.loopCycleDurationMs(beatsEnabled = true, projectBpm = currentBpm)
                } else {
                    syncedDurationMs
                }
                val newLayer = baseLayer.copy(durationMs = finalDurationMs)
                viewModel.addLayer(newLayer, finalDurationMs)
                selectedLayerId = newLayer.id
                isDrawerOpen = false
                forceAddMode = false
                activeDrawerTileName = null
                if (isBeatsOn && sourceBpm in 20f..350f) {
                    val label = if (inspection.isAcidized) "Acidized WAV" else "Auto-detected"
                    android.widget.Toast.makeText(
                        context,
                        "$label (${sourceBpm.toInt()} BPM) synced to ${currentBpm.toInt()} BPM",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else if (sourceBpm in 20f..350f) {
                    android.widget.Toast.makeText(
                        context,
                        "Detected tempo: ${sourceBpm.toInt()} BPM",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    fun addMidiNoteLayer() {
        val currentProject = project ?: return
        if (!currentProject.beatsAndMeasuresEnabled) {
            android.widget.Toast.makeText(context, "Enable Beats toggle first to use MIDI/Note layer", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val safeBpm = currentProject.bpm.coerceIn(20f, 350f)
        val defaultMidiDurationMs = ((4.0 * 60000.0) / safeBpm).toLong().coerceAtLeast(1000L)
        val newMidi = MidiNoteLayer(
            id = "midi_${System.currentTimeMillis()}",
            name = "MIDI ${layers.count { it is MidiNoteLayer } + 1}",
            durationMs = defaultMidiDurationMs,
            loopEnabled = true,
            loopLengthBeats = 4f,
            beatsPerBar = 4
        )
        viewModel.addLayer(newMidi, defaultMidiDurationMs)
        selectedLayerId = newMidi.id
        isDrawerOpen = true
        forceAddMode = false
        activeDrawerTileName = DrawerTile.EDIT_CONTENT.name
    }

    fun importMidiLayersFromParsed(
        parsed: ParsedMidiFile,
        layersToCreate: List<MidiNoteLayer>
    ) {
        if (layersToCreate.isEmpty()) return
        val targetBpm = parsed.detectedBpm.coerceIn(20f, 300f)
        viewModel.addLayersWithBpm(layersToCreate, targetBpm)
        selectedLayerId = layersToCreate.first().id
        isDrawerOpen = true
        forceAddMode = false
        activeDrawerTileName = DrawerTile.EDIT_CONTENT.name
        val totalNotes = layersToCreate.sumOf { it.notes.size }
        android.widget.Toast.makeText(
            context,
            "Imported ${layersToCreate.size} MIDI layer(s) ($totalNotes notes • Project BPM set to ${targetBpm.toInt()} BPM)",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    fun buildMidiLayerFromNotes(
        name: String,
        notes: List<MidiNoteEvent>,
        channel: Int,
        programNumber: Int?,
        targetBpm: Float,
        indexSuffix: Int = 0,
        loopLengthBeats: Float = 0f,
        beatsPerBar: Int = 4,
        startTimeMs: Long = 0L
    ): MidiNoteLayer {
        val safeBpm = targetBpm.coerceIn(20f, 300f)
        val safeBar = beatsPerBar.coerceIn(1, 16)
        val lastEndBeat = notes.maxOfOrNull { it.startBeat + it.durationBeats } ?: safeBar.toFloat()
        val resolvedLoopBeats = if (loopLengthBeats > 0.01f) {
            loopLengthBeats
        } else {
            MidiFileParser.computeLoopLengthBeats(
                lastNoteEndBeat = lastEndBeat,
                eotBeat = lastEndBeat,
                beatsPerBar = safeBar
            )
        }
        val durationMs = ((resolvedLoopBeats * 60000.0) / safeBpm).toLong().coerceAtLeast(1000L)
        val sfBank = SoundFontParser.loadBuiltInBank(context)
        val mapping = MidiFileParser.resolveInstrumentForTrack(
            channel = channel,
            programNumber = programNumber,
            trackName = name,
            sfBank = sfBank
        )
        return MidiNoteLayer(
            id = "midi_${System.currentTimeMillis()}_$indexSuffix",
            name = name.ifBlank { "MIDI ${layers.count { it is MidiNoteLayer } + 1 + indexSuffix}" },
            startTimeMs = startTimeMs.coerceAtLeast(0L),
            durationMs = durationMs,
            notes = notes,
            samplerMode = mapping.samplerMode,
            soundFontUri = mapping.soundFontUri,
            soundFontName = mapping.soundFontName,
            soundFontPresetIndex = mapping.soundFontPresetIndex,
            midiChannel = mapping.channel,
            drumKit = mapping.drumKit.name,
            loopEnabled = true,
            loopLengthBeats = resolvedLoopBeats,
            beatsPerBar = safeBar
        )
    }

    val midiFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val currentProject = project
            if (currentProject == null || !currentProject.beatsAndMeasuresEnabled) {
                android.widget.Toast.makeText(context, "Enable Beats toggle first to import MIDI files", android.widget.Toast.LENGTH_SHORT).show()
                return@rememberLauncherForActivityResult
            }
            coroutineScope.launch {
                val parsed = withContext(Dispatchers.IO) {
                    MidiFileParser.parseUri(context, uri)
                }
                if (parsed == null) {
                    android.widget.Toast.makeText(context, "Could not parse MIDI file (.mid/.midi)", android.widget.Toast.LENGTH_SHORT).show()
                } else if (parsed.tracks.size == 1) {
                    val onlyTrack = parsed.tracks.first()
                    val cleanName = parsed.fileName.substringBeforeLast(".").ifBlank { onlyTrack.name }
                    val newLayer = buildMidiLayerFromNotes(
                        name = cleanName,
                        notes = onlyTrack.notes,
                        channel = onlyTrack.channel,
                        programNumber = onlyTrack.programNumber,
                        targetBpm = parsed.detectedBpm,
                        indexSuffix = 0,
                        loopLengthBeats = onlyTrack.totalBeats,
                        beatsPerBar = onlyTrack.beatsPerBar
                    )
                    importMidiLayersFromParsed(parsed, listOf(newLayer))
                } else {
                    pendingImportedMidi = parsed
                }
            }
        }
    }

    val currentPendingMidi = pendingImportedMidi
    if (currentPendingMidi != null) {
        MidiImportTrackDialog(
            parsedMidi = currentPendingMidi,
            onSelectTrack = { track ->
                val layer = buildMidiLayerFromNotes(
                    name = track.name,
                    notes = track.notes,
                    channel = track.channel,
                    programNumber = track.programNumber,
                    targetBpm = currentPendingMidi.detectedBpm,
                    indexSuffix = 0,
                    loopLengthBeats = track.totalBeats,
                    beatsPerBar = track.beatsPerBar
                )
                importMidiLayersFromParsed(currentPendingMidi, listOf(layer))
                pendingImportedMidi = null
            },
            onMergeAll = {
                val cleanName = currentPendingMidi.fileName.substringBeforeLast(".").ifBlank { "Imported MIDI" }
                val allDrums = currentPendingMidi.tracks.all { it.channel == 9 }
                val primaryMelodicTrack = currentPendingMidi.tracks.firstOrNull { it.channel != 9 }
                val mergedChannel = if (allDrums) 9 else (primaryMelodicTrack?.channel ?: 0)
                val mergedProgram = if (allDrums) null else primaryMelodicTrack?.programNumber
                val layer = buildMidiLayerFromNotes(
                    name = cleanName,
                    notes = currentPendingMidi.allMergedNotes,
                    channel = mergedChannel,
                    programNumber = mergedProgram,
                    targetBpm = currentPendingMidi.detectedBpm,
                    indexSuffix = 0,
                    loopLengthBeats = currentPendingMidi.mergedLoopLengthBeats,
                    beatsPerBar = currentPendingMidi.beatsPerBar
                )
                importMidiLayersFromParsed(currentPendingMidi, listOf(layer))
                pendingImportedMidi = null
            },
            onSplitTracks = {
                val safeBpm = currentPendingMidi.detectedBpm.coerceIn(20f, 300f)
                val newLayers = currentPendingMidi.tracks.mapIndexed { idx, track ->
                    val offsetBeats = currentPendingMidi.trackTimelineOffsetBeats(track)
                    val offsetMs = ((offsetBeats * 60000.0) / safeBpm).toLong().coerceAtLeast(0L)
                    buildMidiLayerFromNotes(
                        name = track.name,
                        notes = track.notes,
                        channel = track.channel,
                        programNumber = track.programNumber,
                        targetBpm = currentPendingMidi.detectedBpm,
                        indexSuffix = idx,
                        loopLengthBeats = track.totalBeats,
                        beatsPerBar = track.beatsPerBar,
                        startTimeMs = offsetMs
                    )
                }
                importMidiLayersFromParsed(currentPendingMidi, newLayers)
                pendingImportedMidi = null
            },
            onDismiss = { pendingImportedMidi = null }
        )
    }

    val defaultOverlayDurationMs = if (layers.isNotEmpty()) {
        currentScene.durationMs.coerceIn(100L, 5000L)
    } else {
        5000L
    }

    var pendingVectorEditLayerId by remember { mutableStateOf<String?>(null) }
    val pendingVectorLayer = pendingVectorEditLayerId?.let { id ->
        layers.findLayerRecursive(id) as? ShapeLayer
    }
    if (pendingVectorLayer != null) {
        val vectorTimeMs = getEffectTime(pendingVectorLayer, uiTimeMs)
        val evaluatedJson = com.dylnezx.matcha.animator.engine.vector.BezierPath.evaluateKeyframesToJson(
            pendingVectorLayer.bezierPathKeyframes,
            pendingVectorLayer.bezierPathData,
            vectorTimeMs
        )
        com.dylnezx.matcha.animator.ui.editor.shapes.PathEditorDialog(
            initialBezierData = evaluatedJson,
            fillColor = pendingVectorLayer.fillColor,
            strokeColor = pendingVectorLayer.strokeColor,
            strokeWidth = pendingVectorLayer.strokeWidth,
            timestampLabel = String.format("%.2fs", vectorTimeMs / 1000f),
            onDismiss = { pendingVectorEditLayerId = null },
            onSave = { newData ->
                if (pendingVectorLayer.bezierPathKeyframes.isNotEmpty()) {
                    val updatedKfs = com.dylnezx.matcha.animator.engine.vector.BezierPath.updateOrInsertKeyframe(
                        pendingVectorLayer.bezierPathKeyframes,
                        vectorTimeMs,
                        newData
                    )
                    viewModel.updateLayer(
                        pendingVectorLayer.copy(
                            bezierPathData = newData,
                            bezierPathKeyframes = updatedKfs
                        )
                    )
                } else {
                    viewModel.updateLayer(pendingVectorLayer.copy(bezierPathData = newData))
                }
                pendingVectorEditLayerId = null
            },
            onSaveAsKeyframe = { newData ->
                val baseKfs = if (pendingVectorLayer.bezierPathKeyframes.isEmpty()) {
                    val baseline = pendingVectorLayer.bezierPathData.ifBlank { newData }
                    listOf(Keyframe(0L, baseline))
                } else {
                    pendingVectorLayer.bezierPathKeyframes
                }
                val updatedKfs = com.dylnezx.matcha.animator.engine.vector.BezierPath.updateOrInsertKeyframe(
                    baseKfs,
                    vectorTimeMs,
                    newData
                )
                viewModel.updateLayer(
                    pendingVectorLayer.copy(
                        bezierPathData = newData,
                        bezierPathKeyframes = updatedKfs
                    )
                )
                pendingVectorEditLayerId = null
            }
        )
    }

    if (showShapePicker) {
        ShapePickerModal(
            onShapeSelected = { shapeType ->
                val isVector = com.dylnezx.matcha.animator.engine.vector.ShapeTools.isVectorCustomizable(shapeType)
                val displayName = when (shapeType.lowercase()) {
                    "custom_vector" -> "Custom Vector ${layers.count { it is ShapeLayer && com.dylnezx.matcha.animator.engine.vector.ShapeTools.isVectorCustomizable(it.shapeType) } + 1}"
                    "rounded_rect" -> "Rounded Rect"
                    "waveform" -> "Waveform ${layers.count { it is ShapeLayer && it.shapeType.equals("waveform", ignoreCase = true) } + 1}"
                    else -> shapeType.replaceFirstChar { it.uppercase() }
                }
                val defaultWaveformAudioId = if (shapeType.equals("waveform", ignoreCase = true)) {
                    val leaf = layers.flattenLeafLayers()
                    val candidates = leaf.filter { it.isWaveformAudioSource() }
                    when {
                        candidates.size > 1 -> WAVEFORM_ALL_AUDIO_ID
                        candidates.size == 1 -> candidates.first().id
                        else -> null
                    }
                } else {
                    null
                }
                val newLayer = ShapeLayer(
                    effects = emptyList(),
                    id = "shape_${System.currentTimeMillis()}",
                    name = displayName,
                    transform = Transform(),
                    durationMs = defaultOverlayDurationMs,
                    shapeType = shapeType,
                    strokeWidth = when (shapeType.lowercase()) {
                        "line" -> 8f
                        "waveform" -> 0f
                        else -> 4f
                    },
                    bezierPathData = if (isVector) com.dylnezx.matcha.animator.engine.vector.BezierPath.createDefaultPath().toJson() else "",
                    waveformAudioLayerId = defaultWaveformAudioId
                )
                viewModel.addLayer(newLayer)
                selectedLayerId = newLayer.id
                isDrawerOpen = true
                forceAddMode = false
                activeDrawerTileName = DrawerTile.MOVE_TRANSFORM.name
                showShapePicker = false
                if (isVector) {
                    pendingVectorEditLayerId = newLayer.id
                }
            },
            onDismiss = { showShapePicker = false }
        )
    }

    if (showTextDialog) {
        TextLayerDialog(
            onTextLayerCreated = { text, fontSize, textColor, fontFamily, isBold, isItalic ->
                val newLayer = TextLayer(
                    id = "text_${System.currentTimeMillis()}",
                    name = "Text ${layers.count { it is TextLayer } + 1}",
                    transform = Transform(),
                    effects = emptyList(),
                    durationMs = defaultOverlayDurationMs,
                    text = text,
                    fontSize = fontSize,
                    textColor = textColor,
                    fontFamily = fontFamily,
                    isBold = isBold,
                    isItalic = isItalic
                )
                viewModel.addLayer(newLayer)
                selectedLayerId = newLayer.id
                isDrawerOpen = true
                forceAddMode = false
                activeDrawerTileName = DrawerTile.MOVE_TRANSFORM.name
                showTextDialog = false
            },
            onDismiss = { showTextDialog = false }
        )
    }

    if (showImport3DDialog) {
        Import3DDialog(
            onModelSelected = { objUri, modelName, originalFileName, initialTextureUri ->
                val newLayer = Model3DLayer(
                    id = "model3d_${System.currentTimeMillis()}",
                    name = originalFileName ?: modelName,
                    transform = Transform(),
                    effects = emptyList(),
                    durationMs = defaultOverlayDurationMs,
                    objUri = objUri,
                    originalPath = originalFileName,
                    textureUri = initialTextureUri
                )
                viewModel.addLayer(newLayer)
                selectedLayerId = newLayer.id
                isDrawerOpen = true
                forceAddMode = false
                activeDrawerTileName = DrawerTile.MOVE_TRANSFORM.name
                showImport3DDialog = false
            },
            onDismiss = { showImport3DDialog = false }
        )
    }



    if (showAudioTypeSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAudioTypeSheet = false },
            modifier = Modifier.testTag("audio_type_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Add Audio or MIDI Layer",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Card(
                    onClick = {
                        showAudioTypeSheet = false
                        audioPickerLauncher.launch(arrayOf("audio/*"))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .testTag("add_audio_file_option"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(Icons.Rounded.Audiotrack, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Audio / Acidized WAV", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Import audio or Acidized WAV loops with auto BPM sync", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Card(
                    onClick = {
                        beginTimelineVoiceRecording()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .testTag("add_voice_record_option"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Record Voice", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Capture vocals from microphone directly to timeline", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (project?.beatsAndMeasuresEnabled == true) {
                    Card(
                        onClick = {
                            showAudioTypeSheet = false
                            addMidiNoteLayer()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .testTag("add_midi_note_option"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(Icons.Rounded.Piano, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("MIDI / Note Sampler", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text("Oscillator, Audio/Acid WAV, or SoundFont (.sf2) synced to ${project!!.bpm.toInt()} BPM", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Card(
                        onClick = {
                            showAudioTypeSheet = false
                            midiFilePickerLauncher.launch(arrayOf("audio/midi", "audio/x-midi", "application/x-midi", "*/*"))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .testTag("import_midi_file_option"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(Icons.Filled.FileOpen, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Import MIDI File (.mid)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text("Load .mid/.midi tracks synced to ${project!!.bpm.toInt()} BPM", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }


    fun handleQuickBeatMarkerTap(pressPlayheadMs: Long, tapWallMs: Long) {
        viewModel.addMarker(timeMs = pressPlayheadMs, durationMs = 0L)
        val prevWall = beatTapTimestamps.lastOrNull()
        if (prevWall != null && (tapWallMs - prevWall) > 2000L) {
            beatTapTimestamps.clear()
        }
        beatTapTimestamps.add(tapWallMs)
        if (beatTapTimestamps.size > 8) {
            beatTapTimestamps.removeAt(0)
        }
        if (beatTapTimestamps.size >= 4) {
            val intervals = beatTapTimestamps.zipWithNext { a, b -> (b - a).coerceAtLeast(150L) }.sorted()
            val medianMs = intervals[intervals.size / 2]
            val bpmEstimate = (60_000f / medianMs.toFloat()).roundToInt().toFloat().coerceIn(20f, 300f)
            suggestedTapBpm = bpmEstimate
        }
        android.widget.Toast.makeText(context, "Marked ${formatTime(pressPlayheadMs)}", android.widget.Toast.LENGTH_SHORT).show()
    }

    val currentTimeForMarkerState = rememberUpdatedState(currentTimeMs)

    if (showRenameProjectDialog && project != null) {
        AlertDialog(
            onDismissRequest = { showRenameProjectDialog = false },
            title = { Text("Rename Project") },
            text = {
                OutlinedTextField(
                    value = renameProjectInput,
                    onValueChange = { renameProjectInput = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_project_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = renameProjectInput.trim()
                        if (name.isNotBlank()) {
                            viewModel.renameProject(name)
                        }
                        showRenameProjectDialog = false
                    },
                    modifier = Modifier.testTag("rename_project_confirm")
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameProjectDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                renameProjectInput = project!!.name
                                showRenameProjectDialog = true
                            }
                            .testTag("topbar_project_title_button")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = project!!.name,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "Rename Project",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = "${project!!.width}x${project!!.height} • ${project!!.fps} FPS",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (com.dylnezx.matcha.animator.BuildConfig.DEBUG) {
                        IconButton(
                            onClick = { showSyncTelemetry = !showSyncTelemetry },
                            modifier = Modifier.testTag("debug_sync_telemetry_button")
                        ) {
                            Icon(
                                Icons.Rounded.Speed,
                                contentDescription = "Toggle Sync Telemetry",
                                tint = if (showSyncTelemetry) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    val missingMediaCount = remember(layers) {
                        layers.count { MediaRelinker.isMediaMissing(it, context) }
                    }
                    if (missingMediaCount > 0) {
                        IconButton(
                            onClick = { showRelinkDialog = true },
                            modifier = Modifier.testTag("topbar_relink_missing_media_button")
                        ) {
                            BadgedBox(
                                badge = { Badge { Text("$missingMediaCount") } }
                            ) {
                                Icon(
                                    Icons.Filled.LinkOff,
                                    contentDescription = "Relink Missing Media",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { showCanvasBackgroundDialog = true },
                        modifier = Modifier.testTag("canvas_settings_button")
                    ) {
                        Icon(
                            Icons.Rounded.Palette,
                            contentDescription = "Canvas Background",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics(mergeDescendants = true) {
                                onClick(label = "Add Beat Marker") {
                                    handleQuickBeatMarkerTap(
                                        pressPlayheadMs = currentTimeForMarkerState.value,
                                        tapWallMs = android.os.SystemClock.uptimeMillis()
                                    )
                                    true
                                }
                            }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    val pressPlayheadMs = currentTimeForMarkerState.value
                                    val pressWallMs = android.os.SystemClock.uptimeMillis()
                                    val upBeforeHold = withTimeoutOrNull(250L) {
                                        waitForUpOrCancellation()
                                    }
                                    if (upBeforeHold == null) {
                                        isHoldingBeatMarker = true
                                        val finalUp = waitForUpOrCancellation()
                                        isHoldingBeatMarker = false
                                        if (finalUp != null) {
                                            val endPlayheadMs = currentTimeForMarkerState.value
                                            val spanMs = (endPlayheadMs - pressPlayheadMs).coerceAtLeast(0L)
                                            viewModel.addMarker(timeMs = pressPlayheadMs, durationMs = spanMs)
                                            val msg = if (spanMs > 0L) {
                                                "Marked ${formatTime(pressPlayheadMs)} (+${spanMs}ms)"
                                            } else {
                                                "Marked ${formatTime(pressPlayheadMs)}"
                                            }
                                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        handleQuickBeatMarkerTap(pressPlayheadMs, pressWallMs)
                                    }
                                }
                            }
                            .testTag("topbar_beat_marker_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkAdd,
                            contentDescription = "Beat marker (tap or hold to mark duration)",
                            tint = if (isHoldingBeatMarker) Color(0xFFFFB300) else MaterialTheme.colorScheme.onBackground
                        )
                    }
                    IconButton(onClick = {
                        viewModel.flushNow()
                        onExport()
                    }) {
                        Icon(Icons.Rounded.IosShare, contentDescription = "Export")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
                    actionIconContentColor = MaterialTheme.colorScheme.primary
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .fillMaxSize()
        ) {
            val missingMediaCount = remember(layers) {
                layers.count { MediaRelinker.isMediaMissing(it, context) }
            }
            if (missingMediaCount > 0) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.LinkOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                "$missingMediaCount media file(s) unlinked",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        TextButton(
                            onClick = { showRelinkDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.testTag("relink_media_banner_button")
                        ) {
                            Text(
                                "Relink",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            val projectRatio = remember(project) {
                ((project?.width?.toFloat() ?: 1080f) / (project?.height?.toFloat() ?: 1920f).coerceAtLeast(1f))
                    .coerceIn(0.1f, 10f)
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val (canvasWidth, canvasHeight) = computeEditorCanvasSize(
                    availableWidth = maxWidth,
                    availableHeight = maxHeight,
                    projectRatio = projectRatio,
                    isDrawerOpen = isDrawerOpen
                )

                val currentIsMultiSelectForBackdrop by rememberUpdatedState(isMultiSelectMode)
                Column(modifier = Modifier.fillMaxSize()) {
                    // Interactive Canvas Area sized strictly to project aspect ratio
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        if (!currentIsMultiSelectForBackdrop && selectedLayerId != null) {
                                            selectedLayerId = null
                                        }
                                    }
                                )
                            }
                            .testTag("editor_canvas_backdrop"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(canvasWidth, canvasHeight)
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("editor_canvas_container"),
                            contentAlignment = Alignment.Center
                        ) {
                val currentLayersState by rememberUpdatedState(layers)
                val currentSelectedLayerIdState by rememberUpdatedState(selectedLayerId)
                val currentProjectState by rememberUpdatedState(project)

                val currentOnLayerSelected by rememberUpdatedState<(String?) -> Unit> { id ->
                    selectedLayerId = id
                }

                val currentOnTransformChanged by rememberUpdatedState<(String, Transform) -> Unit> { layerId, newTransform ->
                    val target = currentLayersState.findLayerRecursive(layerId)
                    if (target != null) {
                        val updated = when (target) {
                            is MediaLayer -> target.copy(transform = newTransform)
                            is AudioLayer -> target.copy(transform = newTransform)
                            is MidiNoteLayer -> target.copy(transform = newTransform)
                            is ShapeLayer -> target.copy(transform = newTransform)
                            is TextLayer -> target.copy(transform = newTransform)
                            is Model3DLayer -> target.copy(transform = newTransform)
                            is GroupLayer -> target.copy(transform = newTransform)
                        }
                        viewModel.updateLayer(updated)
                    }
                }

                AndroidView(
                    factory = { ctx ->
                        RenderSurfaceView(ctx).apply {
                            renderSurfaceViewRef = this
                            currentProjectState?.let {
                                setProjectDimensions(it.width, it.height)
                                setProjectBackgroundColor(it.backgroundColor)
                                setProjectBpm(it.bpm)
                                setBeatsEnabled(it.beatsAndMeasuresEnabled)
                            }
                            setLayers(currentLayersState)
                            setSelectedLayerId(currentSelectedLayerIdState)
                            setIsPlaying(isPlaying)
                            setCurrentTimeMs(currentTimeMs)
                            onLayerSelected = { id ->
                                currentOnLayerSelected(id)
                            }
                            onTransformChanged = { layerId, newTransform ->
                                currentOnTransformChanged(layerId, newTransform)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = { view ->
                        renderSurfaceViewRef = view
                        currentProjectState?.let {
                            view.setProjectDimensions(it.width, it.height)
                            view.setProjectBackgroundColor(it.backgroundColor)
                            view.setProjectBpm(it.bpm)
                            view.setBeatsEnabled(it.beatsAndMeasuresEnabled)
                        }
                        view.setLayers(layers)
                        view.setSelectedLayerId(selectedLayerId)
                    }
                )

                if (isHoldingBeatMarker) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp)
                            .testTag("marking_duration_pill"),
                        color = Color(0xFFFFB300),
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, tint = Color.Black, modifier = Modifier.size(14.dp))
                            Text(
                                text = "Marking...",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black
                            )
                        }
                    }
                } else if (suggestedTapBpm != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp)
                            .testTag("tap_tempo_apply_banner"),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        tonalElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Set BPM to ${suggestedTapBpm!!.toInt()}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.clickable {
                                    viewModel.updateProjectParams(suggestedTapBpm!!, true)
                                    suggestedTapBpm = null
                                    beatTapTimestamps.clear()
                                }
                            )
                            IconButton(
                                onClick = {
                                    suggestedTapBpm = null
                                    beatTapTimestamps.clear()
                                },
                                modifier = Modifier
                                    .size(28.dp)
                                    .testTag("tap_tempo_dismiss_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss BPM suggestion",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                } else if (isBuffering) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp)
                            .testTag("preview_buffering_pill"),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "Syncing...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (com.dylnezx.matcha.animator.BuildConfig.DEBUG && showSyncTelemetry && syncTelemetryText.isNotEmpty()) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = syncTelemetryText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFA5D6A7),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
                    }

                    LaunchedEffect(singleActiveLayer) {
                        if (singleActiveLayer == null) {
                            activeDrawerTileName = null
                            forceAddMode = false
                        }
                    }

                    val controlBarPxPerMs = remember(timelinePxPerMs, currentScene.durationMs) {
                        if (timelinePxPerMs > 0f) {
                            timelinePxPerMs.coerceAtLeast(MIN_PX_PER_MS)
                        } else {
                            computeFitPxPerMs(1000f, currentScene.durationMs)
                        }
                    }

                    EditorBottomControlPanel(
                        beatsEnabled = beatsEnabled,
                        bpm = projectBpm,
                        pxPerMs = controlBarPxPerMs,
                        isDrawerOpen = isDrawerOpen,
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onBeatsToggle = { enabled ->
                            viewModel.updateProjectParams(projectBpm, enabled)
                        },
                        onBpmChange = { newBpm ->
                            viewModel.updateProjectParams(newBpm, beatsEnabled)
                        },
                        onToggleDrawer = {
                            isDrawerOpen = !isDrawerOpen
                            if (!isDrawerOpen) {
                                forceAddMode = false
                            }
                        },
                        onUndo = { viewModel.undo() },
                        onRedo = { viewModel.redo() },
                        fillAvailableHeight = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                val voiceRecordUiState = remember(
                    voiceRecordPhase,
                    voiceRecordStartTimeMs,
                    voiceRecorderElapsedMs,
                    voiceRecorderAmplitude,
                    voiceRecorderClipBars,
                    voiceRecordLayerName,
                    voiceRecorderError,
                    isVoicePreviewPlaying
                ) {
                    TimelineVoiceRecordUiState(
                        phase = voiceRecordPhase,
                        startTimeMs = voiceRecordStartTimeMs,
                        elapsedMs = voiceRecorderElapsedMs,
                        amplitude = voiceRecorderAmplitude,
                        waveformBars = voiceRecorderClipBars,
                        layerName = voiceRecordLayerName,
                        errorMessage = voiceRecorderError,
                        isPreviewPlaying = isVoicePreviewPlaying
                    )
                }

                val showVoiceRecordBar = voiceRecordPhase != TimelineVoiceRecordPhase.IDLE
                val showDrawerTileGrid = isDrawerOpen && activeDrawerTile == null && singleActiveLayer != null && !forceAddMode
                val timelineWeight = when {
                    showVoiceRecordBar -> 1f
                    !isDrawerOpen -> 1f
                    showDrawerTileGrid -> 0.45f
                    else -> 0.36f
                }
                val drawerWeight = if (showDrawerTileGrid) 0.55f else 0.64f

                TimelineView(
                    layers = layers,
                    selectedLayerId = selectedLayerId,
                    selectedLayerIds = selectedLayerIds,
                    isMultiSelectMode = isMultiSelectMode,
                    durationMs = currentScene.durationMs,
                    currentTimeMs = uiTimeMs,
                    currentTimeProvider = { currentTimeMs },
                    isPlaying = isPlaying,
                    onSeek = { timeMs -> seekTo(timeMs) },
                    onPlayPause = {
                        if (voiceRecordPhase == TimelineVoiceRecordPhase.RECORDING ||
                            voiceRecordPhase == TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK
                        ) {
                            stopTimelineVoiceRecording()
                        } else {
                            isPlaying = !isPlaying
                        }
                    },
                    onLayerSelected = { id -> selectedLayerId = id.takeIf { it.isNotBlank() } },
                    onToggleLayerMultiSelect = { id ->
                        val nextSet = if (id in selectedLayerIds) {
                            selectedLayerIds - id
                        } else {
                            selectedLayerIds + id
                        }
                        selectedLayerIds = nextSet
                        selectedLayerId = nextSet.firstOrNull()
                    },
                    onSelectAllLayers = {
                        val allIds = layers.map { it.id }.toSet()
                        selectedLayerIds = allIds
                        if (allIds.isNotEmpty()) {
                            selectedLayerId = allIds.first()
                            isMultiSelectMode = true
                        }
                    },
                    onToggleMultiSelectMode = {
                        val nextMode = !isMultiSelectMode
                        isMultiSelectMode = nextMode
                        selectedLayerIds = if (nextMode) {
                            if (selectedLayerId != null) setOf(selectedLayerId!!) else emptySet()
                        } else {
                            emptySet()
                        }
                    },
                    onGroupSelectedLayers = {
                        val groupId = viewModel.groupLayers(selectedLayerIds)
                        if (groupId != null) {
                            isMultiSelectMode = false
                            selectedLayerIds = emptySet()
                            selectedLayerId = groupId
                        }
                    },
                    onUngroupLayer = { groupId ->
                        val ungroupedIds = viewModel.ungroupLayer(groupId)
                        if (selectedLayerId == groupId) {
                            selectedLayerId = ungroupedIds.firstOrNull()
                        }
                    },
                    onDeleteSelectedLayers = {
                        val toRemove = selectedLayerIds
                        viewModel.deleteLayers(toRemove)
                        isMultiSelectMode = false
                        selectedLayerIds = emptySet()
                        if (selectedLayerId in toRemove) {
                            selectedLayerId = layers.firstOrNull { it.id !in toRemove }?.id
                        }
                    },
                    onLayerUpdated = { updatedLayer ->
                        viewModel.updateLayer(updatedLayer)
                    },
                    onDeleteLayer = { id ->
                        viewModel.deleteLayer(id)
                        if (selectedLayerId == id) {
                            selectedLayerId = layers.firstOrNull { it.id != id }?.id
                        }
                    },
                    onDuplicateLayer = { layer ->
                        viewModel.duplicateLayer(layer)
                    },
                    onExtractAudio = { layer ->
                        coroutineScope.launch {
                            val audioLayer = viewModel.extractAudioFromVideo(context, Uri.parse(layer.uri), layer.id)
                            if (audioLayer != null) {
                                viewModel.addLayer(audioLayer, audioLayer.durationMs)
                            } else {
                                android.widget.Toast.makeText(context, "No audio track found in video", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onSplitLayer = { layer ->
                        val fps = project?.fps ?: 30
                        val snapped = applySnapping(
                            timeMs = currentTimeMs,
                            fps = fps,
                            beatsAndMeasuresEnabled = beatsEnabled,
                            bpm = projectBpm,
                            pxPerMs = timelinePxPerMs,
                            snapEnabled = snapEnabled,
                            markers = project!!.markers
                        )
                        val minLen = kotlin.math.max(50L, 1000L / fps.coerceAtLeast(1))
                        val splitAt = snapped.takeIf {
                            it >= layer.startTimeMs + minLen && it <= layer.startTimeMs + layer.durationMs - minLen
                        } ?: currentTimeMs
                        val newSelectedId = viewModel.splitLayer(layer, splitAt)
                        if (newSelectedId != null) {
                            selectedLayerId = newSelectedId
                        }
                    },
                    projectFps = project?.fps ?: 30,
                    bpm = projectBpm,
                    beatsAndMeasuresEnabled = beatsEnabled,
                    onBpmChange = { newBpm -> viewModel.updateProjectParams(newBpm, beatsEnabled) },
                    onBeatsToggle = { enabled -> viewModel.updateProjectParams(projectBpm, enabled) },
                    onAddMidiLayer = { addMidiNoteLayer() },
                    onImportMidi = {
                        midiFilePickerLauncher.launch(arrayOf("audio/midi", "audio/x-midi", "application/x-midi", "*/*"))
                    },
                    markers = project!!.markers,
                    onUpdateMarker = viewModel::updateMarker,
                    onDeleteMarker = viewModel::deleteMarker,
                    onClearAllMarkers = viewModel::clearAllMarkers,
                    showBeatsControlsInToolbar = false,
                    clipEditMode = clipEditMode,
                    onClipEditModeChange = { clipEditMode = it },
                    pxPerMsState = timelinePxPerMs,
                    onPxPerMsChange = { timelinePxPerMs = it },
                    onReorderLayers = { reordered -> viewModel.updateAllLayers(reordered) },
                    snapEnabledState = snapEnabled,
                    onSnapEnabledChange = { snapEnabled = it },
                    compactMode = isDrawerOpen || showVoiceRecordBar,
                    voiceRecordState = if (voiceRecordUiState.isActiveOnTimeline) voiceRecordUiState else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(timelineWeight)
                )

                if (showVoiceRecordBar) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    TimelineVoiceRecordBar(
                        state = voiceRecordUiState,
                        onLayerNameChange = { voiceRecordLayerName = it },
                        onRequestPermission = {
                            voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onStop = { stopTimelineVoiceRecording() },
                        onPreviewToggle = {
                            val file = voiceRecorderFile ?: return@TimelineVoiceRecordBar
                            voicePreviewPlayer.togglePlay(
                                uriString = Uri.fromFile(file).toString(),
                                effects = emptyList()
                            )
                        },
                        onRetake = {
                            voicePreviewPlayer.pause()
                            val startMs = voiceRecordStartTimeMs
                            val name = voiceRecordLayerName
                            voiceRecorder.discardRecording()
                            startTimelineVoicePlaybackAndArm(preserveStartMs = startMs, preserveName = name)
                        },
                        onSave = { saveTimelineVoiceRecording() },
                        onDiscard = { discardTimelineVoiceRecording() }
                    )
                } else if (isDrawerOpen) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    LayoutDrawer(
                        selectedLayer = singleActiveLayer,
                        forceAddMode = forceAddMode,
                        activeTile = activeDrawerTile,
                        currentTimeMs = uiTimeMs,
                        durationMs = currentScene.durationMs,
                        projectFps = project?.fps ?: 30,
                        projectBpm = projectBpm,
                        beatsEnabled = beatsEnabled,
                        availableLayers = (layers + leafLayers).distinctBy { it.id },
                        markers = project!!.markers,
                        pxPerMs = timelinePxPerMs,
                        showHeaderStrip = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(drawerWeight),
                        onSelectTile = { tile -> activeDrawerTileName = tile?.name },
                        onSetForceAddMode = { forceAdd -> forceAddMode = forceAdd },
                        onCloseDrawer = {
                            activeDrawerTileName = null
                            forceAddMode = false
                            isDrawerOpen = false
                        },
                        onSeek = { timeMs -> seekTo(timeMs) },
                        onUnselect = {
                            selectedLayerId = null
                            activeDrawerTileName = null
                            forceAddMode = false
                        },
                        onEnableBeats = { viewModel.updateProjectParams(projectBpm, true) },
                        onLayerUpdated = { updated -> viewModel.updateLayer(updated) },
                        onTransformChanged = { target, newTransform ->
                            viewModel.updateLayer(target.withTransform(newTransform))
                        },
                        onImportedMidiWithBpm = { updatedMidi, targetBpm ->
                            viewModel.updateMidiLayerAndBpm(updatedMidi, targetBpm)
                        },
                        onDeleteLayer = { targetId ->
                            viewModel.deleteLayer(targetId)
                            if (selectedLayerId == targetId) {
                                selectedLayerId = layers.firstOrNull { it.id != targetId }?.id
                            }
                            activeDrawerTileName = null
                            forceAddMode = false
                            isDrawerOpen = false
                        },
                        onTrimHeadToPlayhead = { target ->
                            val snapped = applySnapping(
                                timeMs = currentTimeMs,
                                fps = project?.fps ?: 30,
                                beatsAndMeasuresEnabled = beatsEnabled,
                                bpm = projectBpm,
                                pxPerMs = controlBarPxPerMs,
                                snapEnabled = snapEnabled,
                                markers = project!!.markers
                            )
                            viewModel.trimHeadToPlayhead(target, snapped)
                        },
                        onTrimTailToPlayhead = { target ->
                            val snapped = applySnapping(
                                timeMs = currentTimeMs,
                                fps = project?.fps ?: 30,
                                beatsAndMeasuresEnabled = beatsEnabled,
                                bpm = projectBpm,
                                pxPerMs = controlBarPxPerMs,
                                snapEnabled = snapEnabled,
                                markers = project!!.markers
                            )
                            viewModel.trimTailToPlayhead(target, snapped)
                        },
                        onMoveLayerStartTo = { target ->
                            val snapped = applySnapping(
                                timeMs = currentTimeMs,
                                fps = project?.fps ?: 30,
                                beatsAndMeasuresEnabled = beatsEnabled,
                                bpm = projectBpm,
                                pxPerMs = controlBarPxPerMs,
                                snapEnabled = snapEnabled,
                                markers = project!!.markers
                            )
                            viewModel.moveLayerStartTo(target, snapped)
                        },
                        onMoveLayerEndTo = { target ->
                            val snapped = applySnapping(
                                timeMs = currentTimeMs,
                                fps = project?.fps ?: 30,
                                beatsAndMeasuresEnabled = beatsEnabled,
                                bpm = projectBpm,
                                pxPerMs = controlBarPxPerMs,
                                snapEnabled = snapEnabled,
                                markers = project!!.markers
                            )
                            viewModel.moveLayerEndTo(target, snapped)
                        },
                        onSplitLayer = { target ->
                            val fps = project?.fps ?: 30
                            val snapped = applySnapping(
                                timeMs = currentTimeMs,
                                fps = fps,
                                beatsAndMeasuresEnabled = beatsEnabled,
                                bpm = projectBpm,
                                pxPerMs = controlBarPxPerMs,
                                snapEnabled = snapEnabled,
                                markers = project!!.markers
                            )
                            val minLen = kotlin.math.max(50L, 1000L / fps.coerceAtLeast(1))
                            val splitAt = snapped.takeIf {
                                it >= target.startTimeMs + minLen && it <= target.startTimeMs + target.durationMs - minLen
                            } ?: currentTimeMs
                            val newSelectedId = viewModel.splitLayer(target, splitAt)
                            if (newSelectedId != null) {
                                selectedLayerId = newSelectedId
                            }
                        },
                        onAddPhotoVideo = {
                            mediaPickerLauncher.launch(arrayOf("image/*", "video/*"))
                        },
                        onAdd3DModel = {
                            showImport3DDialog = true
                        },
                        onAddAudio = {
                            audioPickerLauncher.launch(arrayOf("audio/*"))
                        },
                        onAddVoiceRecord = {
                            beginTimelineVoiceRecording()
                        },
                        onAddMidi = {
                            showAudioTypeSheet = true
                        },
                        onAddShapes = {
                            showShapePicker = true
                        },
                        onAddText = {
                            showTextDialog = true
                        }
                    )
                }
            }
                }
            }
        }
    }

    if (showRelinkDialog) {
        RelinkMediaDialog(
            layers = layers,
            onSave = { updatedLayers ->
                val updatedLeaf = updatedLayers.flattenLeafLayers()
                updatedLeaf.forEach { layer ->
                    val uri = when (layer) {
                        is AudioLayer -> layer.uri
                        is MediaLayer -> layer.uri
                        else -> null
                    }
                    if (!uri.isNullOrBlank()) {
                        AudioAnalysisCache.invalidate(uri, context)
                    }
                }
                viewModel.updateAllLayers(updatedLayers)
            },
            onDismiss = { showRelinkDialog = false }
        )
    }

    if (showCanvasBackgroundDialog && project != null) {
        var pendingBackgroundColor by remember(showCanvasBackgroundDialog) {
            mutableIntStateOf(project!!.backgroundColor)
        }
        AlertDialog(
            onDismissRequest = { showCanvasBackgroundDialog = false },
            title = { Text("Canvas Background", fontWeight = FontWeight.Bold) },
            text = {
                CanvasBackgroundSelectorSection(
                    backgroundColor = pendingBackgroundColor,
                    onBackgroundColorChange = { pendingBackgroundColor = it },
                    previewWidth = project!!.width,
                    previewHeight = project!!.height,
                    showAspectPreview = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateBackgroundColor(pendingBackgroundColor)
                        showCanvasBackgroundDialog = false
                    },
                    modifier = Modifier.testTag("canvas_bg_dialog_apply")
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCanvasBackgroundDialog = false },
                    modifier = Modifier.testTag("canvas_bg_dialog_cancel")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    try {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) {
                        return name.substringAfterLast('/').substringAfterLast('\\').trim()
                    }
                }
            }
        }
    } catch (e: Exception) {
        // Fall through to URI segment fallbacks
    }
    val segment = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()
    if (!segment.isNullOrBlank()) {
        return segment
    }
    val path = uri.path?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()
    if (!path.isNullOrBlank()) {
        return path
    }
    return null
}

/**
 * Fits the editor canvas inside the available viewport while reserving room for the bottom
 * control panel and capping portrait height to the square (1:1) bounding box so tall ratios
 * such as 9:16 do not consume extra vertical space beyond a 1:1 canvas.
 */
internal fun computeEditorCanvasSize(
    availableWidth: Dp,
    availableHeight: Dp,
    projectRatio: Float,
    isDrawerOpen: Boolean = false
): Pair<Dp, Dp> {
    val safeRatio = projectRatio.coerceIn(0.1f, 10f)
    val reservedBottomHeight = if (isDrawerOpen) {
        (availableHeight * 0.57f).coerceIn(
            minOf(300.dp, availableHeight * 0.65f),
            460.dp
        )
    } else {
        (availableHeight * 0.45f).coerceIn(
            minOf(200.dp, availableHeight * 0.5f),
            356.dp
        )
    }
    val maxCanvasWidth = (availableWidth - 32.dp).coerceAtLeast(48.dp)
    val maxCanvasHeight = minOf(
        (availableHeight - reservedBottomHeight - 8.dp).coerceAtLeast(48.dp),
        maxCanvasWidth
    )
    val fitByWidthHeight = maxCanvasWidth / safeRatio
    return if (fitByWidthHeight <= maxCanvasHeight) {
        maxCanvasWidth to fitByWidthHeight
    } else {
        (maxCanvasHeight * safeRatio).coerceAtMost(maxCanvasWidth) to maxCanvasHeight
    }
}
