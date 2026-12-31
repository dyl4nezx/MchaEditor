package com.dylnezx.matcha.animator.data.model

import com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator
import com.dylnezx.matcha.animator.engine.vector.BezierPath
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToLong

data class RetimeContext(
    val bpm: Float = 120f,
    val beatsEnabled: Boolean = false,
    val fps: Int = 30
) {
    val minLayerDurationMs: Long
        get() = max(50L, 1000L / fps.coerceAtLeast(1))
}

data class RetimeResult(
    val layer: Layer,
    val clampedToSourceLimit: Boolean = false
)

data class SplitResult(
    val firstHalf: Layer?,
    val secondHalf: Layer?
)

fun sourceRate(layer: Layer, ctx: RetimeContext): Float {
    val safeSpeed = layer.speedMultiplier.coerceIn(0.1f, 8.0f)
    return when (layer) {
        is AudioLayer -> layer.effectiveAudioStretchRatio(ctx.beatsEnabled, ctx.bpm)
        is MediaLayer -> safeSpeed
        else -> safeSpeed
    }
}

fun computeMinAllowedStartMs(layer: Layer, ctx: RetimeContext): Long {
    val oldStart = layer.startTimeMs
    return when (layer) {
        is MediaLayer -> {
            if (layer.isStillImage) 0L
            else {
                val rate = sourceRate(layer, ctx).toDouble().coerceAtLeast(0.01)
                val maxExtendMs = floor(layer.sourceOffsetMs.toDouble() / rate).toLong().coerceAtLeast(0L)
                (oldStart - maxExtendMs).coerceAtLeast(0L)
            }
        }
        is AudioLayer -> {
            if (layer.isLoopingAudio()) {
                0L
            } else {
                val rate = sourceRate(layer, ctx).toDouble().coerceAtLeast(0.01)
                val maxExtendMs = floor(layer.sourceOffsetMs.toDouble() / rate).toLong().coerceAtLeast(0L)
                (oldStart - maxExtendMs).coerceAtLeast(0L)
            }
        }
        else -> 0L
    }
}

fun computeMaxAllowedEndMs(layer: Layer, ctx: RetimeContext, fallbackMaxEndMs: Long? = null): Long? {
    val start = layer.startTimeMs
    val rate = sourceRate(layer, ctx).toDouble().coerceAtLeast(0.01)
    val sourceLimitEnd: Long? = when (layer) {
        is MediaLayer -> {
            if (!layer.isStillImage && layer.sourceDurationMs > 0L) {
                val remaining = (layer.sourceDurationMs - layer.sourceOffsetMs).coerceAtLeast(0L)
                start + floor(remaining.toDouble() / rate).toLong()
            } else null
        }
        is AudioLayer -> {
            if (!layer.isLoopingAudio() && layer.sourceDurationMs > 0L) {
                val remaining = (layer.sourceDurationMs - layer.sourceOffsetMs).coerceAtLeast(0L)
                start + floor(remaining.toDouble() / rate).toLong()
            } else null
        }
        else -> null
    }
    return when {
        sourceLimitEnd != null && fallbackMaxEndMs != null -> minOf(sourceLimitEnd, fallbackMaxEndMs)
        sourceLimitEnd != null -> sourceLimitEnd
        else -> fallbackMaxEndMs
    }
}

/**
 * Rebases layer-local float keyframes when the layer head shifts by [cutMs] (= newStartMs - oldStartMs).
 * - cutMs > 0: trims head forward; evaluates exact value at [cutMs] for t=0 and shifts later keyframes left by [cutMs].
 * - cutMs < 0: extends head backward by (-cutMs); shifts animated keyframes right by (-cutMs), keeping single static t=0 anchors at 0L.
 * - Tail changes do NOT touch keyframes (non-destructive).
 */
fun rebaseFloatKeyframes(kfs: List<Keyframe<Float>>, cutMs: Long): List<Keyframe<Float>> {
    if (kfs.isEmpty() || cutMs == 0L) return kfs
    if (cutMs > 0L) {
        val sorted = kfs.sortedBy { it.timeMs }
        val valueAtCut = KeyframeInterpolator.evaluateFloat(sorted, cutMs, sorted.first().value)
        val exactAtCut = sorted.firstOrNull { it.timeMs == cutMs }
        val anchor = Keyframe(
            timeMs = 0L,
            value = valueAtCut,
            curve = exactAtCut?.curve ?: SpeedCurve(SpeedCurve.Type.LINEAR)
        )
        val tail = sorted.filter { it.timeMs > cutMs }.map { it.copy(timeMs = it.timeMs - cutMs) }
        return listOf(anchor) + tail
    } else {
        val extendMs = -cutMs
        if (kfs.size == 1 && kfs.first().timeMs == 0L) {
            return kfs
        }
        return kfs.sortedBy { it.timeMs }.map { it.copy(timeMs = it.timeMs + extendMs) }
    }
}

fun rebaseBezierKeyframes(
    kfs: List<Keyframe<String>>,
    fallbackJson: String,
    cutMs: Long
): Pair<List<Keyframe<String>>, String> {
    if (kfs.isEmpty() || cutMs == 0L) return kfs to fallbackJson
    if (cutMs > 0L) {
        val sorted = kfs.sortedBy { it.timeMs }
        val jsonAtCut = BezierPath.evaluateKeyframesToJson(sorted, fallbackJson, cutMs)
        val exactAtCut = sorted.firstOrNull { it.timeMs == cutMs }
        val anchor = Keyframe(
            timeMs = 0L,
            value = jsonAtCut,
            curve = exactAtCut?.curve ?: SpeedCurve(SpeedCurve.Type.LINEAR)
        )
        val tail = sorted.filter { it.timeMs > cutMs }.map { it.copy(timeMs = it.timeMs - cutMs) }
        return (listOf(anchor) + tail) to jsonAtCut
    } else {
        val extendMs = -cutMs
        val shifted = if (kfs.size == 1 && kfs.first().timeMs == 0L) {
            kfs
        } else {
            kfs.sortedBy { it.timeMs }.map { it.copy(timeMs = it.timeMs + extendMs) }
        }
        return shifted to fallbackJson
    }
}

fun Transform.rebaseKeyframes(cutMs: Long): Transform {
    if (cutMs == 0L) return this
    return copy(
        positionX = rebaseFloatKeyframes(positionX, cutMs),
        positionY = rebaseFloatKeyframes(positionY, cutMs),
        pivotX = rebaseFloatKeyframes(pivotX, cutMs),
        pivotY = rebaseFloatKeyframes(pivotY, cutMs),
        scaleX = rebaseFloatKeyframes(scaleX, cutMs),
        scaleY = rebaseFloatKeyframes(scaleY, cutMs),
        rotation = rebaseFloatKeyframes(rotation, cutMs),
        opacity = rebaseFloatKeyframes(opacity, cutMs),
        cropLeft = rebaseFloatKeyframes(cropLeft, cutMs),
        cropTop = rebaseFloatKeyframes(cropTop, cutMs),
        cropRight = rebaseFloatKeyframes(cropRight, cutMs),
        cropBottom = rebaseFloatKeyframes(cropBottom, cutMs)
    )
}

fun Transform.shiftAbsoluteToLocal(startTimeMs: Long): Transform {
    if (startTimeMs <= 0L) return this
    fun shiftList(kfs: List<Keyframe<Float>>): List<Keyframe<Float>> =
        kfs.map { it.copy(timeMs = (it.timeMs - startTimeMs).coerceAtLeast(0L)) }.sortedBy { it.timeMs }
    return copy(
        positionX = shiftList(positionX),
        positionY = shiftList(positionY),
        pivotX = shiftList(pivotX),
        pivotY = shiftList(pivotY),
        scaleX = shiftList(scaleX),
        scaleY = shiftList(scaleY),
        rotation = shiftList(rotation),
        opacity = shiftList(opacity),
        cropLeft = shiftList(cropLeft),
        cropTop = shiftList(cropTop),
        cropRight = shiftList(cropRight),
        cropBottom = shiftList(cropBottom)
    )
}

fun List<EffectModel>.rebaseKeyframes(cutMs: Long): List<EffectModel> {
    if (cutMs == 0L || isEmpty()) return this
    return map { eff ->
        eff.copy(params = eff.params.mapValues { (_, kfs) -> rebaseFloatKeyframes(kfs, cutMs) })
    }
}

/**
 * Pure translation of a layer on the timeline without altering duration, sourceOffsetMs, or layer-local keyframes.
 * Shifts GroupLayer children recursively by deltaMs.
 */
fun moveLayerTiming(layer: Layer, targetStartMs: Long): Layer {
    val newStart = targetStartMs.coerceAtLeast(0L)
    val deltaMs = newStart - layer.startTimeMs
    if (deltaMs == 0L) return layer
    return when (layer) {
        is MediaLayer -> layer.copy(startTimeMs = newStart)
        is ShapeLayer -> layer.copy(startTimeMs = newStart)
        is TextLayer -> layer.copy(startTimeMs = newStart)
        is AudioLayer -> layer.copy(startTimeMs = newStart)
        is MidiNoteLayer -> layer.copy(startTimeMs = newStart)
        is Model3DLayer -> layer.copy(startTimeMs = newStart)
        is GroupLayer -> layer.copy(
            startTimeMs = newStart,
            children = layer.children.map { it.shiftTimingRecursive(deltaMs) }
        )
    }
}

/**
 * Unified, non-destructive layer head/tail retiming.
 * - Clamps head extension to available sourceOffsetMs (for video/audio) without moving the whole clip.
 * - Clamps tail extension to sourceDurationMs (for video/audio) when known (> 0L).
 * - Still images, shapes, text, 3D models, MIDI, and groups extend freely down to 0L.
 * - Updates sourceOffsetMs by headDelta * sourceRate(layer, ctx).
 * - Rebases Transform, Effects, Shape, Bezier, Model3D, and MIDI keyframes on head changes; leaves tail keyframes intact.
 * Returns null if the requested range is invalid (< minLayerDurationMs).
 */
fun retimeLayer(
    layer: Layer,
    requestedStartMs: Long,
    requestedEndMs: Long,
    ctx: RetimeContext
): RetimeResult? {
    val oldStart = layer.startTimeMs
    val oldEnd = oldStart + layer.durationMs
    val minLen = ctx.minLayerDurationMs
    val rawStart = requestedStartMs.coerceAtLeast(0L)
    val rawEnd = requestedEndMs

    if (rawEnd < rawStart + minLen) return null

    var clampedToSourceLimit = false
    val rate = sourceRate(layer, ctx).toDouble().coerceAtLeast(0.01)

    // 1. Clamp head extension against available sourceOffsetMs for finite media/audio
    var hitSourceStartClamp = false
    val clampedStart: Long = if (rawStart < oldStart) {
        val minAllowedStart = computeMinAllowedStartMs(layer, ctx)
        if (rawStart < minAllowedStart) {
            clampedToSourceLimit = true
            val maxExtendMs = floor(layer.sourceOffsetMs.toDouble() / rate).toLong().coerceAtLeast(0L)
            if (oldStart - maxExtendMs >= 0L && minAllowedStart == oldStart - maxExtendMs) {
                hitSourceStartClamp = true
            }
            minAllowedStart
        } else {
            rawStart
        }
    } else {
        rawStart
    }

    if (rawEnd < clampedStart + minLen) return null

    val headDelta = clampedStart - oldStart
    val newSourceOffset: Long = when (layer) {
        is MediaLayer -> {
            if (layer.isStillImage) 0L
            else if (hitSourceStartClamp) 0L
            else (layer.sourceOffsetMs + (headDelta.toDouble() * rate).roundToLong()).coerceAtLeast(0L)
        }
        is AudioLayer -> {
            if (layer.isLoopingAudio() && layer.sourceDurationMs > 0L) {
                val cycleTimelineMs = layer.loopCycleDurationMs(ctx.beatsEnabled, ctx.bpm)
                val cycleSourceMs = kotlin.math.round(cycleTimelineMs.toDouble() * rate).toLong()
                    .coerceAtLeast(layer.sourceDurationMs)
                val raw = layer.sourceOffsetMs + (headDelta.toDouble() * rate).roundToLong()
                val mod = raw % cycleSourceMs
                if (mod < 0L) mod + cycleSourceMs else mod
            } else if (hitSourceStartClamp) {
                0L
            } else {
                (layer.sourceOffsetMs + (headDelta.toDouble() * rate).roundToLong()).coerceAtLeast(0L)
            }
        }
        else -> layer.sourceOffsetMs
    }

    // 2. Clamp tail extension against known sourceDurationMs for finite (non-looping) video/audio
    val maxAllowedEnd: Long? = when (layer) {
        is MediaLayer -> {
            if (!layer.isStillImage && layer.sourceDurationMs > 0L) {
                val remaining = (layer.sourceDurationMs - newSourceOffset).coerceAtLeast(0L)
                clampedStart + floor(remaining.toDouble() / rate).toLong()
            } else null
        }
        is AudioLayer -> {
            if (!layer.isLoopingAudio() && layer.sourceDurationMs > 0L) {
                val remaining = (layer.sourceDurationMs - newSourceOffset).coerceAtLeast(0L)
                clampedStart + floor(remaining.toDouble() / rate).toLong()
            } else null
        }
        else -> null
    }

    val clampedEnd: Long = if (maxAllowedEnd != null && rawEnd > maxAllowedEnd) {
        clampedToSourceLimit = true
        maxAllowedEnd
    } else {
        rawEnd
    }

    if (clampedEnd < clampedStart + minLen) {
        return null
    }

    val newDuration = clampedEnd - clampedStart
    if (clampedStart == oldStart && clampedEnd == oldEnd) {
        return RetimeResult(layer, clampedToSourceLimit)
    }

    val updatedTransform = layer.transform.rebaseKeyframes(headDelta)
    val updatedEffects = layer.effects.rebaseKeyframes(headDelta)

    val updatedLayer: Layer = when (layer) {
        is MediaLayer -> layer.copy(
            startTimeMs = clampedStart,
            durationMs = newDuration,
            sourceOffsetMs = newSourceOffset,
            transform = updatedTransform,
            effects = updatedEffects
        )
        is AudioLayer -> layer.copy(
            startTimeMs = clampedStart,
            durationMs = newDuration,
            sourceOffsetMs = newSourceOffset,
            transform = updatedTransform,
            effects = updatedEffects
        )
        is MidiNoteLayer -> {
            if (layer.loopEnabled && layer.effectiveLoopBeats() > 0.01f) {
                val newOffsetBeats = if (headDelta != 0L) {
                    val safeBpm = ctx.bpm.coerceIn(20f, 350f)
                    val deltaBeats = (headDelta / 60000.0 * safeBpm).toFloat()
                    val loopBeats = layer.effectiveLoopBeats()
                    val mod = (layer.loopOffsetBeats + deltaBeats) % loopBeats
                    val wrapped = if (mod < 0f) mod + loopBeats else mod
                    if (kotlin.math.abs(wrapped - loopBeats) < 1e-4f || kotlin.math.abs(wrapped) < 1e-4f) 0f else wrapped
                } else {
                    layer.normalizedLoopOffsetBeats()
                }
                layer.copy(
                    startTimeMs = clampedStart,
                    durationMs = newDuration,
                    loopOffsetBeats = newOffsetBeats,
                    transform = updatedTransform,
                    effects = updatedEffects
                )
            } else {
                val updatedNotes = if (headDelta != 0L) {
                    val safeBpm = ctx.bpm.coerceIn(20f, 350f)
                    val deltaBeats = (headDelta / 60000.0 * safeBpm).toFloat()
                    if (headDelta > 0L) {
                        layer.notes.mapNotNull { n ->
                            if (n.startBeat + n.durationBeats > deltaBeats) {
                                val newNoteStart = (n.startBeat - deltaBeats).coerceAtLeast(0f)
                                val newNoteDur = (n.startBeat + n.durationBeats - max(n.startBeat, deltaBeats)).coerceAtLeast(0.05f)
                                n.copy(startBeat = newNoteStart, durationBeats = newNoteDur)
                            } else null
                        }
                    } else {
                        layer.notes.map { n -> n.copy(startBeat = n.startBeat - deltaBeats) }
                    }
                } else {
                    layer.notes
                }
                layer.copy(
                    startTimeMs = clampedStart,
                    durationMs = newDuration,
                    notes = updatedNotes,
                    transform = updatedTransform,
                    effects = updatedEffects
                )
            }
        }
        is ShapeLayer -> {
            val updatedShapeParams = if (headDelta != 0L) {
                layer.shapeParams.mapValues { (_, kfs) -> rebaseFloatKeyframes(kfs, headDelta) }
            } else {
                layer.shapeParams
            }
            val (updatedBezierKfs, updatedBezierData) = rebaseBezierKeyframes(
                layer.bezierPathKeyframes,
                layer.bezierPathData,
                headDelta
            )
            layer.copy(
                startTimeMs = clampedStart,
                durationMs = newDuration,
                transform = updatedTransform,
                effects = updatedEffects,
                shapeParams = updatedShapeParams,
                bezierPathData = updatedBezierData,
                bezierPathKeyframes = updatedBezierKfs
            )
        }
        is TextLayer -> layer.copy(
            startTimeMs = clampedStart,
            durationMs = newDuration,
            transform = updatedTransform,
            effects = updatedEffects
        )
        is Model3DLayer -> {
            layer.copy(
                startTimeMs = clampedStart,
                durationMs = newDuration,
                transform = updatedTransform,
                effects = updatedEffects,
                rotX = rebaseFloatKeyframes(layer.rotX, headDelta),
                rotY = rebaseFloatKeyframes(layer.rotY, headDelta),
                rotZ = rebaseFloatKeyframes(layer.rotZ, headDelta),
                modelScale = rebaseFloatKeyframes(layer.modelScale, headDelta)
            )
        }
        is GroupLayer -> layer.copy(
            startTimeMs = clampedStart,
            durationMs = newDuration,
            transform = updatedTransform,
            effects = updatedEffects
        )
    }

    return RetimeResult(updatedLayer, clampedToSourceLimit)
}

fun Layer.withId(newId: String): Layer = when (this) {
    is MediaLayer -> copy(id = newId)
    is ShapeLayer -> copy(id = newId)
    is TextLayer -> copy(id = newId)
    is AudioLayer -> copy(id = newId)
    is MidiNoteLayer -> copy(id = newId, notes = notes.map { it.copy(id = "${it.id}_s") })
    is Model3DLayer -> copy(id = newId)
    is GroupLayer -> copy(id = newId)
}

fun cloneLayerTreeWithNewIds(layer: Layer, suffix: String = "", idProvider: () -> String): Layer {
    val newId = idProvider()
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
            children = layer.children.map { cloneLayerTreeWithNewIds(it, "", idProvider) }
        )
    }
}

/**
 * Splits [layer] cleanly at [splitTimeMs], returning [SplitResult] (either half may be null only for empty GroupLayer halves).
 * Returns null if [splitTimeMs] violates [RetimeContext.minLayerDurationMs] from either edge.
 */
fun splitLayerAt(
    layer: Layer,
    splitTimeMs: Long,
    ctx: RetimeContext,
    idProvider: () -> String
): SplitResult? {
    val oldStart = layer.startTimeMs
    val oldEnd = oldStart + layer.durationMs
    val minLen = ctx.minLayerDurationMs
    if (splitTimeMs < oldStart + minLen || splitTimeMs > oldEnd - minLen) return null

    if (layer is GroupLayer) {
        val firstShell = retimeLayer(layer.copy(children = emptyList()), oldStart, splitTimeMs, ctx)?.layer as? GroupLayer
        val secondShell = (retimeLayer(layer.copy(children = emptyList()), splitTimeMs, oldEnd, ctx)?.layer as? GroupLayer)
            ?.copy(id = idProvider())

        val firstChildren = mutableListOf<Layer>()
        val secondChildren = mutableListOf<Layer>()

        for (child in layer.children) {
            val cStart = child.startTimeMs
            val cEnd = cStart + child.durationMs
            when {
                cEnd <= splitTimeMs -> {
                    firstChildren.add(child)
                }
                cStart >= splitTimeMs -> {
                    secondChildren.add(cloneLayerTreeWithNewIds(child, "", idProvider))
                }
                else -> {
                    // Straddling child
                    if (splitTimeMs >= cStart + minLen && cEnd >= splitTimeMs + minLen) {
                        val childSplit = splitLayerAt(child, splitTimeMs, ctx, idProvider)
                        if (childSplit != null) {
                            childSplit.firstHalf?.let { firstChildren.add(it) }
                            childSplit.secondHalf?.let { secondChildren.add(it) }
                        }
                    } else if (cEnd - splitTimeMs >= minLen) {
                        // Negligible head before split; move/retime into second half with new ID
                        val trimmed = retimeLayer(child, splitTimeMs, cEnd, ctx)?.layer ?: child
                        secondChildren.add(cloneLayerTreeWithNewIds(trimmed, "", idProvider))
                    } else if (splitTimeMs - cStart >= minLen) {
                        // Negligible tail after split; trim to split in first half
                        val trimmed = retimeLayer(child, cStart, splitTimeMs, ctx)?.layer ?: child
                        firstChildren.add(trimmed)
                    }
                }
            }
        }

        val firstGroup = if (firstShell != null && firstChildren.isNotEmpty()) {
            firstShell.copy(children = firstChildren)
        } else null
        val secondGroup = if (secondShell != null && secondChildren.isNotEmpty()) {
            secondShell.copy(children = secondChildren)
        } else null

        if (firstGroup == null && secondGroup == null) return null
        return SplitResult(firstGroup, secondGroup)
    }

    val firstBase = retimeLayer(layer, oldStart, splitTimeMs, ctx)?.layer ?: return null
    val firstHalf: Layer = if (firstBase is MidiNoteLayer && !firstBase.loopEnabled) {
        val safeBpm = ctx.bpm.coerceIn(20f, 350f)
        val firstDur = splitTimeMs - oldStart
        val splitBeat = (firstDur / 60000.0 * safeBpm).toFloat()
        val firstNotes = firstBase.notes.mapNotNull { n ->
            if (n.startBeat < splitBeat) {
                val clippedDur = n.durationBeats.coerceAtMost((splitBeat - n.startBeat).coerceAtLeast(0.05f))
                n.copy(durationBeats = clippedDur)
            } else null
        }
        firstBase.copy(notes = firstNotes)
    } else {
        firstBase
    }

    val secondBase = retimeLayer(layer, splitTimeMs, oldEnd, ctx)?.layer ?: return null
    val secondHalf = secondBase.withId(idProvider())
    return SplitResult(firstHalf, secondHalf)
}
