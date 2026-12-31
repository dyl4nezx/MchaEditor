package com.dylnezx.matcha.animator.data.project.import

import com.dylnezx.matcha.animator.data.model.Project

interface ProjectImporter {
    val name: String
    val supportedExtensions: List<String>
    fun canImport(fileName: String, header: ByteArray): Boolean
    fun import(bytes: ByteArray, options: ImportOptions): ImportResult
}

data class ImportOptions(
    val fallbackName: String = "Imported Project",
    val defaultWidth: Int = 1920,
    val defaultHeight: Int = 1080,
    val defaultFps: Int = 30
)

data class ImportResult(
    val project: Project,
    val report: ImportReport
)

data class ImportReport(
    val formatName: String,
    val fileName: String,
    val importedItems: List<String> = emptyList(),
    val approximatedItems: List<String> = emptyList(),
    val skippedItems: List<SkippedItem> = emptyList(),
    val missingMedia: List<MissingMedia> = emptyList(),
    val warnings: List<String> = emptyList(),
    val technicalDetails: String = ""
) {
    val totalImportedCount: Int get() = importedItems.size
    val totalApproximatedCount: Int get() = approximatedItems.size
    val totalSkippedCount: Int get() = skippedItems.size
    val totalMissingMediaCount: Int get() = missingMedia.size
}

data class SkippedItem(
    val item: String,
    val reason: String
)

data class MissingMedia(
    val originalPath: String,
    val layerId: String,
    val layerName: String,
    val isAudio: Boolean
)
