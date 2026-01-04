package com.kaju.datawalkblue.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "obstacles")
data class ObstacleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String? = null,
    val type: String,
    val polygonJson: String,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)
