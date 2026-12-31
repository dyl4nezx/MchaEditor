package com.dylnezx.matcha.animator

import android.app.Application
import androidx.room.Room
import com.dylnezx.matcha.animator.data.db.MatchaDatabase
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectStorageManager
import com.dylnezx.matcha.animator.engine.audio.DrumPadSampleBank
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MatchaApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: MatchaDatabase
        private set
    lateinit var projectStorage: ProjectStorageManager
        private set
    lateinit var repository: ProjectRepository
        private set

    override fun onCreate() {
        super.onCreate()
        DrumPadSampleBank.init(this)
        projectStorage = ProjectStorageManager(this)
        database = Room.databaseBuilder(this, MatchaDatabase::class.java, "matcha.db")
            .fallbackToDestructiveMigration()
            .build()
        repository = ProjectRepository(database.projectDao(), projectStorage)
        appScope.launch {
            repository.syncWithStorage()
        }
    }
}
