package com.kaju.datawalkblue.data.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "device_detections",
    foreignKeys = [
        ForeignKey(
            entity = LocationEntity::class,
            parentColumns = ["id"],
            childColumns = ["locationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["locationId"]), Index(value = ["hashedDeviceId"]), Index(value = ["sessionId"])]
)
data class DeviceDetectionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val timestamp: Long,
    val sessionId: Long? = null,
    val hashedDeviceId: String,
    val deviceName: String? = null,
    val vendorName: String? = null,
    val rssi: Int,
    val rawEstimatedDistance: Double = 0.0,
    val estimatedDistance: Double,
    val isBeyondMaxDistance: Boolean = false,
    val locationId: Long,
    val hasCollision: Boolean = false,
    val txPowerLevel: Int? = null
)
