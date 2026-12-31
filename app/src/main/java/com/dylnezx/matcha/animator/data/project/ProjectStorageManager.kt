package com.dylnezx.matcha.animator.data.project

import android.content.Context
import android.os.Environment
import android.util.Log
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.project.import.ImportOptions
import com.dylnezx.matcha.animator.data.project.import.ImporterRegistry
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/**
 * Manages on-device `.mcha` project files under:
 * `storage/emulated/0/MatchaEditor/.Projects/`
 *
 * On Android 11+ (API 30+) where Scoped Storage blocks direct root writes without
 * All Files Access, gracefully falls back to the app's external files directory
 * (`Android/data/<pkg>/files/MatchaEditor/.Projects/`) so saving and loading never fail.
 */
class ProjectStorageManager(
    private val context: Context,
    private val overrideDir: File? = null
) {

    @Volatile
    private var cachedProjectsDir: File? = null

    /** Returns the resolved writable `.Projects` directory, creating it if needed. */
    fun getProjectsDir(): File {
        cachedProjectsDir?.let { cached ->
            if (cached.exists() || cached.mkdirs()) return cached
        }
        val resolved = resolveWritableDir()
        cachedProjectsDir = resolved
        return resolved
    }

    /** True when the resolved directory is the shared root `MatchaEditor/.Projects/` path. */
    fun isUsingPrimarySharedPath(): Boolean {
        if (overrideDir != null) return true
        val primary = primarySharedProjectsDir()
        return getProjectsDir().absolutePath == primary.absolutePath
    }

    /** Writes [entity] atomically as `<safeName>__<safeId>.mcha` inside `.Projects/`. */
    @Synchronized
    fun writeProject(entity: ProjectEntity): File? {
        return try {
            val dir = getProjectsDir()
            if (!dir.exists() && !dir.mkdirs()) {
                Log.w(TAG, "Unable to create projects directory: ${dir.absolutePath}")
                return null
            }

            val safeId = sanitizeId(entity.id)
            val safeName = sanitizeName(entity.name)
            val targetFile = File(dir, "${safeName}__${safeId}.mcha")
            val tempFile = File(dir, ".${safeName}__${safeId}.mcha.tmp")

            FileOutputStream(tempFile).use { fos ->
                fos.write(entity.serializedData.toByteArray(StandardCharsets.UTF_8))
                fos.flush()
            }

            if (targetFile.exists()) {
                targetFile.delete()
            }
            val renamed = tempFile.renameTo(targetFile)
            if (!renamed) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            // Clean up any older filename for the same project ID (e.g. after rename)
            removeMatchingFiles(dir, safeId, excludeFile = targetFile)
            targetFile
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing project '${entity.id}' to .Projects/: ${e.localizedMessage}", e)
            null
        }
    }

    /** Deletes any `.mcha` file belonging to [projectId] from `.Projects/`. */
    @Synchronized
    fun deleteProject(projectId: String) {
        try {
            val dir = getProjectsDir()
            if (!dir.exists()) return
            removeMatchingFiles(dir, sanitizeId(projectId), excludeFile = null)
        } catch (e: Exception) {
            Log.e(TAG, "Failed deleting project '$projectId' from .Projects/: ${e.localizedMessage}", e)
        }
    }

    /** Lists all `.mcha` files currently stored in `.Projects/`. */
    fun listProjectFiles(): List<File> {
        val dir = getProjectsDir()
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".mcha", ignoreCase = true) && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    /**
     * Reads a `.mcha` file (supporting both packed ZIP `.mcha` archives and plain-JSON `.mcha` files)
     * into a [ProjectEntity]. Returns `null` if the file cannot be parsed.
     */
    fun readProjectFile(file: File): ProjectEntity? {
        return try {
            if (!file.isFile || !file.canRead()) return null
            val header = ByteArray(16)
            val readCount = FileInputStream(file).use { it.read(header) }
            if (readCount <= 0) return null
            val actualHeader = if (readCount < header.size) header.copyOf(readCount) else header

            val fallbackName = file.nameWithoutExtension.substringBeforeLast("__").ifBlank { "Untitled Project" }
            val options = ImportOptions(fallbackName = fallbackName)

            val parsedProject = if (MchaProjectArchive.isZipArchive(actualHeader)) {
                val mediaDir = MchaProjectArchive.createImportMediaDir(context)
                try {
                    BufferedInputStream(FileInputStream(file)).use { stream ->
                        MchaProjectArchive.unpackFromStream(stream, mediaDir, options).project
                    }
                } catch (e: Exception) {
                    mediaDir.deleteRecursively()
                    throw e
                }
            } else {
                val bytes = file.readBytes()
                ImporterRegistry.import(file.name, bytes, options).project
            }

            val serialized = ProjectSerializer.serializeProject(parsedProject)
            ProjectEntity(
                id = parsedProject.id,
                name = parsedProject.name,
                lastEdited = parsedProject.lastEdited.takeIf { it > 0L } ?: file.lastModified(),
                width = parsedProject.width,
                height = parsedProject.height,
                fps = parsedProject.fps,
                serializedData = serialized
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading project file '${file.name}': ${e.localizedMessage}")
            null
        }
    }

    /**
     * Extracts the project ID encoded in a managed `<safeName>__<safeId>.mcha` filename,
     * or returns `null` for externally dropped files.
     */
    fun extractProjectIdFromFileName(fileName: String): String? {
        val base = fileName.removeSuffix(".mcha")
        val sepIndex = base.lastIndexOf("__")
        if (sepIndex < 0 || sepIndex + 2 >= base.length) return null
        return base.substring(sepIndex + 2).takeIf { it.isNotBlank() }
    }

    private fun resolveWritableDir(): File {
        overrideDir?.let { dir ->
            if (dir.exists() || dir.mkdirs()) return dir
        }

        val candidates = buildList {
            add(primarySharedProjectsDir())
            context.getExternalFilesDir(null)?.let { ext ->
                add(File(ext, PROJECTS_RELATIVE_PATH))
            }
            add(File(context.filesDir, PROJECTS_RELATIVE_PATH))
        }

        for (candidate in candidates) {
            if (isDirectoryWritable(candidate)) {
                Log.i(TAG, "Using project storage directory: ${candidate.absolutePath}")
                return candidate
            }
        }
        return File(context.filesDir, PROJECTS_RELATIVE_PATH).also { it.mkdirs() }
    }

    private fun primarySharedProjectsDir(): File {
        val root = try {
            Environment.getExternalStorageDirectory()
        } catch (_: Exception) {
            File("/storage/emulated/0")
        }
        return File(root, PROJECTS_RELATIVE_PATH)
    }

    private fun isDirectoryWritable(dir: File): Boolean {
        return try {
            if (!dir.exists() && !dir.mkdirs()) return false
            val probe = File(dir, ".matcha_write_probe")
            probe.writeText("ok")
            val ok = probe.exists()
            probe.delete()
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun removeMatchingFiles(dir: File, safeId: String, excludeFile: File?) {
        val suffix = "__${safeId}.mcha"
        val excludePath = excludeFile?.absolutePath
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(suffix) && file.absolutePath != excludePath) {
                file.delete()
            }
        }
    }

    private fun sanitizeName(name: String): String {
        return name.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '.')
            .ifBlank { "project" }
            .take(48)
    }

    private fun sanitizeId(id: String): String {
        return id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "unknown" }
    }

    companion object {
        private const val TAG = "ProjectStorageManager"
        const val PROJECTS_RELATIVE_PATH = "MatchaEditor/.Projects"
        const val DISPLAY_PROJECTS_PATH = "storage/emulated/0/MatchaEditor/.Projects/"
    }
}
