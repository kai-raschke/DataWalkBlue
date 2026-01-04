package com.kaju.datawalkblue.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.kaju.datawalkblue.data.entity.LocationEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocationDao {
    @Insert
    suspend fun insert(location: LocationEntity): Long

    @Query("SELECT * FROM locations ORDER BY timestamp DESC")
    fun getAllLocations(): Flow<List<LocationEntity>>

    @Query("SELECT * FROM locations WHERE timestamp BETWEEN :startTime AND :endTime ORDER BY timestamp ASC")
    fun getLocationsBetween(startTime: Long, endTime: Long): Flow<List<LocationEntity>>

    @Query("SELECT * FROM locations WHERE id = :id")
    suspend fun getById(id: Long): LocationEntity?

    @Query("SELECT * FROM locations ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestLocation(): LocationEntity?

    @Query("SELECT * FROM locations WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getLocationsForSession(sessionId: Long): List<LocationEntity>

    @Query("DELETE FROM locations WHERE sessionId = :sessionId")
    suspend fun deleteForSession(sessionId: Long)

    @Query("SELECT COUNT(*) FROM locations")
    fun getLocationCount(): Flow<Int>

    @Query("DELETE FROM locations WHERE timestamp < :timestamp")
    suspend fun deleteOlderThan(timestamp: Long)

    @Query("DELETE FROM locations")
    suspend fun deleteAll()
}
