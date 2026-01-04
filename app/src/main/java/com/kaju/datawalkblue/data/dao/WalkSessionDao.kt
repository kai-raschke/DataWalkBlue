package com.kaju.datawalkblue.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.kaju.datawalkblue.data.entity.WalkSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WalkSessionDao {
    @Insert
    suspend fun insert(session: WalkSessionEntity): Long

    @Update
    suspend fun update(session: WalkSessionEntity)

    @Query("SELECT * FROM walk_sessions ORDER BY startTime DESC")
    fun getAllSessions(): Flow<List<WalkSessionEntity>>

    @Query("SELECT * FROM walk_sessions WHERE id = :id")
    suspend fun getById(id: Long): WalkSessionEntity?

    @Query("SELECT * FROM walk_sessions WHERE endTime IS NULL ORDER BY startTime DESC LIMIT 1")
    suspend fun getActiveSession(): WalkSessionEntity?

    @Query("UPDATE walk_sessions SET endTime = :endTime, totalDistance = :distance, deviceCount = :deviceCount, collisionCount = :collisionCount WHERE id = :id")
    suspend fun endSession(id: Long, endTime: Long, distance: Double, deviceCount: Int, collisionCount: Int)

    @Query("DELETE FROM walk_sessions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM walk_sessions")
    suspend fun deleteAll()
}
