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
