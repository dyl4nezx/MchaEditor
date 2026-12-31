package com.dylnezx.matcha.animator.data.project

import android.util.Log
import com.dylnezx.matcha.animator.data.model.*
import org.json.JSONArray
import org.json.JSONObject

object ProjectSerializer {

    const val CURRENT_SCHEMA_VERSION = 2

    fun serializeProject(project: Project): String {
        val root = JSONObject()
        root.put("schemaVersion", CURRENT_SCHEMA_VERSION)
        root.put("id", project.id)
        root.put("name", project.name)
        root.put("lastEdited", project.lastEdited)
        root.put("width", project.width)
        root.put("height", project.height)
        root.put("fps", project.fps)
        root.put("bpm", project.bpm.toDouble())
        root.put("beatsAndMeasuresEnabled", project.beatsAndMeasuresEnabled)
        root.put("backgroundColor", project.backgroundColor)

        val markersArray = JSONArray()
        for (marker in project.markers) {
            val mObj = JSONObject()
            mObj.put("id", marker.id)
            mObj.put("timeMs", marker.timeMs)
            mObj.put("durationMs", marker.durationMs)
            mObj.put("label", marker.label)
            markersArray.put(mObj)
        }
        root.put("markers", markersArray)

        val scenesArray = JSONArray()
        for (scene in project.scenes) {
            val sceneObj = JSONObject()
            sceneObj.put("id", scene.id)
            sceneObj.put("durationMs", scene.durationMs)
            val layersArray = JSONArray()
            for (layer in scene.layers) {
                layersArray.put(serializeLayer(layer))
            }
            sceneObj.put("layers", layersArray)
            scenesArray.put(sceneObj)
        }
        root.put("scenes", scenesArray)

        return root.toString()
    }

    fun deserializeProject(json: String, fallbackId: String, fallbackName: String, fallbackW: Int, fallbackH: Int, fallbackFps: Int): Project {
        if (json.isBlank() || json == "{}") {
            return Project(fallbackId, fallbackName, System.currentTimeMillis(), fallbackW, fallbackH, fallbackFps, emptyList())
        }
        
        try {
            val root = JSONObject(json)
            // Initial mediaUri handling from legacy creation
            if (root.has("mediaUri") && !root.has("scenes")) {
                val uri = root.getString("mediaUri")
                val mediaLayer = MediaLayer(effects = emptyList(), 
                    id = "layer_${System.currentTimeMillis()}",
                    name = "Imported Media",
                    transform = Transform(),
                    uri = uri
                )
                val scene = Scene("scene_1", 5000L, listOf(mediaLayer))
                return Project(fallbackId, fallbackName, System.currentTimeMillis(), fallbackW, fallbackH, fallbackFps, listOf(scene))
            }

            val schemaVersion = root.optInt("schemaVersion", 1)
            val id = root.optString("id", fallbackId)
            val name = root.optString("name", fallbackName)
            val lastEdited = root.optLong("lastEdited", System.currentTimeMillis())
            val width = root.optInt("width", fallbackW)
            val height = root.optInt("height", fallbackH)
            val fps = root.optInt("fps", fallbackFps)
            val bpm = root.optDouble("bpm", 120.0).toFloat()
            val beatsAndMeasuresEnabled = root.optBoolean("beatsAndMeasuresEnabled", false)
            val backgroundColor = root.optInt("backgroundColor", 0xFF141416.toInt())

            val scenesList = mutableListOf<Scene>()
            if (root.has("scenes")) {
                val scenesArray = root.getJSONArray("scenes")
                for (i in 0 until scenesArray.length()) {
                    val sceneObj = scenesArray.getJSONObject(i)
                    val sId = sceneObj.optString("id", "scene_$i")
                    val durationMs = sceneObj.optLong("durationMs", 5000L)
                    val layersList = mutableListOf<Layer>()
                    if (sceneObj.has("layers")) {
                        val layersArray = sceneObj.getJSONArray("layers")
                        for (j in 0 until layersArray.length()) {
                            layersList.add(deserializeLayer(layersArray.getJSONObject(j), schemaVersion))
                        }
                    }
                    scenesList.add(Scene(sId, durationMs, layersList))
                }
            }

            val markersList = mutableListOf<TimelineMarker>()
            val markersArr = root.optJSONArray("markers")
            if (markersArr != null) {
                for (i in 0 until markersArr.length()) {
                    val mObj = markersArr.optJSONObject(i) ?: continue
                    val mId = mObj.optString("id", "marker_$i")
                    val timeMs = mObj.optLong("timeMs", 0L).coerceAtLeast(0L)
                    val durMs = mObj.optLong("durationMs", 0L).coerceAtLeast(0L)
                    val label = mObj.optString("label", "")
                    markersList.add(TimelineMarker(id = mId, timeMs = timeMs, durationMs = durMs, label = label))
                }
            }

            return Project(id, name, lastEdited, width, height, fps, scenesList, bpm, beatsAndMeasuresEnabled, backgroundColor, markersList)
        } catch (e: Exception) {
            e.printStackTrace()
            return Project(fallbackId, fallbackName, System.currentTimeMillis(), fallbackW, fallbackH, fallbackFps, emptyList())
        }
    }

    private fun serializeLayer(layer: Layer): JSONObject {
        val obj = JSONObject()
        obj.put("id", layer.id)
        obj.put("name", layer.name)
        obj.put("startTimeMs", layer.startTimeMs)
        obj.put("durationMs", layer.durationMs)
        obj.put("blendMode", layer.blendMode)
        obj.put("isMask", layer.isMask)
        obj.put("speedMultiplier", layer.speedMultiplier)
        obj.put("sourceOffsetMs", layer.sourceOffsetMs)
        obj.put("volume", layer.volume.toDouble())
        obj.put("isMuted", layer.isMuted)
        obj.put("isVisible", layer.isVisible)
        obj.put("transform", serializeTransform(layer.transform))
        val effectsArray = JSONArray()
        layer.effects.forEach { effectsArray.put(serializeEffectModel(it)) }
        obj.put("effects", effectsArray)
        when (layer) {
            is MediaLayer -> {
                obj.put("type", "MediaLayer")
                obj.put("uri", layer.uri)
                if (layer.originalPath != null) {
                    obj.put("originalPath", layer.originalPath)
                }
                obj.put("pitchSemitones", layer.pitchSemitones.toDouble())
                obj.put("pan", layer.pan.toDouble())
                obj.put("sourceDurationMs", layer.sourceDurationMs)
                obj.put("isStillImage", layer.isStillImage)
                obj.put("opticalFlow", layer.opticalFlow)
                if (layer.timeRemapMs.isNotEmpty() && layer.timeRemapFrameMs > 0L) {
                    val remapArr = JSONArray()
                    for (ms in layer.timeRemapMs) remapArr.put(ms)
                    obj.put("timeRemapMs", remapArr)
                    obj.put("timeRemapFrameMs", layer.timeRemapFrameMs)
                }
            }
            is AudioLayer -> {
                obj.put("type", "AudioLayer")
                obj.put("uri", layer.uri)
                if (layer.originalPath != null) {
                    obj.put("originalPath", layer.originalPath)
                }
                obj.put("isAcidized", layer.isAcidized)
                obj.put("acidBpm", layer.acidBpm.toDouble())
                obj.put("acidBeats", layer.acidBeats)
                obj.put("syncToProjectBpm", layer.syncToProjectBpm)
                obj.put("pitchSemitones", layer.pitchSemitones.toDouble())
                obj.put("pan", layer.pan.toDouble())
                obj.put("detectedBpm", layer.detectedBpm.toDouble())
                obj.put("sourceDurationMs", layer.sourceDurationMs)
                obj.put("loopEnabled", layer.loopEnabled)
                obj.put("pitchCorrectionMethod", layer.pitchCorrectionMethod)
                if (layer.pitchRegions.isNotEmpty()) {
                    val regionsArr = JSONArray()
                    layer.pitchRegions.forEach { reg ->
                        val rObj = JSONObject()
                        rObj.put("id", reg.id)
                        rObj.put("startMs", reg.startMs)
                        rObj.put("endMs", reg.endMs)
                        rObj.put("detectedMidiNote", reg.detectedMidiNote.toDouble())
                        rObj.put("targetMidiNote", reg.targetMidiNote.toDouble())
                        rObj.put("correctionAmount", reg.correctionAmount.toDouble())
                        rObj.put("pitchDriftScale", reg.pitchDriftScale.toDouble())
                        regionsArr.put(rObj)
                    }
                    obj.put("pitchRegions", regionsArr)
                }
            }
            is MidiNoteLayer -> {
                obj.put("type", "MidiNoteLayer")
                val notesArr = JSONArray()
                layer.notes.forEach { n ->
                    val nObj = JSONObject()
                    nObj.put("id", n.id)
                    nObj.put("midiNote", n.midiNote)
                    nObj.put("startBeat", n.startBeat.toDouble())
                    nObj.put("durationBeats", n.durationBeats.toDouble())
                    nObj.put("velocity", n.velocity.toDouble())
                    if (n.channel in 0..15) nObj.put("channel", n.channel)
                    if (n.programNumber != null) nObj.put("programNumber", n.programNumber)
                    notesArr.put(nObj)
                }
                obj.put("notes", notesArr)
                obj.put("samplerMode", layer.samplerMode.name)
                obj.put("oscWaveform", layer.oscWaveform)
                obj.put("attackMs", layer.attackMs.toDouble())
                obj.put("decayMs", layer.decayMs.toDouble())
                obj.put("sustainLevel", layer.sustainLevel.toDouble())
                obj.put("releaseMs", layer.releaseMs.toDouble())
                obj.put("sampleUri", layer.sampleUri)
                obj.put("sampleName", layer.sampleName)
                obj.put("sampleRootNote", layer.sampleRootNote)
                obj.put("sampleIsAcidized", layer.sampleIsAcidized)
                obj.put("sampleAcidBpm", layer.sampleAcidBpm.toDouble())
                obj.put("sampleAcidBeats", layer.sampleAcidBeats)
                obj.put("sampleLoopStretch", layer.sampleLoopStretch)
                obj.put("soundFontUri", layer.soundFontUri)
                obj.put("soundFontName", layer.soundFontName)
                obj.put("soundFontPresetIndex", layer.soundFontPresetIndex)
                obj.put("midiChannel", layer.midiChannel)
                if (layer.drawWavetable.isNotEmpty()) {
                    val wtArr = JSONArray()
                    layer.drawWavetable.forEach { wtArr.put(it.toDouble()) }
                    obj.put("drawWavetable", wtArr)
                }
                obj.put("drawAttack", layer.drawAttack.toDouble())
                obj.put("drawDecay", layer.drawDecay.toDouble())
                obj.put("drawSustain", layer.drawSustain.toDouble())
                obj.put("drawRelease", layer.drawRelease.toDouble())
                obj.put("drawCutoff", layer.drawCutoff.toDouble())
                obj.put("drawReso", layer.drawReso.toDouble())
                obj.put("drawUnison", layer.drawUnison.toDouble())
                obj.put("drawDetune", layer.drawDetune.toDouble())
                obj.put("drawVibRate", layer.drawVibRate.toDouble())
                obj.put("drawVibDep", layer.drawVibDep.toDouble())
                obj.put("drawDlyTime", layer.drawDlyTime.toDouble())
                obj.put("drawDlyMix", layer.drawDlyMix.toDouble())
                obj.put("drawGlide", layer.drawGlide.toDouble())
                obj.put("drawVolume", layer.drawVolume.toDouble())
                obj.put("drumKit", layer.drumKit)
                obj.put("drumPitch", layer.drumPitch.toDouble())
                obj.put("drumDecay", layer.drumDecay.toDouble())
                obj.put("drumTone", layer.drumTone.toDouble())
                obj.put("drumDrive", layer.drumDrive.toDouble())
                obj.put("drumVolume", layer.drumVolume.toDouble())
                val gainsArr = JSONArray()
                layer.drumPadGains.forEach { gainsArr.put(it.toDouble()) }
                obj.put("drumPadGains", gainsArr)
                val pitchesArr = JSONArray()
                layer.drumPadPitches.forEach { pitchesArr.put(it.toDouble()) }
                obj.put("drumPadPitches", pitchesArr)
                val mutesArr = JSONArray()
                layer.drumPadMutes.forEach { mutesArr.put(it) }
                obj.put("drumPadMutes", mutesArr)
                val samplesArr = JSONArray()
                layer.drumPadSamples.forEach { samplesArr.put(it) }
                obj.put("drumPadSamples", samplesArr)
                obj.put("loopEnabled", layer.loopEnabled)
                obj.put("loopLengthBeats", layer.loopLengthBeats.toDouble())
                obj.put("beatsPerBar", layer.beatsPerBar)
                obj.put("loopOffsetBeats", layer.loopOffsetBeats.toDouble())
            }
            is ShapeLayer -> {
                obj.put("type", "ShapeLayer")
                obj.put("shapeType", layer.shapeType)
                obj.put("fillColor", layer.fillColor)
                obj.put("strokeColor", layer.strokeColor)
                obj.put("strokeWidth", layer.strokeWidth.toDouble())
                val paramsObj = JSONObject()
                layer.shapeParams.forEach { (k, v) ->
                    paramsObj.put(k, serializeKeyframes(v))
                }
                obj.put("shapeParams", paramsObj)
                obj.put("bezierPathData", layer.bezierPathData)
                if (layer.bezierPathKeyframes.isNotEmpty()) {
                    obj.put("bezierPathKeyframes", serializeStringKeyframes(layer.bezierPathKeyframes))
                }
                if (layer.waveformAudioLayerId != null) {
                    obj.put("waveformAudioLayerId", layer.waveformAudioLayerId)
                }
                obj.put("waveformStyle", layer.waveformStyle)
                obj.put("waveformMode", layer.waveformMode)
                obj.put("waveformSignal", layer.waveformSignal)
            }
            is TextLayer -> {
                obj.put("type", "TextLayer")
                obj.put("text", layer.text)
                obj.put("fontSize", layer.fontSize.toDouble())
                obj.put("textColor", layer.textColor)
                obj.put("fontFamily", layer.fontFamily)
                obj.put("isBold", layer.isBold)
                obj.put("isItalic", layer.isItalic)
            }
            is Model3DLayer -> {
                obj.put("type", "Model3DLayer")
                obj.put("objUri", layer.objUri)
                if (layer.originalPath != null) obj.put("originalPath", layer.originalPath)
                if (layer.textureUri != null) obj.put("textureUri", layer.textureUri)
                obj.put("baseColor", layer.baseColor)
                obj.put("rotX", serializeKeyframes(layer.rotX))
                obj.put("rotY", serializeKeyframes(layer.rotY))
                obj.put("rotZ", serializeKeyframes(layer.rotZ))
                obj.put("modelScale", serializeKeyframes(layer.modelScale))
                obj.put("fov", layer.fov.toDouble())
                obj.put("enableLighting", layer.enableLighting)
                obj.put("wireframe", layer.wireframe)
                obj.put("doubleSided", layer.doubleSided)
                val anim3DArr = JSONArray()
                layer.animated3DProperties.forEach { anim3DArr.put(it) }
                obj.put("animated3DProperties", anim3DArr)
                if (layer.partTextures.isNotEmpty()) {
                    val partTexObj = JSONObject()
                    layer.partTextures.forEach { (partName, texUri) ->
                        partTexObj.put(partName, texUri)
                    }
                    obj.put("partTextures", partTexObj)
                }
            }
            is GroupLayer -> {
                obj.put("type", "GroupLayer")
                obj.put("isExpanded", layer.isExpanded)
                val childrenArr = JSONArray()
                layer.children.forEach { child -> childrenArr.put(serializeLayer(child)) }
                obj.put("children", childrenArr)
            }
        }
        return obj
    }

    private fun deserializeLayer(obj: JSONObject, schemaVersion: Int = CURRENT_SCHEMA_VERSION): Layer {
        val id = obj.optString("id", "")
        val name = obj.optString("name", "Unnamed Layer")
        val startTimeMs = obj.optLong("startTimeMs", 0L)
        val durationMs = obj.optLong("durationMs", 5000L)
        val blendMode = obj.optString("blendMode", "NORMAL")
        val isMask = obj.optBoolean("isMask", false)
        val speedMultiplier = obj.optDouble("speedMultiplier", 1.0).toFloat()
        val sourceOffsetMs = obj.optLong("sourceOffsetMs", 0L)
        val rawTransform = deserializeTransform(obj.optJSONObject("transform"))
        val transform = if (schemaVersion < 2) rawTransform.shiftAbsoluteToLocal(startTimeMs) else rawTransform
        val effectsArray = obj.optJSONArray("effects")
        val effectsList = mutableListOf<EffectModel>()
        if (effectsArray != null) {
            for (i in 0 until effectsArray.length()) {
                effectsList.add(deserializeEffectModel(effectsArray.getJSONObject(i)))
            }
        }
        val type = obj.optString("type", "")

        val volume = obj.optDouble("volume", 1.0).toFloat()
        val isMuted = obj.optBoolean("isMuted", false)
        val isVisible = obj.optBoolean("isVisible", true)
        val originalPath = if (obj.has("originalPath") && !obj.isNull("originalPath")) obj.optString("originalPath") else null

        return when (type) {
            "MediaLayer" -> MediaLayer(
                id = id,
                name = name,
                transform = transform,
                effects = effectsList,
                startTimeMs = startTimeMs,
                durationMs = durationMs,
                blendMode = blendMode,
                isMask = isMask,
                speedMultiplier = speedMultiplier,
                sourceOffsetMs = sourceOffsetMs,
                volume = volume,
                isMuted = isMuted,
                isVisible = isVisible,
                uri = obj.optString("uri", ""),
                originalPath = originalPath,
                pitchSemitones = obj.optDouble("pitchSemitones", 0.0).toFloat(),
                pan = obj.optDouble("pan", 0.0).toFloat(),
                sourceDurationMs = obj.optLong("sourceDurationMs", 0L),
                isStillImage = obj.optBoolean("isStillImage", false),
                opticalFlow = obj.optBoolean("opticalFlow", false),
                timeRemapMs = obj.optJSONArray("timeRemapMs")?.let { arr ->
                    List(arr.length()) { idx -> arr.optLong(idx, 0L) }
                } ?: emptyList(),
                timeRemapFrameMs = obj.optLong("timeRemapFrameMs", 0L)
            )
            "AudioLayer" -> AudioLayer(
                id = id,
                name = name,
                transform = transform,
                effects = effectsList,
                startTimeMs = startTimeMs,
                durationMs = durationMs,
                blendMode = blendMode,
                isMask = isMask,
                speedMultiplier = speedMultiplier,
                sourceOffsetMs = sourceOffsetMs,
                volume = volume,
                isMuted = isMuted,
                isVisible = isVisible,
                uri = obj.optString("uri", ""),
                originalPath = originalPath,
                isAcidized = obj.optBoolean("isAcidized", false),
                acidBpm = obj.optDouble("acidBpm", 0.0).toFloat(),
                acidBeats = obj.optInt("acidBeats", 0),
                syncToProjectBpm = obj.optBoolean("syncToProjectBpm", true),
                pitchSemitones = obj.optDouble("pitchSemitones", 0.0).toFloat(),
                pan = obj.optDouble("pan", 0.0).toFloat(),
                detectedBpm = obj.optDouble("detectedBpm", 0.0).toFloat(),
                sourceDurationMs = obj.optLong("sourceDurationMs", 0L),
                loopEnabled = obj.optBoolean("loopEnabled", obj.optBoolean("isAcidized", false)),
                pitchRegions = obj.optJSONArray("pitchRegions")?.let { arr ->
                    List(arr.length()) { idx ->
                        val rObj = arr.getJSONObject(idx)
                        PitchCorrectionRegion(
                            id = rObj.optString("id", "pitch_reg_$idx"),
                            startMs = rObj.optLong("startMs", 0L),
                            endMs = rObj.optLong("endMs", 0L),
                            detectedMidiNote = rObj.optDouble("detectedMidiNote", 60.0).toFloat(),
                            targetMidiNote = rObj.optDouble("targetMidiNote", 60.0).toFloat(),
                            correctionAmount = rObj.optDouble("correctionAmount", 1.0).toFloat().coerceIn(0f, 1f),
                            pitchDriftScale = rObj.optDouble("pitchDriftScale", 1.0).toFloat().coerceIn(0f, 2f)
                        )
                    }
                } ?: emptyList(),
                pitchCorrectionMethod = obj.optString("pitchCorrectionMethod", "PSOLA")
            )
            "MidiNoteLayer" -> {
                val notesArr = obj.optJSONArray("notes")
                val notesList = mutableListOf<MidiNoteEvent>()
                if (notesArr != null) {
                    for (k in 0 until notesArr.length()) {
                        val nObj = notesArr.getJSONObject(k)
                        notesList.add(
                            MidiNoteEvent(
                                id = nObj.optString("id", "note_$k"),
                                midiNote = nObj.optInt("midiNote", 60),
                                startBeat = nObj.optDouble("startBeat", 0.0).toFloat(),
                                durationBeats = nObj.optDouble("durationBeats", 1.0).toFloat(),
                                velocity = nObj.optDouble("velocity", 0.85).toFloat(),
                                channel = nObj.optInt("channel", -1),
                                programNumber = if (nObj.has("programNumber") && !nObj.isNull("programNumber")) {
                                    nObj.optInt("programNumber").coerceIn(0, 127)
                                } else {
                                    null
                                }
                            )
                        )
                    }
                }
                val modeStr = obj.optString("samplerMode", SamplerMode.OSCILLATOR.name)
                val mode = try {
                    SamplerMode.valueOf(modeStr)
                } catch (_: Exception) {
                    SamplerMode.OSCILLATOR
                }
                MidiNoteLayer(
                    id = id,
                    name = name,
                    transform = transform,
                    effects = effectsList,
                    startTimeMs = startTimeMs,
                    durationMs = durationMs,
                    blendMode = blendMode,
                    isMask = isMask,
                    speedMultiplier = speedMultiplier,
                    sourceOffsetMs = sourceOffsetMs,
                    volume = volume,
                    isMuted = isMuted,
                    isVisible = isVisible,
                    notes = notesList,
                    samplerMode = mode,
                    oscWaveform = obj.optInt("oscWaveform", 0),
                    attackMs = obj.optDouble("attackMs", 10.0).toFloat(),
                    decayMs = obj.optDouble("decayMs", 120.0).toFloat(),
                    sustainLevel = obj.optDouble("sustainLevel", 0.7).toFloat(),
                    releaseMs = obj.optDouble("releaseMs", 180.0).toFloat(),
                    sampleUri = obj.optString("sampleUri", ""),
                    sampleName = obj.optString("sampleName", ""),
                    sampleRootNote = obj.optInt("sampleRootNote", 60),
                    sampleIsAcidized = obj.optBoolean("sampleIsAcidized", false),
                    sampleAcidBpm = obj.optDouble("sampleAcidBpm", 0.0).toFloat(),
                    sampleAcidBeats = obj.optInt("sampleAcidBeats", 0),
                    sampleLoopStretch = obj.optBoolean("sampleLoopStretch", true),
                    soundFontUri = obj.optString("soundFontUri", "built_in://piano"),
                    soundFontName = obj.optString("soundFontName", "Built-in Grand Piano"),
                    soundFontPresetIndex = obj.optInt("soundFontPresetIndex", 0),
                    midiChannel = obj.optInt("midiChannel", 0).coerceIn(0, 15),
                    drawWavetable = obj.optJSONArray("drawWavetable")?.let { arr ->
                        List(arr.length()) { idx -> arr.optDouble(idx, 0.0).toFloat().coerceIn(-1f, 1f) }
                    } ?: emptyList(),
                    drawAttack = obj.optDouble("drawAttack", 0.05).toFloat().coerceIn(0f, 1f),
                    drawDecay = obj.optDouble("drawDecay", 0.35).toFloat().coerceIn(0f, 1f),
                    drawSustain = obj.optDouble("drawSustain", 0.75).toFloat().coerceIn(0f, 1f),
                    drawRelease = obj.optDouble("drawRelease", 0.30).toFloat().coerceIn(0f, 1f),
                    drawCutoff = obj.optDouble("drawCutoff", 0.85).toFloat().coerceIn(0f, 1f),
                    drawReso = obj.optDouble("drawReso", 0.15).toFloat().coerceIn(0f, 1f),
                    drawUnison = obj.optDouble("drawUnison", 0.34).toFloat().coerceIn(0f, 1f),
                    drawDetune = obj.optDouble("drawDetune", 0.25).toFloat().coerceIn(0f, 1f),
                    drawVibRate = obj.optDouble("drawVibRate", 0.45).toFloat().coerceIn(0f, 1f),
                    drawVibDep = obj.optDouble("drawVibDep", 0.00).toFloat().coerceIn(0f, 1f),
                    drawDlyTime = obj.optDouble("drawDlyTime", 0.40).toFloat().coerceIn(0f, 1f),
                    drawDlyMix = obj.optDouble("drawDlyMix", 0.20).toFloat().coerceIn(0f, 1f),
                    drawGlide = obj.optDouble("drawGlide", 0.00).toFloat().coerceIn(0f, 1f),
                    drawVolume = obj.optDouble("drawVolume", 0.70).toFloat().coerceIn(0f, 1f),
                    drumKit = obj.optString("drumKit", "HARD_TRAP"),
                    drumPitch = obj.optDouble("drumPitch", 0.50).toFloat().coerceIn(0f, 1f),
                    drumDecay = obj.optDouble("drumDecay", 0.85).toFloat().coerceIn(0f, 1f),
                    drumTone = obj.optDouble("drumTone", 0.95).toFloat().coerceIn(0f, 1f),
                    drumDrive = obj.optDouble("drumDrive", 0.00).toFloat().coerceIn(0f, 1f),
                    drumVolume = obj.optDouble("drumVolume", 0.85).toFloat().coerceIn(0f, 1f),
                    drumPadGains = obj.optJSONArray("drumPadGains")?.let { arr ->
                        List(8) { idx ->
                            if (idx < arr.length()) arr.optDouble(idx, 0.85).toFloat().coerceIn(0f, 1f) else 0.85f
                        }
                    } ?: List(8) { 0.85f },
                    drumPadPitches = obj.optJSONArray("drumPadPitches")?.let { arr ->
                        List(8) { idx ->
                            if (idx < arr.length()) arr.optDouble(idx, 0.50).toFloat().coerceIn(0f, 1f) else 0.50f
                        }
                    } ?: List(8) { 0.50f },
                    drumPadMutes = obj.optJSONArray("drumPadMutes")?.let { arr ->
                        List(8) { idx ->
                            if (idx < arr.length()) arr.optBoolean(idx, false) else false
                        }
                    } ?: List(8) { false },
                    drumPadSamples = obj.optJSONArray("drumPadSamples")?.let { arr ->
                        List(8) { idx ->
                            if (idx < arr.length()) arr.optInt(idx, 0).coerceAtLeast(0) else 0
                        }
                    } ?: List(8) { 0 },
                    loopEnabled = obj.optBoolean("loopEnabled", true),
                    loopLengthBeats = obj.optDouble("loopLengthBeats", 0.0).toFloat().coerceAtLeast(0f),
                    beatsPerBar = obj.optInt("beatsPerBar", 4).coerceIn(1, 16),
                    loopOffsetBeats = obj.optDouble("loopOffsetBeats", 0.0).toFloat()
                )
            }
            "ShapeLayer" -> {
                val shapeParams = mutableMapOf<String, List<Keyframe<Float>>>()
                val paramsObj = obj.optJSONObject("shapeParams")
                if (paramsObj != null) {
                    paramsObj.keys().forEach { k ->
                        val arr = paramsObj.optJSONArray(k)
                        if (arr != null) shapeParams[k] = deserializeKeyframes(arr, 0f)
                    }
                }
                val wfAudioId = if (obj.has("waveformAudioLayerId") && !obj.isNull("waveformAudioLayerId")) {
                    obj.optString("waveformAudioLayerId").takeIf { it.isNotBlank() }
                } else null
                val rawSignal = obj.optString("waveformSignal", "spectrum")
                val rawMode = obj.optString("waveformMode", "spectrum")
                val migratedMode = when (rawMode.lowercase()) {
                    "spectrum", "level", "scroll", "static" -> rawMode.lowercase()
                    "live" -> "scroll"
                    "full", "realtime", "reactive", "" -> if (rawSignal.equals("rms", ignoreCase = true)) "level" else "spectrum"
                    else -> "spectrum"
                }
                ShapeLayer(
                    id = id,
                    name = name,
                    transform = transform,
                    effects = effectsList,
                    startTimeMs = startTimeMs,
                    durationMs = durationMs,
                    blendMode = blendMode,
                    isMask = isMask,
                    speedMultiplier = speedMultiplier,
                    sourceOffsetMs = sourceOffsetMs,
                    volume = volume,
                    isMuted = isMuted,
                    isVisible = isVisible,
                    shapeType = obj.optString("shapeType", "rectangle"),
                    fillColor = obj.optInt("fillColor", 0xFF4CAF50.toInt()),
                    strokeColor = obj.optInt("strokeColor", 0xFFFFFFFF.toInt()),
                    strokeWidth = obj.optDouble("strokeWidth", 4.0).toFloat(),
                    shapeParams = shapeParams,
                    bezierPathData = obj.optString("bezierPathData", ""),
                    bezierPathKeyframes = deserializeStringKeyframes(obj.optJSONArray("bezierPathKeyframes")),
                    waveformAudioLayerId = wfAudioId,
                    waveformStyle = obj.optString("waveformStyle", "bars"),
                    waveformMode = migratedMode,
                    waveformSignal = rawSignal
                )
            }
            "TextLayer" -> {
                TextLayer(
                    id = id,
                    name = name,
                    transform = transform,
                    effects = effectsList,
                    startTimeMs = startTimeMs,
                    durationMs = durationMs,
                    blendMode = blendMode,
                    isMask = isMask,
                    speedMultiplier = speedMultiplier,
                    sourceOffsetMs = sourceOffsetMs,
                    volume = volume,
                    isMuted = isMuted,
                    isVisible = isVisible,
                    text = obj.optString("text", "Text"),
                    fontSize = obj.optDouble("fontSize", 48.0).toFloat(),
                    textColor = obj.optInt("textColor", 0xFFFFFFFF.toInt()),
                    fontFamily = obj.optString("fontFamily", "Default"),
                    isBold = obj.optBoolean("isBold", false),
                    isItalic = obj.optBoolean("isItalic", false)
                )
            }
            "Model3DLayer" -> {
                val texUri = if (obj.has("textureUri") && !obj.isNull("textureUri")) obj.optString("textureUri") else null
                val anim3DArr = obj.optJSONArray("animated3DProperties")
                val anim3DSet = mutableSetOf<String>()
                if (anim3DArr != null) {
                    for (k in 0 until anim3DArr.length()) {
                        anim3DSet.add(anim3DArr.getString(k))
                    }
                }
                fun migrate3DKfs(kfs: List<Keyframe<Float>>): List<Keyframe<Float>> =
                    if (schemaVersion < 2 && startTimeMs > 0L) {
                        kfs.map { it.copy(timeMs = (it.timeMs - startTimeMs).coerceAtLeast(0L)) }.sortedBy { it.timeMs }
                    } else kfs
                val partTexObj = obj.optJSONObject("partTextures")
                val partTexturesMap = LinkedHashMap<String, String>()
                if (partTexObj != null) {
                    val keys = partTexObj.keys()
                    while (keys.hasNext()) {
                        val partKey = keys.next()
                        if (!partTexObj.isNull(partKey)) {
                            partTexturesMap[partKey] = partTexObj.optString(partKey)
                        }
                    }
                }
                Model3DLayer(
                    id = id,
                    name = name,
                    transform = transform,
                    effects = effectsList,
                    startTimeMs = startTimeMs,
                    durationMs = durationMs,
                    blendMode = blendMode,
                    isMask = isMask,
                    speedMultiplier = speedMultiplier,
                    sourceOffsetMs = sourceOffsetMs,
                    volume = volume,
                    isMuted = isMuted,
                    isVisible = isVisible,
                    objUri = obj.optString("objUri", "preset://cube"),
                    originalPath = originalPath,
                    textureUri = texUri,
                    baseColor = obj.optInt("baseColor", 0xFF88A96E.toInt()),
                    rotX = migrate3DKfs(deserializeKeyframes(obj.optJSONArray("rotX"), 15f)),
                    rotY = migrate3DKfs(deserializeKeyframes(obj.optJSONArray("rotY"), -25f)),
                    rotZ = migrate3DKfs(deserializeKeyframes(obj.optJSONArray("rotZ"), 0f)),
                    modelScale = migrate3DKfs(deserializeKeyframes(obj.optJSONArray("modelScale"), 1f)),
                    fov = obj.optDouble("fov", 45.0).toFloat(),
                    enableLighting = obj.optBoolean("enableLighting", true),
                    wireframe = obj.optBoolean("wireframe", false),
                    doubleSided = obj.optBoolean("doubleSided", true),
                    animated3DProperties = anim3DSet,
                    partTextures = partTexturesMap
                )
            }
            "DrawingLayer" -> {
                TextLayer(
                    id = id,
                    name = name,
                    transform = transform,
                    effects = effectsList,
                    startTimeMs = startTimeMs,
                    durationMs = durationMs,
                    blendMode = blendMode,
                    isMask = isMask,
                    speedMultiplier = speedMultiplier,
                    sourceOffsetMs = sourceOffsetMs,
                    volume = volume,
                    isMuted = isMuted,
                    isVisible = isVisible,
                    text = "Text",
                    fontSize = 48f
                )
            }
            "GroupLayer" -> {
                val childrenArr = obj.optJSONArray("children")
                val childrenList = mutableListOf<Layer>()
                if (childrenArr != null) {
                    for (k in 0 until childrenArr.length()) {
                        childrenList.add(deserializeLayer(childrenArr.getJSONObject(k), schemaVersion))
                    }
                }
                GroupLayer(
                    id = id,
                    name = name,
                    transform = transform,
                    effects = effectsList,
                    startTimeMs = startTimeMs,
                    durationMs = durationMs,
                    blendMode = blendMode,
                    isMask = isMask,
                    speedMultiplier = speedMultiplier,
                    sourceOffsetMs = sourceOffsetMs,
                    volume = volume,
                    isMuted = isMuted,
                    isVisible = isVisible,
                    children = childrenList,
                    isExpanded = obj.optBoolean("isExpanded", true)
                )
            }
            else -> ShapeLayer(id, name, transform, effectsList, startTimeMs, durationMs, blendMode, isMask, speedMultiplier, sourceOffsetMs, volume, isMuted, isVisible, "unknown")
        }
    }

    private fun serializeTransform(t: Transform): JSONObject {
        val obj = JSONObject()
        obj.put("positionX", serializeKeyframes(t.positionX))
        obj.put("positionY", serializeKeyframes(t.positionY))
        obj.put("pivotX", serializeKeyframes(t.pivotX))
        obj.put("pivotY", serializeKeyframes(t.pivotY))
        obj.put("scaleX", serializeKeyframes(t.scaleX))
        obj.put("scaleY", serializeKeyframes(t.scaleY))
        obj.put("rotation", serializeKeyframes(t.rotation))
        obj.put("opacity", serializeKeyframes(t.opacity))
        obj.put("flipHorizontal", t.flipHorizontal)
        obj.put("flipVertical", t.flipVertical)
        obj.put("cropLeft", serializeKeyframes(t.cropLeft))
        obj.put("cropTop", serializeKeyframes(t.cropTop))
        obj.put("cropRight", serializeKeyframes(t.cropRight))
        obj.put("cropBottom", serializeKeyframes(t.cropBottom))
        val animArr = JSONArray()
        t.animatedProperties.forEach { animArr.put(it) }
        obj.put("animatedProperties", animArr)
        return obj
    }

    private fun deserializeTransform(obj: JSONObject?): Transform {
        if (obj == null) return Transform()
        val animArr = obj.optJSONArray("animatedProperties")
        val animSet = mutableSetOf<String>()
        if (animArr != null) {
            for (i in 0 until animArr.length()) {
                animSet.add(animArr.getString(i))
            }
        }
        return Transform(
            positionX = deserializeKeyframes(obj.optJSONArray("positionX"), 0f),
            positionY = deserializeKeyframes(obj.optJSONArray("positionY"), 0f),
            pivotX = deserializeKeyframes(obj.optJSONArray("pivotX"), 0.5f),
            pivotY = deserializeKeyframes(obj.optJSONArray("pivotY"), 0.5f),
            scaleX = deserializeKeyframes(obj.optJSONArray("scaleX"), 1f),
            scaleY = deserializeKeyframes(obj.optJSONArray("scaleY"), 1f),
            rotation = deserializeKeyframes(obj.optJSONArray("rotation"), 0f),
            opacity = deserializeKeyframes(obj.optJSONArray("opacity"), 1f),
            flipHorizontal = obj.optBoolean("flipHorizontal", false),
            flipVertical = obj.optBoolean("flipVertical", false),
            cropLeft = deserializeKeyframes(obj.optJSONArray("cropLeft"), 0f),
            cropTop = deserializeKeyframes(obj.optJSONArray("cropTop"), 0f),
            cropRight = deserializeKeyframes(obj.optJSONArray("cropRight"), 0f),
            cropBottom = deserializeKeyframes(obj.optJSONArray("cropBottom"), 0f),
            animatedProperties = animSet
        )
    }

    private fun serializeKeyframes(kfs: List<Keyframe<Float>>): JSONArray {
        val arr = JSONArray()
        kfs.forEach { kf ->
            val o = JSONObject()
            o.put("t", kf.timeMs)
            o.put("v", kf.value)
            o.put("cType", kf.curve.type.name)
            o.put("c1x", kf.curve.cp1x.toDouble())
            o.put("c1y", kf.curve.cp1y.toDouble())
            o.put("c2x", kf.curve.cp2x.toDouble())
            o.put("c2y", kf.curve.cp2y.toDouble())
            if (kf.curve.param1 != 0f) o.put("p1", kf.curve.param1.toDouble())
            if (kf.curve.param2 != 0f) o.put("p2", kf.curve.param2.toDouble())
            arr.put(o)
        }
        return arr
    }

    private fun deserializeKeyframes(arr: JSONArray?, defaultVal: Float): List<Keyframe<Float>> {
        if (arr == null || arr.length() == 0) return listOf(Keyframe(0L, defaultVal))
        val list = mutableListOf<Keyframe<Float>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val cType = try {
                SpeedCurve.Type.valueOf(o.optString("cType", "LINEAR"))
            } catch (e: Exception) {
                Log.e("ProjectSerializer", "Unknown SpeedCurve type, falling back to LINEAR", e)
                SpeedCurve.Type.LINEAR
            }
            val curve = SpeedCurve(
                type = cType,
                cp1x = o.optDouble("c1x", 0.0).toFloat(),
                cp1y = o.optDouble("c1y", 0.0).toFloat(),
                cp2x = o.optDouble("c2x", 1.0).toFloat(),
                cp2y = o.optDouble("c2y", 1.0).toFloat(),
                param1 = o.optDouble("p1", 0.0).toFloat(),
                param2 = o.optDouble("p2", 0.0).toFloat()
            )
            list.add(Keyframe(o.optLong("t", 0L), o.optDouble("v", defaultVal.toDouble()).toFloat(), curve))
        }
        return list
    }

    private fun serializeStringKeyframes(kfs: List<Keyframe<String>>): JSONArray {
        val arr = JSONArray()
        kfs.forEach { kf ->
            val o = JSONObject()
            o.put("t", kf.timeMs)
            o.put("v", kf.value)
            o.put("cType", kf.curve.type.name)
            o.put("c1x", kf.curve.cp1x.toDouble())
            o.put("c1y", kf.curve.cp1y.toDouble())
            o.put("c2x", kf.curve.cp2x.toDouble())
            o.put("c2y", kf.curve.cp2y.toDouble())
            if (kf.curve.param1 != 0f) o.put("p1", kf.curve.param1.toDouble())
            if (kf.curve.param2 != 0f) o.put("p2", kf.curve.param2.toDouble())
            arr.put(o)
        }
        return arr
    }

    private fun deserializeStringKeyframes(arr: JSONArray?): List<Keyframe<String>> {
        if (arr == null || arr.length() == 0) return emptyList()
        val list = mutableListOf<Keyframe<String>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val cType = try {
                SpeedCurve.Type.valueOf(o.optString("cType", "LINEAR"))
            } catch (e: Exception) {
                Log.e("ProjectSerializer", "Unknown SpeedCurve type for string keyframe, falling back to LINEAR", e)
                SpeedCurve.Type.LINEAR
            }
            val curve = SpeedCurve(
                type = cType,
                cp1x = o.optDouble("c1x", 0.0).toFloat(),
                cp1y = o.optDouble("c1y", 0.0).toFloat(),
                cp2x = o.optDouble("c2x", 1.0).toFloat(),
                cp2y = o.optDouble("c2y", 1.0).toFloat(),
                param1 = o.optDouble("p1", 0.0).toFloat(),
                param2 = o.optDouble("p2", 0.0).toFloat()
            )
            list.add(Keyframe(o.optLong("t", 0L), o.optString("v", ""), curve))
        }
        return list
    }

    private fun serializeEffectModel(model: EffectModel): JSONObject {
        val obj = JSONObject()
        obj.put("id", model.id)
        obj.put("type", model.type)
        val paramsObj = JSONObject()
        model.params.forEach { (k, kfList) ->
            paramsObj.put(k, serializeKeyframes(kfList))
        }
        obj.put("params", paramsObj)
        if (model.stringParams.isNotEmpty()) {
            val strObj = JSONObject()
            model.stringParams.forEach { (k, v) ->
                strObj.put(k, v)
            }
            obj.put("stringParams", strObj)
        }
        return obj
    }

    private fun deserializeEffectModel(obj: JSONObject): EffectModel {
        val id = obj.optString("id", "")
        val type = obj.optString("type", "")
        val paramsObj = obj.optJSONObject("params")
        val params = mutableMapOf<String, List<Keyframe<Float>>>()
        if (paramsObj != null) {
            val keys = paramsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val kfArray = paramsObj.optJSONArray(k)
                if (kfArray != null) {
                    params[k] = deserializeKeyframes(kfArray, 0f)
                } else {
                    // Fallback for legacy static float values
                    val num = paramsObj.optDouble(k, 0.0).toFloat()
                    params[k] = listOf(Keyframe(0L, num))
                }
            }
        }
        val strParamsObj = obj.optJSONObject("stringParams")
        val stringParams = mutableMapOf<String, String>()
        if (strParamsObj != null) {
            val sKeys = strParamsObj.keys()
            while (sKeys.hasNext()) {
                val k = sKeys.next()
                stringParams[k] = strParamsObj.optString(k, "")
            }
        }
        return EffectModel(id, type, params, stringParams)
    }
}
