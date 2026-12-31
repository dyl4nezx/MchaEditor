package com.dylnezx.matcha.animator.data.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val lastEdited: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val serializedData: String
)
