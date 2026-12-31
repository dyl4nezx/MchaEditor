package com.dylnezx.matcha.animator.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class EditorViewModel(
    private val repository: ProjectRepository,
    private val projectId: String
) : ViewModel() {

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val flushMutex = Mutex()
    private var pendingProject: Project? = null
    private var debounceJob: Job? = null

    private val _project = MutableStateFlow<Project?>(null)
    val project: StateFlow<Project?> = _project.asStateFlow()

    private val undoStack = java.util.ArrayDeque<Project>()
    private val redoStack = java.util.ArrayDeque<Project>()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private val maxHistorySize = 30
    private var lastSnapshotTime = 0L

    init {
        loadProject()
    }

    private fun loadProject() {
        viewModelScope.launch {
            val entity = repository.getProjectById(projectId)
            if (entity != null) {
                val deserialized = ProjectSerializer.deserializeProject(
                    entity.serializedData, 
                    entity.id, 
                    entity.name, 
                    entity.width, 
                    entity.height, 
                    entity.fps
                )
                val normalizedScenes = deserialized.scenes.map { s ->
                    if (s.layers.isNotEmpty()) {
                        s.copy(durationMs = computeSceneDurationMs(s.layers))
                    } else s
                }
                _project.value = deserialized.copy(scenes = normalizedScenes)
            }
        }
    }

    private fun pushUndoState(currentProject: Project, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSnapshotTime < 350L && undoStack.isNotEmpty()) {
            return
        }
        lastSnapshotTime = now
        undoStack.push(currentProject)
        if (undoStack.size > maxHistorySize) {
            undoStack.removeLast()
        }
        redoStack.clear()
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = false
    }

    fun undo() {
        val current = _project.value ?: return
        if (undoStack.isNotEmpty()) {
            val previous = undoStack.pop()
            redoStack.push(current)
            _canUndo.value = undoStack.isNotEmpty()
            _canRedo.value = redoStack.isNotEmpty()
            persistAndSet(previous)
        }
    }

    fun redo() {
        val current = _project.value ?: return
        if (redoStack.isNotEmpty()) {
            val next = redoStack.pop()
            undoStack.push(current)
            _canUndo.value = undoStack.isNotEmpty()
            _canRedo.value = redoStack.isNotEmpty()
            persistAndSet(next)
        }
    }
    fun updateProjectParams(bpm: Float, beatsAndMeasuresEnabled: Boolean) {
        val current = _project.value ?: return
        val beatsChanged = current.beatsAndMeasuresEnabled != beatsAndMeasuresEnabled
        pushUndoState(current, force = beatsChanged)
        val clampedBpm = bpm.coerceIn(20f, 300f)
        val oldBpm = current.bpm
        val oldBeats = current.beatsAndMeasuresEnabled
        val bpmChanged = oldBpm > 0f && clampedBpm > 0f && kotlin.math.abs(oldBpm - clampedBpm) >= 0.05f
        val updatedScenes = if (beatsChanged || bpmChanged) {
            fun syncLayerDuration(layer: Layer): Layer = when (layer) {
                is AudioLayer -> layer.recalculateForTempoChange(
                    oldProjectBpm = oldBpm,
                    oldBeatsEnabled = oldBeats,
                    newProjectBpm = clampedBpm,
                    newBeatsEnabled = beatsAndMeasuresEnabled
                )
                is MidiNoteLayer -> if (bpmChanged) {
                    val syncedMs = (layer.durationMs * (oldBpm / clampedBpm)).toLong().coerceAtLeast(100L)
                    layer.copy(durationMs = syncedMs)
                } else layer
                is GroupLayer -> layer.copy(children = layer.children.map(::syncLayerDuration))
                else -> layer
            }
            current.scenes.map { scene ->
                val newLayers = scene.layers.map(::syncLayerDuration)
                val maxDur = computeSceneDurationMs(newLayers)
                scene.copy(layers = newLayers, durationMs = maxDur)
            }
        } else {
            current.scenes
        }
        saveProject(current.copy(bpm = clampedBpm, beatsAndMeasuresEnabled = beatsAndMeasuresEnabled, scenes = updatedScenes), recordUndo = false)
    }

    fun updateBackgroundColor(backgroundColor: Int) {
        val current = _project.value ?: return
        if (current.backgroundColor == backgroundColor) return
        pushUndoState(current, force = true)
        saveProject(current.copy(backgroundColor = backgroundColor), recordUndo = false)
    }

    fun addLayer(layer: Layer, sceneDurationUpdate: Long? = null) {
        addLayers(listOf(layer))
    }

    fun addLayers(newLayers: List<Layer>) {
        if (newLayers.isEmpty()) return
        val current = _project.value ?: return
        pushUndoState(current, force = true)
        val scene = current.scenes.firstOrNull() ?: Scene("main_scene", 5000L, emptyList())

        val updatedLayers = newLayers + scene.layers
        val maxDuration = computeSceneDurationMs(updatedLayers)

        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = if (current.scenes.isEmpty()) listOf(updatedScene) else current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
    }

    fun addLayersWithBpm(newLayers: List<Layer>, targetBpm: Float) {
        if (newLayers.isEmpty()) return
        val current = _project.value ?: return
        pushUndoState(current, force = true)
        val clampedBpm = targetBpm.coerceIn(20f, 300f)
        val oldBpm = current.bpm
        val oldBeats = current.beatsAndMeasuresEnabled

        fun syncExistingLayerDuration(layer: Layer): Layer = when (layer) {
            is AudioLayer -> layer.recalculateForTempoChange(
                oldProjectBpm = oldBpm,
                oldBeatsEnabled = oldBeats,
                newProjectBpm = clampedBpm,
                newBeatsEnabled = true
            )
            is MidiNoteLayer -> if (oldBpm > 0f && kotlin.math.abs(oldBpm - clampedBpm) >= 0.05f) {
                layer.copy(durationMs = (layer.durationMs * (oldBpm / clampedBpm)).toLong().coerceAtLeast(100L))
            } else layer
            is GroupLayer -> layer.copy(children = layer.children.map(::syncExistingLayerDuration))
            else -> layer
        }

        val scene = current.scenes.firstOrNull() ?: Scene("main_scene", 5000L, emptyList())
        val syncedExisting = scene.layers.map(::syncExistingLayerDuration)
        val updatedLayers = newLayers + syncedExisting
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = if (current.scenes.isEmpty()) listOf(updatedScene) else current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(
            current.copy(
                bpm = clampedBpm,
                beatsAndMeasuresEnabled = true,
                scenes = updatedScenes
            ),
            recordUndo = false
        )
    }

    fun updateMidiLayerAndBpm(updatedMidi: MidiNoteLayer, targetBpm: Float) {
        val current = _project.value ?: return
        pushUndoState(current, force = true)
        val clampedBpm = targetBpm.coerceIn(20f, 300f)
        val oldBpm = current.bpm
        val oldBeats = current.beatsAndMeasuresEnabled

        fun syncOtherLayerDuration(layer: Layer): Layer = when {
            layer.id == updatedMidi.id -> updatedMidi
            layer is AudioLayer -> layer.recalculateForTempoChange(
                oldProjectBpm = oldBpm,
                oldBeatsEnabled = oldBeats,
                newProjectBpm = clampedBpm,
                newBeatsEnabled = true
            )
            layer is MidiNoteLayer && oldBpm > 0f && kotlin.math.abs(oldBpm - clampedBpm) >= 0.05f -> {
                layer.copy(durationMs = (layer.durationMs * (oldBpm / clampedBpm)).toLong().coerceAtLeast(100L))
            }
            layer is GroupLayer -> layer.copy(children = layer.children.map(::syncOtherLayerDuration))
            else -> layer
        }

        val scene = current.scenes.firstOrNull() ?: return
        val updatedLayers = scene.layers.map(::syncOtherLayerDuration)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(
            current.copy(
                bpm = clampedBpm,
                beatsAndMeasuresEnabled = true,
                scenes = updatedScenes
            ),
            recordUndo = false
        )
    }

    fun updateLayer(layer: Layer) {
        val current = _project.value ?: return
        pushUndoState(current, force = false)
        val scene = current.scenes.firstOrNull() ?: return
        val updatedLayers = scene.layers.replaceLayerRecursive(layer)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
    }

    fun updateAllLayers(updatedLayers: List<Layer>) {
        val current = _project.value ?: return
        pushUndoState(current, force = true)
        val scene = current.scenes.firstOrNull() ?: return
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
    }

    fun deleteLayer(layerId: String) {
        val current = _project.value ?: return
        pushUndoState(current, force = true)
        val scene = current.scenes.firstOrNull() ?: return
        val updatedLayers = scene.layers.removeLayerRecursive(layerId)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
    }

    fun deleteLayers(layerIds: Set<String>) {
        if (layerIds.isEmpty()) return
        val current = _project.value ?: return
        pushUndoState(current, force = true)
        val scene = current.scenes.firstOrNull() ?: return
        var updatedLayers = scene.layers
        layerIds.forEach { id ->
            updatedLayers = updatedLayers.removeLayerRecursive(id)
        }
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
    }

    fun groupLayers(layerIds: Set<String>): String? {
        if (layerIds.size < 2) return null
        val current = _project.value ?: return null
        val scene = current.scenes.firstOrNull() ?: return null

        // Collect selected layers in visual/z order from top-level (or flatten if nested)
        val selectedTopLevel = scene.layers.filter { it.id in layerIds }
        val toGroup = if (selectedTopLevel.size >= 2) {
            selectedTopLevel
        } else {
            scene.layers.flattenAllLayers().filter { it.id in layerIds && it !is GroupLayer }
        }
        if (toGroup.size < 2) return null

        pushUndoState(current, force = true)
        val groupedIds = toGroup.map { it.id }.toSet()
        val firstIndex = scene.layers.indexOfFirst { it.id in groupedIds }.coerceAtLeast(0)

        var remaining = scene.layers
        groupedIds.forEach { id -> remaining = remaining.removeLayerRecursive(id) }

        val minStart = toGroup.minOf { it.startTimeMs }
        val maxEnd = toGroup.maxOf { it.startTimeMs + it.durationMs }
        val groupDuration = (maxEnd - minStart).coerceAtLeast(100L)
        val groupCount = scene.layers.flattenAllLayers().count { it is GroupLayer }
        val groupId = "group_${System.currentTimeMillis()}"
        val newGroup = GroupLayer(
            id = groupId,
            name = "Group ${groupCount + 1}",
            transform = Transform(),
            startTimeMs = minStart,
            durationMs = groupDuration,
            children = toGroup
        )

        val insertIdx = firstIndex.coerceIn(0, remaining.size)
        val updatedLayers = remaining.toMutableList().apply { add(insertIdx, newGroup) }
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
        return groupId
    }

    fun ungroupLayer(groupId: String): List<String> {
        val current = _project.value ?: return emptyList()
        val scene = current.scenes.firstOrNull() ?: return emptyList()
        val target = scene.layers.findLayerRecursive(groupId) as? GroupLayer ?: return emptyList()

        pushUndoState(current, force = true)
        fun unpackInList(list: List<Layer>): List<Layer> {
            val out = mutableListOf<Layer>()
            for (l in list) {
                if (l.id == groupId && l is GroupLayer) {
                    out.addAll(l.children)
                } else if (l is GroupLayer) {
                    out.add(l.copy(children = unpackInList(l.children)))
                } else {
                    out.add(l)
                }
            }
            return out
        }

        val updatedLayers = unpackInList(scene.layers)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
        return target.children.map { it.id }
    }

    private fun cloneLayerWithNewIds(layer: Layer, suffix: String): Layer {
        val newId = "${layer.javaClass.simpleName.lowercase()}_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(4)}"
        return when (layer) {
            is MediaLayer -> layer.copy(id = newId, name = "${layer.name}$suffix")
            is AudioLayer -> layer.copy(id = newId, name = "${layer.name}$suffix")
            is MidiNoteLayer -> layer.copy(id = newId, name = "${layer.name}$suffix")
            is ShapeLayer -> layer.copy(id = newId, name = "${layer.name}$suffix")
            is TextLayer -> layer.copy(id = newId, name = "${layer.name}$suffix")
            is Model3DLayer -> layer.copy(id = newId, name = "${layer.name}$suffix")
            is GroupLayer -> layer.copy(
                id = newId,
                name = "${layer.name}$suffix",
                children = layer.children.map { cloneLayerWithNewIds(it, "") }
            )
        }
    }

    fun duplicateLayer(layer: Layer) {
        val current = _project.value ?: return
        pushUndoState(current, force = true)
        val scene = current.scenes.firstOrNull() ?: return
        val copied = cloneLayerWithNewIds(layer, " (Copy)")
        fun insertDuplicate(list: List<Layer>): Pair<List<Layer>, Boolean> {
            val idx = list.indexOfFirst { it.id == layer.id }
            if (idx >= 0) {
                return list.toMutableList().apply { add(idx, copied) } to true
            }
            var inserted = false
            val mapped = list.map { l ->
                if (!inserted && l is GroupLayer) {
                    val (newChildren, ok) = insertDuplicate(l.children)
                    if (ok) {
                        inserted = true
                        l.copy(children = newChildren)
                    } else l
                } else l
            }
            return mapped to inserted
        }
        val (mapped, ok) = insertDuplicate(scene.layers)
        val updatedLayers = if (ok) mapped else listOf(copied) + scene.layers
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
    }
    fun splitLayer(layer: Layer, splitTimeMs: Long): String? {
        val current = _project.value ?: return null
        val scene = current.scenes.firstOrNull() ?: return null
        val ctx = RetimeContext(current.bpm, current.beatsAndMeasuresEnabled, current.fps)
        val result = splitLayerAt(
            layer = layer,
            splitTimeMs = splitTimeMs,
            ctx = ctx,
            idProvider = { java.util.UUID.randomUUID().toString() }
        ) ?: return null

        val replacements = listOfNotNull(result.firstHalf, result.secondHalf)
        if (replacements.isEmpty()) return null

        fun replaceWithSplit(list: List<Layer>): Pair<List<Layer>, Boolean> {
            val idx = list.indexOfFirst { it.id == layer.id }
            if (idx >= 0) {
                val mutable = list.toMutableList()
                mutable.removeAt(idx)
                mutable.addAll(idx, replacements)
                return mutable to true
            }
            var replaced = false
            val mapped = list.mapNotNull { l ->
                if (!replaced && l is GroupLayer) {
                    val (newChildren, ok) = replaceWithSplit(l.children)
                    if (ok) {
                        replaced = true
                        if (newChildren.isEmpty()) null else l.copy(children = newChildren)
                    } else l
                } else l
            }
            return mapped to replaced
        }

        val (mappedSplit, splitOk) = replaceWithSplit(scene.layers)
        val updatedLayers = if (splitOk) mappedSplit else replacements + scene.layers
        pushUndoState(current, force = true)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
        return result.secondHalf?.id ?: result.firstHalf?.id
    }

    fun trimHeadToPlayhead(layer: Layer, playheadMs: Long): Boolean {
        val current = _project.value ?: return false
        val scene = current.scenes.firstOrNull() ?: return false
        val clampedPlayhead = playheadMs.coerceAtLeast(0L)
        val oldStart = layer.startTimeMs
        val oldEnd = oldStart + layer.durationMs
        val ctx = RetimeContext(current.bpm, current.beatsAndMeasuresEnabled, current.fps)
        if (clampedPlayhead == oldStart || clampedPlayhead > oldEnd - ctx.minLayerDurationMs) return false

        val result = retimeLayer(layer, clampedPlayhead, oldEnd, ctx) ?: return false
        if (result.layer == layer) return false

        pushUndoState(current, force = true)
        val updatedLayers = scene.layers.replaceLayerRecursive(result.layer)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
        return true
    }

    fun trimTailToPlayhead(layer: Layer, playheadMs: Long): Boolean {
        val current = _project.value ?: return false
        val scene = current.scenes.firstOrNull() ?: return false
        val clampedPlayhead = playheadMs.coerceAtLeast(0L)
        val oldStart = layer.startTimeMs
        val oldEnd = oldStart + layer.durationMs
        val ctx = RetimeContext(current.bpm, current.beatsAndMeasuresEnabled, current.fps)
        if (clampedPlayhead == oldEnd || clampedPlayhead < oldStart + ctx.minLayerDurationMs) return false

        val result = retimeLayer(layer, oldStart, clampedPlayhead, ctx) ?: return false
        if (result.layer == layer) return false

        pushUndoState(current, force = true)
        val updatedLayers = scene.layers.replaceLayerRecursive(result.layer)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
        return true
    }

    fun moveLayerStartTo(layer: Layer, targetStartMs: Long): Boolean {
        val current = _project.value ?: return false
        val newStart = targetStartMs.coerceAtLeast(0L)
        val moved = moveLayerTiming(layer, newStart)
        if (moved == layer) return false

        val scene = current.scenes.firstOrNull() ?: return false
        pushUndoState(current, force = true)
        val updatedLayers = scene.layers.replaceLayerRecursive(moved)
        val maxDuration = computeSceneDurationMs(updatedLayers)
        val updatedScene = scene.copy(durationMs = maxDuration, layers = updatedLayers)
        val updatedScenes = current.scenes.map { if (it.id == scene.id) updatedScene else it }
        saveProject(current.copy(scenes = updatedScenes), recordUndo = false)
        return true
    }

    fun moveLayerEndTo(layer: Layer, targetEndMs: Long): Boolean {
        val targetStart = (targetEndMs - layer.durationMs).coerceAtLeast(0L)
        return moveLayerStartTo(layer, targetStart)
    }

    fun addMarker(timeMs: Long, durationMs: Long = 0L, label: String = ""): TimelineMarker? {
        val current = _project.value ?: return null
        val marker = TimelineMarker(
            id = "marker_${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(4)}",
            timeMs = timeMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            label = label.trim()
        )
        pushUndoState(current, force = true)
        val updatedMarkers = (current.markers + marker).sortedBy { it.timeMs }
        saveProject(current.copy(markers = updatedMarkers), recordUndo = false)
        return marker
    }

    fun updateMarker(
        markerId: String,
        timeMs: Long? = null,
        durationMs: Long? = null,
        label: String? = null
    ) {
        val current = _project.value ?: return
        if (current.markers.none { it.id == markerId }) return
        pushUndoState(current, force = true)
        val updatedMarkers = current.markers.map { m ->
            if (m.id == markerId) {
                m.copy(
                    timeMs = (timeMs ?: m.timeMs).coerceAtLeast(0L),
                    durationMs = (durationMs ?: m.durationMs).coerceAtLeast(0L),
                    label = label?.trim() ?: m.label
                )
            } else m
        }.sortedBy { it.timeMs }
        saveProject(current.copy(markers = updatedMarkers), recordUndo = false)
    }

    fun deleteMarker(markerId: String) {
        val current = _project.value ?: return
        if (current.markers.none { it.id == markerId }) return
        pushUndoState(current, force = true)
        val updatedMarkers = current.markers.filterNot { it.id == markerId }
        saveProject(current.copy(markers = updatedMarkers), recordUndo = false)
    }

    fun clearAllMarkers() {
        val current = _project.value ?: return
        if (current.markers.isEmpty()) return
        pushUndoState(current, force = true)
        saveProject(current.copy(markers = emptyList()), recordUndo = false)
    }



    fun renameProject(newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        val current = _project.value ?: return
        if (current.name == trimmed) return
        viewModelScope.launch {
            val resolvedName = repository.resolveUniqueName(trimmed, excludeProjectId = current.id)
            val latest = _project.value ?: return@launch
            if (latest.name == resolvedName) return@launch
            pushUndoState(latest, force = true)
            saveProject(latest.copy(name = resolvedName, lastEdited = System.currentTimeMillis()), recordUndo = false)
        }
    }

    fun saveProject(updatedProject: Project, recordUndo: Boolean = true) {
        if (recordUndo) {
            _project.value?.let { pushUndoState(it, force = true) }
        }
        persistAndSet(updatedProject)
    }

    private fun persistAndSet(updatedProject: Project) {
        _project.value = updatedProject
        synchronized(this) {
            pendingProject = updatedProject
            debounceJob?.cancel()
            debounceJob = persistScope.launch {
                delay(400L)
                flushPending()
            }
        }
    }

    private suspend fun flushPending() {
        val toSave = synchronized(this) {
            val p = pendingProject
            pendingProject = null
            p
        } ?: return

        flushMutex.withLock {
            val serialized = ProjectSerializer.serializeProject(toSave)
            val entity = ProjectEntity(
                id = toSave.id,
                name = toSave.name,
                lastEdited = System.currentTimeMillis(),
                width = toSave.width,
                height = toSave.height,
                fps = toSave.fps,
                serializedData = serialized
            )
            repository.insertProject(entity)
        }
    }

    fun flushNow() {
        synchronized(this) {
            debounceJob?.cancel()
        }
        runBlocking(Dispatchers.Default) {
            flushPending()
        }
    }

    override fun onCleared() {
        super.onCleared()
        synchronized(this) {
            debounceJob?.cancel()
        }
        runBlocking(Dispatchers.Default) {
            flushPending()
        }
        persistScope.cancel()
    }

    suspend fun extractAudioFromVideo(context: android.content.Context, videoUri: android.net.Uri, sourceLayerId: String): AudioLayer? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val extractor = android.media.MediaExtractor()
        try {
            extractor.setDataSource(context, videoUri, null)
            var audioTrackIndex = -1
            var audioFormat: android.media.MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return@withContext null // no audio track present

            val outputFile = java.io.File(context.filesDir, "extracted_audio_${System.currentTimeMillis()}.m4a")
            val muxer = android.media.MediaMuxer(outputFile.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(audioFormat)
            muxer.start()
            extractor.selectTrack(audioTrackIndex)
            val buffer = java.nio.ByteBuffer.allocate(1 shl 20)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(outTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
            
            val durationUs = try {
                audioFormat.getLong(android.media.MediaFormat.KEY_DURATION)
            } catch (e: Exception) {
                0L
            }

            val sourceLayer = _project.value?.scenes?.firstOrNull()?.layers?.find { it.id == sourceLayerId } as? MediaLayer
            val extractedName = if (sourceLayer != null && sourceLayer.name.isNotBlank()) {
                "${sourceLayer.name} Audio"
            } else {
                "Extracted Audio"
            }

            val extractedUri = android.net.Uri.fromFile(outputFile)
            val inspection = com.dylnezx.matcha.animator.engine.audio.AudioBpmDetector.inspectAudioUri(context, extractedUri)
            val rawDurationMs = if (inspection.durationMs > 0L) inspection.durationMs else (durationUs / 1000L).coerceAtLeast(100L)
            val proj = _project.value
            val projBpm = proj?.bpm ?: 120f
            val projBeats = proj?.beatsAndMeasuresEnabled ?: false
            val detectedBpm = inspection.detectedBpm
            val syncedDurationMs = if (projBeats && detectedBpm in 20f..350f && projBpm in 20f..350f) {
                (rawDurationMs * (detectedBpm.toDouble() / projBpm.toDouble())).toLong().coerceAtLeast(100L)
            } else {
                rawDurationMs
            }

            val newAudioLayer = AudioLayer(
                id = java.util.UUID.randomUUID().toString(),
                name = extractedName,
                transform = Transform(),
                uri = extractedUri.toString(),
                startTimeMs = 0L,
                durationMs = syncedDurationMs,
                originalPath = sourceLayer?.originalPath ?: outputFile.name,
                detectedBpm = detectedBpm,
                sourceDurationMs = rawDurationMs,
                syncToProjectBpm = true
            )

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val currentProject = _project.value
                val layerToUpdate = currentProject?.scenes?.firstOrNull()?.layers?.find { it.id == sourceLayerId }
                if (layerToUpdate is com.dylnezx.matcha.animator.data.model.MediaLayer) {
                    updateLayer(layerToUpdate.copy(isMuted = true))
                }
            }
            
            newAudioLayer
        } catch (e: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    companion object {
        fun provideFactory(
            repository: ProjectRepository,
            projectId: String
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return EditorViewModel(repository, projectId) as T
            }
        }
    }
}
