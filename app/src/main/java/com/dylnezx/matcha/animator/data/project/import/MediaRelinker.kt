package com.dylnezx.matcha.animator.data.project.import

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.SamplerMode
import com.dylnezx.matcha.animator.engine.audio.SoundFontParser

object MediaRelinker {

    private const val TAG = "MediaRelinker"

    fun isMediaMissing(layer: Layer, context: Context? = null): Boolean {
        when (layer) {
            is MediaLayer -> {
                if (layer.originalPath != null && (layer.uri.isBlank() || layer.uri.startsWith("missing_"))) {
                    return true
                }
                if (layer.uri.isBlank() || layer.uri.startsWith("missing_")) {
                    return true
                }
                if (context != null) {
                    try {
                        val parsed = Uri.parse(layer.uri)
                        context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { } ?: return true
                    } catch (e: Exception) {
                        return true
                    }
                }
                return false
            }
            is AudioLayer -> {
                if (layer.originalPath != null && (layer.uri.isBlank() || layer.uri.startsWith("missing_"))) {
                    return true
                }
                if (layer.uri.isBlank() || layer.uri.startsWith("missing_")) {
                    return true
                }
                if (context != null) {
                    try {
                        val parsed = Uri.parse(layer.uri)
                        context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { } ?: return true
                    } catch (e: Exception) {
                        return true
                    }
                }
                return false
            }
            is Model3DLayer -> {
                if (layer.objUri.startsWith("preset://")) return false
                if (layer.objUri.isBlank() || layer.objUri.startsWith("missing_")) return true
                if (context != null) {
                    try {
                        val parsed = Uri.parse(layer.objUri)
                        context.contentResolver.openInputStream(parsed)?.use { } ?: return true
                    } catch (e: Exception) {
                        return true
                    }
                }
                return false
            }
            is MidiNoteLayer -> {
                val sampleMissing = layer.samplerMode == SamplerMode.AUDIO && layer.sampleUri.isNotBlank() && run {
                    if (layer.sampleUri.startsWith("missing_")) true
                    else if (context != null) {
                        try {
                            context.contentResolver.openAssetFileDescriptor(Uri.parse(layer.sampleUri), "r")?.use { } ?: return@run true
                            false
                        } catch (_: Exception) {
                            true
                        }
                    } else false
                }
                val sfMissing = layer.samplerMode == SamplerMode.SOUNDFONT &&
                    !SoundFontParser.isBuiltIn(layer.soundFontUri) &&
                    run {
                        if (layer.soundFontUri.startsWith("missing_")) true
                        else if (context != null) {
                            try {
                                context.contentResolver.openInputStream(Uri.parse(layer.soundFontUri))?.use { } ?: return@run true
                                false
                            } catch (_: Exception) {
                                true
                            }
                        } else false
                    }
                return sampleMissing || sfMissing
            }
            is GroupLayer -> return layer.children.any { isMediaMissing(it, context) }
            else -> return false
        }
    }

    fun getOriginalFileName(layer: Layer): String {
        val originalPath = when (layer) {
            is MediaLayer -> layer.originalPath
            is AudioLayer -> layer.originalPath
            is MidiNoteLayer -> layer.sampleName.ifBlank { layer.soundFontName }
            is Model3DLayer -> layer.originalPath
            else -> null
        }
        if (!originalPath.isNullOrBlank()) {
            return originalPath.substringAfterLast('\\').substringAfterLast('/')
        }
        return layer.name
    }

    /**
     * Traverses the folder selected by user via OpenDocumentTree, matches filenames case-insensitively,
     * and updates layers with valid Android content URIs.
     */
    fun autoRelinkFolder(context: Context, treeUri: Uri, layers: List<Layer>): Pair<List<Layer>, Int> {
        try {
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to take persistable URI permission for treeUri: ${e.localizedMessage}")
            }

            val fileMap = mutableMapOf<String, Uri>()
            scanFolderDocuments(context, treeUri, fileMap, depth = 0, maxDepth = 2)

            var relinkedCount = 0
            fun relinkList(input: List<Layer>): List<Layer> = input.map { layer ->
                if (layer is GroupLayer) {
                    layer.copy(children = relinkList(layer.children))
                } else if (!isMediaMissing(layer, context)) {
                    layer
                } else {
                    val targetFileName = getOriginalFileName(layer).lowercase().trim()
                    val targetNameWithoutExt = targetFileName.substringBeforeLast('.')

                    val matchedUri = fileMap[targetFileName]
                        ?: fileMap.entries.firstOrNull { it.key.substringBeforeLast('.') == targetNameWithoutExt }?.value

                    if (matchedUri != null) {
                        relinkedCount++
                        when (layer) {
                            is MediaLayer -> layer.copy(uri = matchedUri.toString())
                            is AudioLayer -> layer.copy(uri = matchedUri.toString())
                            is MidiNoteLayer -> if (layer.samplerMode == SamplerMode.AUDIO) layer.copy(sampleUri = matchedUri.toString()) else layer.copy(soundFontUri = matchedUri.toString())
                            is Model3DLayer -> layer.copy(objUri = matchedUri.toString())
                            else -> layer
                        }
                    } else {
                        layer
                    }
                }
            }
            val updatedLayers = relinkList(layers)

            return Pair(updatedLayers, relinkedCount)
        } catch (e: Exception) {
            Log.e(TAG, "Error in autoRelinkFolder", e)
            return Pair(layers, 0)
        }
    }

    private fun scanFolderDocuments(
        context: Context,
        treeUri: Uri,
        outMap: MutableMap<String, Uri>,
        depth: Int,
        maxDepth: Int
    ) {
        if (depth > maxDepth) return

        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)

            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idIdx)
                    val displayName = cursor.getString(nameIdx)
                    val mimeType = cursor.getString(mimeIdx)

                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                        // Scan sub-folders if depth allows
                        if (depth < maxDepth) {
                            scanSubFolder(context, treeUri, docId, outMap, depth + 1, maxDepth)
                        }
                    } else {
                        outMap[displayName.lowercase().trim()] = docUri
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error scanning folder documents", e)
        }
    }

    private fun scanSubFolder(
        context: Context,
        treeUri: Uri,
        folderDocId: String,
        outMap: MutableMap<String, Uri>,
        depth: Int,
        maxDepth: Int
    ) {
        if (depth > maxDepth) return
        try {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, folderDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idIdx)
                    val displayName = cursor.getString(nameIdx)
                    val mimeType = cursor.getString(mimeIdx)
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)

                    if (mimeType != DocumentsContract.Document.MIME_TYPE_DIR) {
                        outMap[displayName.lowercase().trim()] = docUri
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error scanning subfolder documents: $folderDocId", e)
        }
    }
}
