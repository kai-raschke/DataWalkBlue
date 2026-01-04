package com.kaju.datawalkblue.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.kaju.datawalkblue.data.entity.DeviceDetectionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DeviceDetectionDao {
    @Insert
    suspend fun insert(detection: DeviceDetectionEntity): Long

    @Insert
    suspend fun insertAll(detections: List<DeviceDetectionEntity>)

    @Query("SELECT * FROM device_detections ORDER BY timestamp DESC")
    fun getAllDetections(): Flow<List<DeviceDetectionEntity>>

    @Query("SELECT * FROM device_detections WHERE timestamp BETWEEN :startTime AND :endTime ORDER BY timestamp ASC")
    fun getDetectionsBetween(startTime: Long, endTime: Long): Flow<List<DeviceDetectionEntity>>

    @Query("SELECT * FROM device_detections WHERE locationId = :locationId")
    fun getDetectionsForLocation(locationId: Long): Flow<List<DeviceDetectionEntity>>

    @Query("SELECT COUNT(DISTINCT hashedDeviceId) FROM device_detections")
    fun getUniqueDeviceCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM device_detections WHERE hasCollision = 1")
    fun getCollisionCount(): Flow<Int>

    @Query("SELECT * FROM device_detections ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentDetections(limit: Int): Flow<List<DeviceDetectionEntity>>

    @Query("SELECT DISTINCT hashedDeviceId FROM device_detections")
    fun getAllUniqueDeviceIds(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM device_detections WHERE hashedDeviceId = :hashedId")
    suspend fun getDetectionCountForDevice(hashedId: String): Int

    @Query("SELECT COUNT(*) FROM device_detections WHERE sessionId = :sessionId AND hashedDeviceId = :hashedId")
    suspend fun getDetectionCountForDeviceInSession(sessionId: Long, hashedId: String): Int

    @Query("SELECT * FROM device_detections WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getDetectionsForSession(sessionId: Long): List<DeviceDetectionEntity>

    @Query("DELETE FROM device_detections WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: Long)

    @Query("DELETE FROM device_detections WHERE timestamp < :timestamp")
    suspend fun deleteOlderThan(timestamp: Long)

    @Query("DELETE FROM device_detections")
    suspend fun deleteAll()
}
