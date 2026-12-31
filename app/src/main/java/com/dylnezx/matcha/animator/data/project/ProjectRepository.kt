package com.dylnezx.matcha.animator.data.project

import com.dylnezx.matcha.animator.data.db.ProjectDao
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.UUID

const val DEFAULT_PROJECT_NAME = "Untitled Project"

private val TRAILING_DUPLICATE_INDEX_REGEX = Regex("""^(.*?)\s+\((\d+)\)$""")

/**
 * Ensures [desiredName] does not collide with [existingNames] (case-insensitive, trimmed).
 * When a collision occurs, appends an increasing " (1)", " (2)", ... suffix.
 * If [desiredName] already ends with " (N)" and collides, increments from its base name
 * instead of stacking suffixes like "Name (1) (1)".
 */
fun resolveUniqueProjectName(
    desiredName: String,
    existingNames: Collection<String>,
    fallbackName: String = DEFAULT_PROJECT_NAME
): String {
    val trimmed = desiredName.trim().ifBlank { fallbackName }
    val existingNormalized = existingNames.map { it.trim().lowercase() }.toSet()
    if (trimmed.lowercase() !in existingNormalized) {
        return trimmed
    }
    val match = TRAILING_DUPLICATE_INDEX_REGEX.matchEntire(trimmed)
    val base = match?.groupValues?.get(1)?.trim()?.ifBlank { fallbackName } ?: trimmed
    var index = 1
    while (true) {
        val candidate = "$base ($index)"
        if (candidate.lowercase() !in existingNormalized) {
            return candidate
        }
        index++
    }
}

class ProjectRepository(
    private val dao: ProjectDao,
    private val storage: ProjectStorageManager? = null
) {
    fun getAllProjectsFlow(): Flow<List<ProjectEntity>> = dao.getAllProjectsFlow()

    fun getProjectsDirectoryPath(): String? = storage?.getProjectsDir()?.absolutePath

    suspend fun getProjectById(id: String): ProjectEntity? = withContext(Dispatchers.IO) {
        dao.getProjectById(id)
    }

    suspend fun insertProject(project: ProjectEntity) = withContext(Dispatchers.IO) {
        dao.insertProject(project)
        storage?.writeProject(project)
    }

    suspend fun deleteProject(id: String) = withContext(Dispatchers.IO) {
        dao.deleteProjectById(id)
        storage?.deleteProject(id)
    }

    /**
     * Ensures Room and `MatchaEditor/.Projects/` are in sync on startup:
     * - Mirrors any existing DB project missing on disk into `.Projects/`
     * - Indexes any `.mcha` file placed externally into `.Projects/` into Room
     */
    suspend fun syncWithStorage() = withContext(Dispatchers.IO) {
        val mgr = storage ?: return@withContext
        val existing = dao.getAllProjectsFlow().first()
        val existingIds = existing.map { it.id }.toMutableSet()

        val diskFiles = mgr.listProjectFiles()
        val diskIds = diskFiles.mapNotNull { mgr.extractProjectIdFromFileName(it.name) }.toSet()

        // Mirror existing DB projects missing from .Projects/
        existing.forEach { entity ->
            val safeId = entity.id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "unknown" }
            if (safeId !in diskIds) {
                mgr.writeProject(entity)
            }
        }

        // Import any new .mcha files added externally to .Projects/
        diskFiles.forEach { file ->
            val encodedId = mgr.extractProjectIdFromFileName(file.name)
            if (encodedId != null && existingIds.any { it.replace(Regex("[^A-Za-z0-9_-]"), "_") == encodedId }) {
                return@forEach
            }
            val loaded = mgr.readProjectFile(file) ?: return@forEach
            if (loaded.id !in existingIds) {
                dao.insertProject(loaded)
                existingIds.add(loaded.id)
            }
        }
    }

    suspend fun resolveUniqueName(
        desiredName: String,
        excludeProjectId: String? = null,
        fallbackName: String = DEFAULT_PROJECT_NAME
    ): String = withContext(Dispatchers.IO) {
        val existingNames = dao.getAllProjectsFlow()
            .first()
            .asSequence()
            .filter { excludeProjectId == null || it.id != excludeProjectId }
            .map { it.name }
            .toList()
        resolveUniqueProjectName(desiredName, existingNames, fallbackName)
    }

    suspend fun duplicateProject(source: ProjectEntity): ProjectEntity = withContext(Dispatchers.IO) {
        val newId = "project_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val copyName = resolveUniqueName("${source.name} Copy")
        val deserialized = ProjectSerializer.deserializeProject(
            source.serializedData,
            source.id,
            source.name,
            source.width,
            source.height,
            source.fps
        )
        val copyProject = deserialized.copy(
            id = newId,
            name = copyName,
            lastEdited = now
        )
        val newSerialized = ProjectSerializer.serializeProject(copyProject)

        val copy = source.copy(
            id = newId,
            name = copyName,
            lastEdited = now,
            serializedData = newSerialized
        )
        dao.insertProject(copy)
        storage?.writeProject(copy)
        copy
    }

    suspend fun importProjectFromJson(jsonContent: String): ProjectEntity = withContext(Dispatchers.IO) {
        val newId = "project_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val parsed = ProjectSerializer.deserializeProject(
            jsonContent,
            fallbackId = newId,
            fallbackName = "Imported Project",
            fallbackW = 1080,
            fallbackH = 1920,
            fallbackFps = 30
        )
        val rawName = if (parsed.name.isNotBlank()) parsed.name else "Imported Project"
        val projectName = resolveUniqueName(rawName, fallbackName = "Imported Project")
        val importedProject = parsed.copy(
            id = newId,
            name = projectName,
            lastEdited = now
        )
        val newSerialized = ProjectSerializer.serializeProject(importedProject)
        val entity = ProjectEntity(
            id = newId,
            name = projectName,
            lastEdited = now,
            width = importedProject.width,
            height = importedProject.height,
            fps = importedProject.fps,
            serializedData = newSerialized
        )
        dao.insertProject(entity)
        storage?.writeProject(entity)
        entity
    }

    suspend fun insertImportedProject(project: com.dylnezx.matcha.animator.data.model.Project): ProjectEntity = withContext(Dispatchers.IO) {
        val newId = "project_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val rawName = if (project.name.isNotBlank()) project.name else "Imported Project"
        val uniqueName = resolveUniqueName(rawName, fallbackName = "Imported Project")
        val importedProject = project.copy(
            id = newId,
            name = uniqueName,
            lastEdited = now
        )
        val serialized = ProjectSerializer.serializeProject(importedProject)
        val entity = ProjectEntity(
            id = newId,
            name = importedProject.name,
            lastEdited = now,
            width = importedProject.width,
            height = importedProject.height,
            fps = importedProject.fps,
            serializedData = serialized
        )
        dao.insertProject(entity)
        storage?.writeProject(entity)
        entity
    }

    suspend fun updateProjectLayers(
        entity: ProjectEntity,
        updatedLayers: List<com.dylnezx.matcha.animator.data.model.Layer>
    ): ProjectEntity = withContext(Dispatchers.IO) {
        val project = ProjectSerializer.deserializeProject(
            entity.serializedData,
            fallbackId = entity.id,
            fallbackName = entity.name,
            fallbackW = entity.width,
            fallbackH = entity.height,
            fallbackFps = entity.fps
        )
        val activeScene = project.scenes.firstOrNull() ?: com.dylnezx.matcha.animator.data.model.Scene("main_scene", 5000L, emptyList())
        val updatedDuration = com.dylnezx.matcha.animator.data.model.computeSceneDurationMs(updatedLayers)
        val updatedScene = activeScene.copy(durationMs = updatedDuration, layers = updatedLayers)
        val updatedProject = project.copy(
            scenes = listOf(updatedScene),
            lastEdited = System.currentTimeMillis()
        )
        val serialized = ProjectSerializer.serializeProject(updatedProject)
        val updatedEntity = entity.copy(
            lastEdited = updatedProject.lastEdited,
            serializedData = serialized
        )
        dao.insertProject(updatedEntity)
        storage?.writeProject(updatedEntity)
        updatedEntity
    }

    suspend fun renameProject(id: String, newName: String): ProjectEntity? = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return@withContext null
        val entity = dao.getProjectById(id) ?: return@withContext null
        val project = ProjectSerializer.deserializeProject(
            entity.serializedData,
            fallbackId = entity.id,
            fallbackName = entity.name,
            fallbackW = entity.width,
            fallbackH = entity.height,
            fallbackFps = entity.fps
        )
        val resolvedName = resolveUniqueName(trimmed, excludeProjectId = id)
        val now = System.currentTimeMillis()
        val updatedProject = project.copy(
            name = resolvedName,
            lastEdited = now
        )
        val newSerialized = ProjectSerializer.serializeProject(updatedProject)
        val updatedEntity = entity.copy(
            name = resolvedName,
            lastEdited = now,
            serializedData = newSerialized
        )
        dao.insertProject(updatedEntity)
        storage?.writeProject(updatedEntity)
        updatedEntity
    }
}

