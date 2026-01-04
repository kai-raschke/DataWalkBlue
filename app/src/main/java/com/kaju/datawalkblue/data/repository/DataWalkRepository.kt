package com.kaju.datawalkblue.data.repository

import com.kaju.datawalkblue.data.dao.DeviceDetectionDao
import com.kaju.datawalkblue.data.dao.LocationDao
import com.kaju.datawalkblue.data.dao.ObstacleDao
import com.kaju.datawalkblue.data.dao.WalkSessionDao
import com.kaju.datawalkblue.data.entity.DeviceDetectionEntity
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.data.entity.ObstacleEntity
import com.kaju.datawalkblue.data.entity.WalkSessionEntity
import kotlinx.coroutines.flow.Flow

class DataWalkRepository(
    private val locationDao: LocationDao,
    private val deviceDetectionDao: DeviceDetectionDao,
    private val obstacleDao: ObstacleDao,
    private val walkSessionDao: WalkSessionDao
) {
    // Location operations
    val allLocations: Flow<List<LocationEntity>> = locationDao.getAllLocations()
    val locationCount: Flow<Int> = locationDao.getLocationCount()

    suspend fun insertLocation(location: LocationEntity): Long = locationDao.insert(location)
    suspend fun getLatestLocation(): LocationEntity? = locationDao.getLatestLocation()
    suspend fun getLocationById(id: Long): LocationEntity? = locationDao.getById(id)
    fun getLocationsBetween(start: Long, end: Long) = locationDao.getLocationsBetween(start, end)

    // Device detection operations
    val allDetections: Flow<List<DeviceDetectionEntity>> = deviceDetectionDao.getAllDetections()
    val uniqueDeviceCount: Flow<Int> = deviceDetectionDao.getUniqueDeviceCount()
    val collisionCount: Flow<Int> = deviceDetectionDao.getCollisionCount()

    suspend fun insertDetection(detection: DeviceDetectionEntity): Long = deviceDetectionDao.insert(detection)
    suspend fun insertAllDetections(detections: List<DeviceDetectionEntity>) = deviceDetectionDao.insertAll(detections)
    fun getRecentDetections(limit: Int) = deviceDetectionDao.getRecentDetections(limit)
    fun getDetectionsForLocation(locationId: Long) = deviceDetectionDao.getDetectionsForLocation(locationId)
    suspend fun getDetectionCountForDevice(hashedId: String) = deviceDetectionDao.getDetectionCountForDevice(hashedId)

    suspend fun getDetectionCountForDeviceInSession(sessionId: Long, hashedId: String) =
        deviceDetectionDao.getDetectionCountForDeviceInSession(sessionId, hashedId)

    suspend fun getDetectionsForSession(sessionId: Long) = deviceDetectionDao.getDetectionsForSession(sessionId)

    // Obstacle operations
    val allObstacles: Flow<List<ObstacleEntity>> = obstacleDao.getAllObstacles()
    val obstacleCount: Flow<Int> = obstacleDao.getObstacleCount()

    suspend fun insertObstacle(obstacle: ObstacleEntity): Long = obstacleDao.insert(obstacle)
    suspend fun insertAllObstacles(obstacles: List<ObstacleEntity>) = obstacleDao.insertAll(obstacles)
    suspend fun getObstaclesNear(lat: Double, lon: Double) = obstacleDao.getObstaclesNear(lat, lon)
    suspend fun getObstaclesInBounds(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double) =
        obstacleDao.getObstaclesInBounds(minLat, maxLat, minLon, maxLon)

    // Walk session operations
    val allSessions: Flow<List<WalkSessionEntity>> = walkSessionDao.getAllSessions()

    suspend fun startSession(): Long {
        val session = WalkSessionEntity(startTime = System.currentTimeMillis())
        return walkSessionDao.insert(session)
    }

    suspend fun getActiveSession(): WalkSessionEntity? = walkSessionDao.getActiveSession()

    suspend fun endSession(sessionId: Long, distance: Double, deviceCount: Int, collisionCount: Int) {
        walkSessionDao.endSession(sessionId, System.currentTimeMillis(), distance, deviceCount, collisionCount)
    }

    suspend fun getSessionById(id: Long): WalkSessionEntity? = walkSessionDao.getById(id)

    suspend fun getLocationsForSession(sessionId: Long) = locationDao.getLocationsForSession(sessionId)

    suspend fun deleteSession(sessionId: Long) {
        deviceDetectionDao.deleteForSession(sessionId)
        locationDao.deleteForSession(sessionId)
        walkSessionDao.delete(sessionId)
    }

    // Cleanup operations
    suspend fun deleteOldData(olderThanTimestamp: Long) {
        locationDao.deleteOlderThan(olderThanTimestamp)
        deviceDetectionDao.deleteOlderThan(olderThanTimestamp)
    }

    suspend fun deleteAllData() {
        locationDao.deleteAll()
        deviceDetectionDao.deleteAll()
        walkSessionDao.deleteAll()
    }
}
