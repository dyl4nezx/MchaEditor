package com.dylnezx.matcha.animator.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity

@Database(entities = [ProjectEntity::class], version = 2, exportSchema = false)
abstract class MatchaDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
}
