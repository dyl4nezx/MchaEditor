package com.dylnezx.matcha.animator.data.project

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import com.dylnezx.matcha.animator.BuildConfig
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.project.import.ImportOptions
import com.dylnezx.matcha.animator.data.project.import.ImportReport
import com.dylnezx.matcha.animator.data.project.import.ImportResult
import com.dylnezx.matcha.animator.data.project.import.MissingMedia
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Self-contained `.mcha` ZIP archive format that packs `project.json`, `manifest.json`,
 * and every referenced media file inside `media/`.
 *
 * Legacy plain-JSON `.mcha` files continue to be supported on import via `MatchaJsonImporter`.
 */
object MchaProjectArchive {

    private const val TAG = "MchaProjectArchive"
    const val ARCHIVE_FORMAT_VERSION = 1
    const val PROJECT_ENTRY_NAME = "project.json"
    const val MANIFEST_ENTRY_NAME = "manifest.json"
    const val MEDIA_DIR_PREFIX = "media/"
    const val ARCHIVE_URI_PREFIX = "mcha_media://"

    private const val COPY_BUFFER_SIZE = 64 * 1024
    private const val MAX_JSON_ENTRY_BYTES = 64 * 1024 * 1024

    private val PRECOMPRESSED_EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp",
        "jpg", "jpeg", "png", "webp", "gif", "heic", "heif",
        "mp3", "m4a", "aac", "ogg", "opus", "flac", "zip", "gz"
    )

    data class PackResult(
        val packedMediaCount: Int,
        val missingMediaUris: List<String>
    )

    private data class PlannedMediaEntry(
        val originalUri: String,
        val archivePath: String,
        val archiveUri: String,
        val displayName: String,
        val extension: String,
        val sizeBytes: Long
    )

    /** Returns true when [header] begins with a standard ZIP signature (`PK\x03\x04` or `PK\x05\x06`). */
    fun isZipArchive(header: ByteArray): Boolean {
        if (header.size < 4) return false
        return header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            ((header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                (header[2] == 0x05.toByte() && header[3] == 0x06.toByte()))
    }

    /** Packs [project] and all accessible referenced media files into a `.mcha` ZIP written to [outputStream]. */
    fun packToOutputStream(
        context: Context,
        project: Project,
        outputStream: OutputStream,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): PackResult {
        val uniqueUris = collectMediaUris(project)
        val uriToEntry = LinkedHashMap<String, PlannedMediaEntry>()
        val usedFileNames = HashSet<String>()
        val missingUris = ArrayList<String>()
        val openableUris = ArrayList<String>()

        onProgress(0.05f)

        // Probe and plan every unique media URI first so project.json can rewrite them before streaming.
        for (rawUri in uniqueUris) {
            if (isCancelled()) throw CancellationException("Export cancelled")
            val probeStream = openMediaInputStream(context, rawUri)
            if (probeStream == null) {
                missingUris.add(rawUri)
                Log.w(TAG, "Skipping unreadable media URI while packing .mcha: $rawUri")
                continue
            }
            try {
                probeStream.close()
            } catch (_: Exception) {
            }

            val displayName = resolveDisplayName(context, rawUri)
            val ext = resolveExtension(context, rawUri, displayName)
            val entryFileName = buildUniqueEntryName(displayName, ext, usedFileNames)
            val archivePath = "$MEDIA_DIR_PREFIX$entryFileName"
            val archiveUri = "$ARCHIVE_URI_PREFIX$archivePath"
            uriToEntry[rawUri] = PlannedMediaEntry(
                originalUri = rawUri,
                archivePath = archivePath,
                archiveUri = archiveUri,
                displayName = displayName,
                extension = ext,
                sizeBytes = -1L
            )
            openableUris.add(rawUri)
        }

        // Write media entries and track actual byte counts (falling back gracefully if a stream fails mid-copy).
        val writtenEntries = ArrayList<PlannedMediaEntry>(openableUris.size)
        val successfulRewrites = LinkedHashMap<String, String>()

        val bufferedOut = BufferedOutputStream(outputStream, COPY_BUFFER_SIZE)
        ZipOutputStream(bufferedOut).use { zos ->
            val buffer = ByteArray(COPY_BUFFER_SIZE)

            // Stream media files first? Actually write media entries before project.json so we can skip any
            // entry that fails to open/read on the second pass while keeping project.json completely accurate.
            openableUris.forEachIndexed { index, rawUri ->
                if (isCancelled()) throw CancellationException("Export cancelled")
                val planned = uriToEntry[rawUri] ?: return@forEachIndexed
                val stream = openMediaInputStream(context, rawUri)
                if (stream == null) {
                    missingUris.add(rawUri)
                    Log.w(TAG, "Media URI disappeared before packing: $rawUri")
                    return@forEachIndexed
                }

                try {
                    val level = if (planned.extension.lowercase(Locale.ROOT) in PRECOMPRESSED_EXTENSIONS) {
                        Deflater.NO_COMPRESSION
                    } else {
                        Deflater.DEFAULT_COMPRESSION
                    }
                    zos.setLevel(level)
                    zos.putNextEntry(ZipEntry(planned.archivePath))
                    var copied = 0L
                    stream.use { input ->
                        while (true) {
                            if (isCancelled()) throw CancellationException("Export cancelled")
                            val read = input.read(buffer)
                            if (read <= 0) break
                            zos.write(buffer, 0, read)
                            copied += read
                        }
                    }
                    zos.closeEntry()
                    writtenEntries.add(planned.copy(sizeBytes = copied))
                    successfulRewrites[rawUri] = planned.archiveUri
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    try {
                        zos.closeEntry()
                    } catch (_: Exception) {
                    }
                    missingUris.add(rawUri)
                    Log.w(TAG, "Failed to pack media URI '$rawUri': ${e.localizedMessage}")
                }

                val mediaFraction = (index + 1).toFloat() / openableUris.size.coerceAtLeast(1)
                onProgress(0.10f + 0.78f * mediaFraction)
            }

            if (isCancelled()) throw CancellationException("Export cancelled")

            val rewrittenProject = rewriteProjectUris(project) { uri ->
                successfulRewrites[uri] ?: uri
            }
            val projectJsonBytes = ProjectSerializer.serializeProject(rewrittenProject)
                .toByteArray(StandardCharsets.UTF_8)

            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            zos.putNextEntry(ZipEntry(PROJECT_ENTRY_NAME))
            zos.write(projectJsonBytes)
            zos.closeEntry()
            onProgress(0.94f)

            val manifestJsonBytes = buildManifestJson(project, writtenEntries, missingUris)
                .toByteArray(StandardCharsets.UTF_8)
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY_NAME))
            zos.write(manifestJsonBytes)
            zos.closeEntry()

            zos.finish()
        }
        onProgress(1.0f)
        return PackResult(
            packedMediaCount = writtenEntries.size,
            missingMediaUris = missingUris
        )
    }

    /**
     * Unpacks a `.mcha` ZIP archive from [inputStream], extracting all embedded media files into
     * [mediaOutputDir] and rewriting archive URIs to local `file://` URIs.
     */
    fun unpackFromStream(
        inputStream: InputStream,
        mediaOutputDir: File,
        options: ImportOptions
    ): ImportResult {
        if (!mediaOutputDir.exists() && !mediaOutputDir.mkdirs()) {
            throw IllegalStateException("Could not create directory for imported media: ${mediaOutputDir.absolutePath}")
        }
        val mediaRootCanonical = mediaOutputDir.canonicalPath

        var projectJsonString: String? = null
        var manifestJsonString: String? = null
        val extractedByArchivePath = LinkedHashMap<String, File>()
        val originalNameByArchivePath = HashMap<String, String>()
        val buffer = ByteArray(COPY_BUFFER_SIZE)

        ZipInputStream(BufferedInputStream(inputStream, COPY_BUFFER_SIZE)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                val entryName = entry.name.replace('\\', '/').trimStart('/')
                if (entryName.isBlank() || entryName.contains("..")) {
                    zis.closeEntry()
                    continue
                }

                when {
                    entryName == PROJECT_ENTRY_NAME -> {
                        projectJsonString = readEntryStringBounded(zis, MAX_JSON_ENTRY_BYTES)
                    }
                    entryName == MANIFEST_ENTRY_NAME -> {
                        manifestJsonString = readEntryStringBounded(zis, MAX_JSON_ENTRY_BYTES)
                    }
                    entryName.startsWith(MEDIA_DIR_PREFIX) -> {
                        val relName = entryName.removePrefix(MEDIA_DIR_PREFIX)
                        val safeName = sanitizeEntryFileName(relName)
                        if (safeName.isNotBlank()) {
                            val outFile = File(mediaOutputDir, safeName)
                            if (!outFile.canonicalPath.startsWith(mediaRootCanonical + File.separator)) {
                                throw SecurityException("Blocked unsafe archive entry path: $entryName")
                            }
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val read = zis.read(buffer)
                                    if (read <= 0) break
                                    fos.write(buffer, 0, read)
                                }
                                fos.flush()
                            }
                            extractedByArchivePath[entryName] = outFile
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        val rawProjectJson = projectJsonString
            ?: throw IllegalArgumentException("Invalid .mcha archive: missing $PROJECT_ENTRY_NAME")

        manifestJsonString?.let { manifestStr ->
            try {
                val manifest = JSONObject(manifestStr)
                val arr = manifest.optJSONArray("media")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val path = item.optString("archivePath")
                        val display = item.optString("displayName")
                        if (path.isNotBlank() && display.isNotBlank()) {
                            originalNameByArchivePath[path] = display
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Ignoring malformed manifest.json in .mcha archive: ${e.localizedMessage}")
            }
        }

        val parsed = ProjectSerializer.deserializeProject(
            rawProjectJson,
            fallbackId = "project_${System.currentTimeMillis()}",
            fallbackName = options.fallbackName,
            fallbackW = options.defaultWidth,
            fallbackH = options.defaultHeight,
            fallbackFps = options.defaultFps
        )

        val missingMedia = mutableListOf<MissingMedia>()
        val importedItems = mutableListOf<String>()

        fun resolveImportedUri(rawUri: String, layer: Layer, isAudio: Boolean): String {
            if (!rawUri.startsWith(ARCHIVE_URI_PREFIX)) return rawUri
            val archivePath = rawUri.removePrefix(ARCHIVE_URI_PREFIX).replace('\\', '/')
            val extracted = extractedByArchivePath[archivePath]
            if (extracted != null && extracted.exists()) {
                return Uri.fromFile(extracted).toString()
            }
            val missingName = originalNameByArchivePath[archivePath] ?: archivePath.substringAfterLast('/')
            missingMedia.add(MissingMedia(missingName, layer.id, layer.name, isAudio = isAudio))
            return "missing_${sanitizeEntryFileName(missingName)}"
        }

        val rewrittenProject = rewriteProjectLayers(parsed) { layer ->
            importedItems.add("Layer '${layer.name}' (${layer::class.simpleName})")
            when (layer) {
                is MediaLayer -> {
                    val newUri = resolveImportedUri(layer.uri, layer, isAudio = false)
                    val fallbackOrig = layer.originalPath
                        ?: originalNameByArchivePath[layer.uri.removePrefix(ARCHIVE_URI_PREFIX)]
                    if (newUri == layer.uri && fallbackOrig == layer.originalPath) {
                        layer
                    } else {
                        layer.copy(uri = newUri, originalPath = fallbackOrig)
                    }
                }
                is AudioLayer -> {
                    val newUri = resolveImportedUri(layer.uri, layer, isAudio = true)
                    val fallbackOrig = layer.originalPath
                        ?: originalNameByArchivePath[layer.uri.removePrefix(ARCHIVE_URI_PREFIX)]
                    if (newUri == layer.uri && fallbackOrig == layer.originalPath) {
                        layer
                    } else {
                        layer.copy(uri = newUri, originalPath = fallbackOrig)
                    }
                }
                is MidiNoteLayer -> {
                    val newSampleUri = resolveImportedUri(layer.sampleUri, layer, isAudio = true)
                    val newSfUri = resolveImportedUri(layer.soundFontUri, layer, isAudio = true)
                    if (newSampleUri == layer.sampleUri && newSfUri == layer.soundFontUri) {
                        layer
                    } else {
                        layer.copy(sampleUri = newSampleUri, soundFontUri = newSfUri)
                    }
                }
                is Model3DLayer -> {
                    val newObjUri = resolveImportedUri(layer.objUri, layer, isAudio = false)
                    val newTexUri = layer.textureUri?.let { resolveImportedUri(it, layer, isAudio = false) }
                    val newPartTextures = if (layer.partTextures.isEmpty()) {
                        layer.partTextures
                    } else {
                        layer.partTextures.mapValues { (_, texUri) ->
                            resolveImportedUri(texUri, layer, isAudio = false)
                        }
                    }
                    if (newObjUri == layer.objUri && newTexUri == layer.textureUri && newPartTextures == layer.partTextures) {
                        layer
                    } else {
                        layer.copy(objUri = newObjUri, textureUri = newTexUri, partTextures = newPartTextures)
                    }
                }
                else -> layer
            }
        }

        // Also flag any pre-existing missing media entries so Relink Media picks them up.
        rewrittenProject.scenes.forEach { scene ->
            collectLayersRecursively(scene.layers).forEach { layer ->
                when (layer) {
                    is MediaLayer -> {
                        if (layer.originalPath != null &&
                            (layer.uri.isBlank() || layer.uri.startsWith("missing_")) &&
                            missingMedia.none { it.layerId == layer.id && !it.isAudio }
                        ) {
                            missingMedia.add(MissingMedia(layer.originalPath, layer.id, layer.name, isAudio = false))
                        }
                    }
                    is AudioLayer -> {
                        if (layer.originalPath != null &&
                            (layer.uri.isBlank() || layer.uri.startsWith("missing_")) &&
                            missingMedia.none { it.layerId == layer.id && it.isAudio }
                        ) {
                            missingMedia.add(MissingMedia(layer.originalPath, layer.id, layer.name, isAudio = true))
                        }
                    }
                    else -> {}
                }
            }
        }

        val warnings = mutableListOf<String>()
        if (extractedByArchivePath.isNotEmpty()) {
            warnings.add("Extracted ${extractedByArchivePath.size} bundled media file(s).")
        }

        val technicalDetails = buildString {
            appendLine("Format: Matcha Packed Project Archive (.mcha)")
            appendLine("Project ID: ${rewrittenProject.id}")
            appendLine("Project Name: ${rewrittenProject.name}")
            appendLine("Resolution: ${rewrittenProject.width}x${rewrittenProject.height} @ ${rewrittenProject.fps} fps")
            appendLine("Scenes: ${rewrittenProject.scenes.size}")
            appendLine("Total Layers: ${rewrittenProject.scenes.sumOf { collectLayersRecursively(it.layers).size }}")
            appendLine("Bundled Media Files: ${extractedByArchivePath.size}")
        }

        val report = ImportReport(
            formatName = "Matcha Project Archive (.mcha)",
            fileName = options.fallbackName,
            importedItems = importedItems,
            missingMedia = missingMedia,
            warnings = warnings,
            technicalDetails = technicalDetails
        )
        return ImportResult(rewrittenProject, report)
    }

    /** Creates a unique persistent directory under `filesDir/imported_media/` for an imported `.mcha` archive. */
    fun createImportMediaDir(context: Context): File {
        val base = File(context.filesDir, "imported_media")
        return File(base, "imp_${UUID.randomUUID().toString().replace("-", "").take(12)}")
    }

    /** Collects all unique packable media URIs referenced anywhere in [project]. */
    fun collectMediaUris(project: Project): List<String> {
        val ordered = LinkedHashSet<String>()
        fun addIfPackable(uri: String?) {
            if (isPackableUri(uri)) {
                ordered.add(uri!!)
            }
        }
        project.scenes.forEach { scene ->
            collectLayersRecursively(scene.layers).forEach { layer ->
                when (layer) {
                    is MediaLayer -> addIfPackable(layer.uri)
                    is AudioLayer -> addIfPackable(layer.uri)
                    is MidiNoteLayer -> {
                        addIfPackable(layer.sampleUri)
                        addIfPackable(layer.soundFontUri)
                    }
                    is Model3DLayer -> {
                        addIfPackable(layer.objUri)
                        addIfPackable(layer.textureUri)
                        layer.partTextures.values.forEach { addIfPackable(it) }
                    }
                    else -> {}
                }
            }
        }
        return ordered.toList()
    }

    fun isPackableUri(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        if (uri.startsWith("missing_")) return false
        if (uri.startsWith("built_in://")) return false
        if (uri.startsWith(ARCHIVE_URI_PREFIX)) return false
        return true
    }

    private fun collectLayersRecursively(layers: List<Layer>): List<Layer> {
        val result = ArrayList<Layer>(layers.size)
        for (layer in layers) {
            result.add(layer)
            if (layer is GroupLayer && layer.children.isNotEmpty()) {
                result.addAll(collectLayersRecursively(layer.children))
            }
        }
        return result
    }

    private fun rewriteProjectUris(project: Project, mapper: (String) -> String): Project {
        return rewriteProjectLayers(project) { layer ->
            when (layer) {
                is MediaLayer -> {
                    val mapped = mapper(layer.uri)
                    if (mapped == layer.uri) layer else layer.copy(uri = mapped)
                }
                is AudioLayer -> {
                    val mapped = mapper(layer.uri)
                    if (mapped == layer.uri) layer else layer.copy(uri = mapped)
                }
                is MidiNoteLayer -> {
                    val mappedSample = mapper(layer.sampleUri)
                    val mappedSf = mapper(layer.soundFontUri)
                    if (mappedSample == layer.sampleUri && mappedSf == layer.soundFontUri) {
                        layer
                    } else {
                        layer.copy(sampleUri = mappedSample, soundFontUri = mappedSf)
                    }
                }
                is Model3DLayer -> {
                    val mappedObj = mapper(layer.objUri)
                    val mappedTex = layer.textureUri?.let(mapper)
                    val mappedParts = if (layer.partTextures.isEmpty()) {
                        layer.partTextures
                    } else {
                        layer.partTextures.mapValues { (_, v) -> mapper(v) }
                    }
                    if (mappedObj == layer.objUri && mappedTex == layer.textureUri && mappedParts == layer.partTextures) {
                        layer
                    } else {
                        layer.copy(objUri = mappedObj, textureUri = mappedTex, partTextures = mappedParts)
                    }
                }
                else -> layer
            }
        }
    }

    private fun rewriteProjectLayers(project: Project, transform: (Layer) -> Layer): Project {
        fun mapLayer(layer: Layer): Layer {
            val mappedChildren = if (layer is GroupLayer) {
                layer.copy(children = layer.children.map(::mapLayer))
            } else {
                layer
            }
            return transform(mappedChildren)
        }
        return project.copy(
            scenes = project.scenes.map { scene ->
                Scene(
                    id = scene.id,
                    durationMs = scene.durationMs,
                    layers = scene.layers.map(::mapLayer)
                )
            }
        )
    }

    private fun openMediaInputStream(context: Context, rawUri: String): InputStream? {
        return try {
            val uri = Uri.parse(rawUri)
            when (uri.scheme?.lowercase(Locale.ROOT)) {
                "file" -> {
                    val path = uri.path ?: return null
                    val file = File(path)
                    if (file.isFile && file.canRead()) FileInputStream(file) else null
                }
                null, "" -> {
                    val file = File(rawUri)
                    if (file.isFile && file.canRead()) FileInputStream(file) else null
                }
                else -> context.contentResolver.openInputStream(uri)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot open media stream for '$rawUri': ${e.localizedMessage}")
            null
        }
    }

    private fun resolveDisplayName(context: Context, rawUri: String): String {
        val uri = Uri.parse(rawUri)
        if (uri.scheme.equals("content", ignoreCase = true)) {
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        val last = uri.lastPathSegment ?: rawUri.substringAfterLast('/')
        return last.substringAfterLast('/').ifBlank { "media" }
    }

    private fun resolveExtension(context: Context, rawUri: String, displayName: String): String {
        val fromName = displayName.substringAfterLast('.', missingDelimiterValue = "")
            .lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }
        if (fromName.length in 1..6) return fromName

        val uri = Uri.parse(rawUri)
        val mime = try {
            context.contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
        if (!mime.isNullOrBlank()) {
            val fromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            if (!fromMime.isNullOrBlank()) return fromMime.lowercase(Locale.ROOT)
        }
        return "bin"
    }

    private fun buildUniqueEntryName(
        displayName: String,
        extension: String,
        used: MutableSet<String>
    ): String {
        val rawBase = displayName.substringBeforeLast('.', missingDelimiterValue = displayName)
        val safeBase = sanitizeEntryFileName(rawBase).trim('.').ifBlank { "media" }.take(64)
        val safeExt = extension.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.ifBlank { "bin" }
        var candidate = "$safeBase.$safeExt"
        var index = 2
        while (!used.add(candidate.lowercase(Locale.ROOT))) {
            candidate = "${safeBase}_$index.$safeExt"
            index++
        }
        return candidate
    }

    private fun sanitizeEntryFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        return base.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    private fun readEntryStringBounded(zis: ZipInputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = zis.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("Project JSON inside .mcha archive exceeds $maxBytes bytes")
            }
            out.write(buf, 0, read)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun buildManifestJson(
        project: Project,
        packedEntries: List<PlannedMediaEntry>,
        missingUris: List<String>
    ): String {
        val root = JSONObject()
        root.put("formatVersion", ARCHIVE_FORMAT_VERSION)
        root.put("appVersion", BuildConfig.VERSION_NAME)
        root.put("projectName", project.name)
        root.put("mediaCount", packedEntries.size)
        val mediaArr = JSONArray()
        packedEntries.forEach { entry ->
            mediaArr.put(
                JSONObject()
                    .put("archivePath", entry.archivePath)
                    .put("displayName", entry.displayName)
                    .put("sizeBytes", entry.sizeBytes)
                    .put("extension", entry.extension)
            )
        }
        root.put("media", mediaArr)
        if (missingUris.isNotEmpty()) {
            val missingArr = JSONArray()
            missingUris.forEach { missingArr.put(it) }
            root.put("missingUris", missingArr)
        }
        return root.toString()
    }
}
