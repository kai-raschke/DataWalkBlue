package com.kaju.datawalkblue.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "walk_sessions")
data class WalkSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val startTime: Long,
    val endTime: Long? = null,
    val totalDistance: Double = 0.0,
    val deviceCount: Int = 0,
    val collisionCount: Int = 0,
    val notes: String? = null
)
