package com.kaju.datawalkblue.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.kaju.datawalkblue.data.entity.ObstacleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ObstacleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(obstacle: ObstacleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(obstacles: List<ObstacleEntity>)

    @Query("SELECT * FROM obstacles")
    fun getAllObstacles(): Flow<List<ObstacleEntity>>

    @Query("""
        SELECT * FROM obstacles 
        WHERE minLat <= :lat AND maxLat >= :lat 
        AND minLon <= :lon AND maxLon >= :lon
    """)
    suspend fun getObstaclesNear(lat: Double, lon: Double): List<ObstacleEntity>

    @Query("""
        SELECT * FROM obstacles 
        WHERE minLat <= :maxLat AND maxLat >= :minLat 
        AND minLon <= :maxLon AND maxLon >= :minLon
    """)
    suspend fun getObstaclesInBounds(
        minLat: Double, maxLat: Double,
        minLon: Double, maxLon: Double
    ): List<ObstacleEntity>

    @Query("SELECT COUNT(*) FROM obstacles")
    fun getObstacleCount(): Flow<Int>

    @Query("DELETE FROM obstacles")
    suspend fun deleteAll()
}
