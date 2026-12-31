package com.dylnezx.matcha.animator.data.project.import

import android.util.Log

object ImporterRegistry {

    private const val TAG = "ImporterRegistry"

    private val registeredImporters = mutableListOf<ProjectImporter>(
        MatchaJsonImporter()
    )

    fun registerImporter(importer: ProjectImporter) {
        if (!registeredImporters.contains(importer)) {
            registeredImporters.add(0, importer) // Give priority to newly registered importers
        }
    }

    fun getImporter(fileName: String, bytes: ByteArray): ProjectImporter? {
        val header = bytes.copyOf(minOf(bytes.size, 2048))
        return registeredImporters.firstOrNull { it.canImport(fileName, header) }
    }

    fun import(fileName: String, bytes: ByteArray, options: ImportOptions = ImportOptions()): ImportResult {
        val importer = getImporter(fileName, bytes)
        if (importer != null) {
            Log.d(TAG, "Selected importer: ${importer.name} for file '$fileName'")
            return importer.import(bytes, options)
        }

        throw IllegalArgumentException(
            "Unsupported file format for '$fileName'. Please select a Matcha project file (.mcha or .json)."
        )
    }
}
