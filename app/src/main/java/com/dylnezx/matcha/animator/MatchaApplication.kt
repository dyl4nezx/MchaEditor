package com.dylnezx.matcha.animator

import android.app.Application
import androidx.room.Room
import com.dylnezx.matcha.animator.data.db.MatchaDatabase
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.engine.audio.DrumPadSampleBank

class MatchaApplication : Application() {
    lateinit var database: MatchaDatabase
        private set
    lateinit var repository: ProjectRepository
        private set

    override fun onCreate() {
        super.onCreate()
        DrumPadSampleBank.init(this)
        database = Room.databaseBuilder(this, MatchaDatabase::class.java, "matcha.db")
            .fallbackToDestructiveMigration()
            .build()
        repository = ProjectRepository(database.projectDao())
    }
}
