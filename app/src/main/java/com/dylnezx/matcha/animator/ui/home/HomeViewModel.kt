package com.dylnezx.matcha.animator.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeViewModel(private val repository: ProjectRepository) : ViewModel() {
    val projects: StateFlow<List<ProjectEntity>> = repository.getAllProjectsFlow()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun duplicateProject(project: ProjectEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.duplicateProject(project)
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteProject(projectId)
        }
    }

    fun renameProject(projectId: String, newName: String, onComplete: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.renameProject(projectId, newName)
            withContext(Dispatchers.Main) {
                onComplete()
            }
        }
    }

    fun importProject(jsonContent: String, onSuccess: (ProjectEntity) -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val imported = repository.importProjectFromJson(jsonContent)
                withContext(Dispatchers.Main) {
                    onSuccess(imported)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onError(e.localizedMessage ?: "Failed to parse project file")
                }
            }
        }
    }

    fun importProjectBytes(
        fileName: String,
        bytes: ByteArray,
        onSuccess: (ProjectEntity, com.dylnezx.matcha.animator.data.project.import.ImportReport) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = com.dylnezx.matcha.animator.data.project.import.ImporterRegistry.import(
                    fileName = fileName,
                    bytes = bytes,
                    options = com.dylnezx.matcha.animator.data.project.import.ImportOptions(fallbackName = fileName.substringBeforeLast('.'))
                )
                val imported = repository.insertImportedProject(result.project)
                withContext(Dispatchers.Main) {
                    onSuccess(imported, result.report)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onError(e.localizedMessage ?: "Failed to import project file")
                }
            }
        }
    }

    fun importProjectUri(
        context: android.content.Context,
        uri: android.net.Uri,
        fileName: String,
        onSuccess: (ProjectEntity, com.dylnezx.matcha.animator.data.project.import.ImportReport) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            var createdMediaDir: java.io.File? = null
            try {
                val inputStream = appContext.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Cannot open selected project file")
                val buffered = java.io.BufferedInputStream(inputStream, 64 * 1024)
                val header = ByteArray(16)
                buffered.mark(header.size)
                val headerRead = buffered.read(header)
                buffered.reset()
                if (headerRead <= 0) {
                    buffered.close()
                    throw IllegalArgumentException("Selected project file is empty")
                }
                val actualHeader = if (headerRead < header.size) header.copyOf(headerRead) else header

                val options = com.dylnezx.matcha.animator.data.project.import.ImportOptions(
                    fallbackName = fileName.substringBeforeLast('.')
                )
                val result = buffered.use { stream ->
                    if (com.dylnezx.matcha.animator.data.project.MchaProjectArchive.isZipArchive(actualHeader)) {
                        val mediaDir = com.dylnezx.matcha.animator.data.project.MchaProjectArchive.createImportMediaDir(appContext)
                        createdMediaDir = mediaDir
                        com.dylnezx.matcha.animator.data.project.MchaProjectArchive.unpackFromStream(
                            inputStream = stream,
                            mediaOutputDir = mediaDir,
                            options = options
                        )
                    } else {
                        val bytes = stream.readBytes()
                        com.dylnezx.matcha.animator.data.project.import.ImporterRegistry.import(
                            fileName = fileName,
                            bytes = bytes,
                            options = options
                        )
                    }
                }
                val imported = repository.insertImportedProject(result.project)
                withContext(Dispatchers.Main) {
                    onSuccess(imported, result.report)
                }
            } catch (e: Exception) {
                createdMediaDir?.let { dir ->
                    try {
                        dir.deleteRecursively()
                    } catch (_: Exception) {
                    }
                }
                withContext(Dispatchers.Main) {
                    onError(e.localizedMessage ?: "Failed to import project file")
                }
            }
        }
    }

    fun exportProjectToUri(
        context: android.content.Context,
        entity: ProjectEntity,
        outputUri: android.net.Uri,
        onProgress: (Float) -> Unit = {},
        onComplete: (com.dylnezx.matcha.animator.data.project.MchaProjectArchive.PackResult) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val project = com.dylnezx.matcha.animator.data.project.ProjectSerializer.deserializeProject(
                    entity.serializedData,
                    fallbackId = entity.id,
                    fallbackName = entity.name,
                    fallbackW = entity.width,
                    fallbackH = entity.height,
                    fallbackFps = entity.fps
                )
                val outputStream = appContext.contentResolver.openOutputStream(outputUri)
                    ?: throw IllegalStateException("Cannot open destination file for export")
                val packResult = outputStream.use { out ->
                    com.dylnezx.matcha.animator.data.project.MchaProjectArchive.packToOutputStream(
                        context = appContext,
                        project = project,
                        outputStream = out,
                        onProgress = { p -> onProgress(p) }
                    )
                }
                withContext(Dispatchers.Main) {
                    onComplete(packResult)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onError(e.localizedMessage ?: "Failed to export .mcha project")
                }
            }
        }
    }

    fun updateProjectLayers(
        entity: ProjectEntity,
        updatedLayers: List<com.dylnezx.matcha.animator.data.model.Layer>,
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateProjectLayers(entity, updatedLayers)
            withContext(Dispatchers.Main) {
                onComplete()
            }
        }
    }

    companion object {
        fun provideFactory(repository: ProjectRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HomeViewModel(repository) as T
            }
        }
    }
}
