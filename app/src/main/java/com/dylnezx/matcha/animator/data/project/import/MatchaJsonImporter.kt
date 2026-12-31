package com.dylnezx.matcha.animator.data.project.import

import android.util.Log
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import java.nio.charset.StandardCharsets

class MatchaJsonImporter : ProjectImporter {

    override val name: String = "Matcha Project (.mcha)"
    override val supportedExtensions: List<String> = listOf("mcha", "matcha", "json")

    override fun canImport(fileName: String, header: ByteArray): Boolean {
        if (com.dylnezx.matcha.animator.data.project.MchaProjectArchive.isZipArchive(header)) {
            return false
        }
        val hasExt = supportedExtensions.any { fileName.endsWith(".$it", ignoreCase = true) }
        val headerStr = String(header.take(minOf(header.size, 512)).toByteArray(), StandardCharsets.UTF_8).trimStart()
        val looksLikeJson = headerStr.startsWith("{") && (headerStr.contains("\"scenes\"") || headerStr.contains("\"lastEdited\"") || headerStr.contains("\"layers\"") || headerStr.contains("\"fps\""))
        return hasExt || looksLikeJson
    }

    override fun import(bytes: ByteArray, options: ImportOptions): ImportResult {
        try {
            val jsonString = String(bytes, StandardCharsets.UTF_8)
            val project = ProjectSerializer.deserializeProject(
                jsonString,
                fallbackId = "project_${System.currentTimeMillis()}",
                fallbackName = options.fallbackName,
                fallbackW = options.defaultWidth,
                fallbackH = options.defaultHeight,
                fallbackFps = options.defaultFps
            )

            val importedItems = mutableListOf<String>()
            val missingMedia = mutableListOf<MissingMedia>()

            project.scenes.forEach { scene ->
                scene.layers.forEach { layer ->
                    importedItems.add("Layer '${layer.name}' (${layer::class.simpleName})")
                    if (layer is MediaLayer) {
                        if (layer.originalPath != null && (layer.uri.isBlank() || layer.uri.startsWith("missing_"))) {
                            missingMedia.add(MissingMedia(layer.originalPath, layer.id, layer.name, isAudio = false))
                        }
                    } else if (layer is AudioLayer) {
                        if (layer.originalPath != null && (layer.uri.isBlank() || layer.uri.startsWith("missing_"))) {
                            missingMedia.add(MissingMedia(layer.originalPath, layer.id, layer.name, isAudio = true))
                        }
                    }
                }
            }

            val technicalDetails = buildString {
                appendLine("Format: Matcha Native JSON (.mcha)")
                appendLine("Project ID: ${project.id}")
                appendLine("Project Name: ${project.name}")
                appendLine("Resolution: ${project.width}x${project.height} @ ${project.fps} fps")
                appendLine("Scenes: ${project.scenes.size}")
                val totalLayers = project.scenes.sumOf { it.layers.size }
                appendLine("Total Layers: $totalLayers")
            }

            val report = ImportReport(
                formatName = name,
                fileName = options.fallbackName,
                importedItems = importedItems,
                missingMedia = missingMedia,
                technicalDetails = technicalDetails
            )

            return ImportResult(project, report)
        } catch (e: Exception) {
            Log.e("MatchaJsonImporter", "Failed to parse Matcha JSON project: ${e.localizedMessage}", e)
            throw IllegalArgumentException("Could not import Matcha project: ${e.localizedMessage}", e)
        }
    }
}
