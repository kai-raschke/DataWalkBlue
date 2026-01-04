package com.kaju.datawalkblue.util

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.kaju.datawalkblue.data.entity.ObstacleEntity
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object CollisionDetector {
    
    private val gson = Gson()
    
    data class Point(val lat: Double, val lon: Double)
    
    fun checkCollision(
        userLat: Double,
        userLon: Double,
        deviceDistance: Double,
        deviceBearing: Double,
        obstacles: List<ObstacleEntity>
    ): Boolean {
        val devicePosition = estimateDevicePosition(userLat, userLon, deviceDistance, deviceBearing)
        
        for (obstacle in obstacles) {
            if (isPointInObstacleBounds(devicePosition, obstacle)) {
                val polygon = parsePolygon(obstacle.polygonJson)
                if (isPointInPolygon(devicePosition, polygon)) {
                    return true
                }
            }
        }
        return false
    }
    
    fun checkPointCollision(
        lat: Double,
        lon: Double,
        obstacles: List<ObstacleEntity>
    ): Boolean {
        val point = Point(lat, lon)
        for (obstacle in obstacles) {
            if (isPointInObstacleBounds(point, obstacle)) {
                val polygon = parsePolygon(obstacle.polygonJson)
                if (isPointInPolygon(point, polygon)) {
                    return true
                }
            }
        }
        return false
    }
    
    fun adjustPointOutsideBuilding(
        lat: Double,
        lon: Double,
        obstacles: List<ObstacleEntity>
    ): Point {
        val point = Point(lat, lon)
        
        for (obstacle in obstacles) {
            if (isPointInObstacleBounds(point, obstacle)) {
                val polygon = parsePolygon(obstacle.polygonJson)
                if (isPointInPolygon(point, polygon) && polygon.isNotEmpty()) {
                    return findClosestPointOnPolygonEdge(point, polygon)
                }
            }
        }
        
        return point
    }
    
    private fun findClosestPointOnPolygonEdge(point: Point, polygon: List<Point>): Point {
        if (polygon.size < 2) return point
        
        var closestPoint = point
        var minDistance = Double.MAX_VALUE
        
        for (i in polygon.indices) {
            val j = (i + 1) % polygon.size
            val edgeStart = polygon[i]
            val edgeEnd = polygon[j]
            
            val closest = closestPointOnLineSegment(point, edgeStart, edgeEnd)
            val dist = calculateDistance(point.lat, point.lon, closest.lat, closest.lon)
            
            if (dist < minDistance) {
                minDistance = dist
                closestPoint = closest
            }
        }
        
        val offsetDistance = 2.0
        val direction = normalizeDirection(
            closestPoint.lat - point.lat,
            closestPoint.lon - point.lon
        )
        
        return Point(
            lat = closestPoint.lat + direction.first * (offsetDistance / 111000),
            lon = closestPoint.lon + direction.second * (offsetDistance / (111000 * cos(Math.toRadians(closestPoint.lat))))
        )
    }
    
    private fun closestPointOnLineSegment(point: Point, lineStart: Point, lineEnd: Point): Point {
        val dx = lineEnd.lon - lineStart.lon
        val dy = lineEnd.lat - lineStart.lat
        
        if (dx == 0.0 && dy == 0.0) {
            return lineStart
        }
        
        val t = maxOf(0.0, minOf(1.0,
            ((point.lon - lineStart.lon) * dx + (point.lat - lineStart.lat) * dy) / (dx * dx + dy * dy)
        ))
        
        return Point(
            lat = lineStart.lat + t * dy,
            lon = lineStart.lon + t * dx
        )
    }
    
    private fun normalizeDirection(dy: Double, dx: Double): Pair<Double, Double> {
        val length = sqrt(dx * dx + dy * dy)
        return if (length > 0) {
            Pair(dy / length, dx / length)
        } else {
            Pair(0.0, 0.0)
        }
    }
    
    private fun estimateDevicePosition(
        userLat: Double,
        userLon: Double,
        distanceMeters: Double,
        bearingDegrees: Double
    ): Point {
        val earthRadius = 6371000.0
        val bearingRad = Math.toRadians(bearingDegrees)
        val latRad = Math.toRadians(userLat)
        
        val deltaLat = (distanceMeters / earthRadius) * cos(bearingRad)
        val deltaLon = (distanceMeters / earthRadius) * sin(bearingRad) / cos(latRad)
        
        return Point(
            lat = userLat + Math.toDegrees(deltaLat),
            lon = userLon + Math.toDegrees(deltaLon)
        )
    }
    
    private fun isPointInObstacleBounds(point: Point, obstacle: ObstacleEntity): Boolean {
        return point.lat >= obstacle.minLat && point.lat <= obstacle.maxLat &&
                point.lon >= obstacle.minLon && point.lon <= obstacle.maxLon
    }
    
    private fun parsePolygon(polygonJson: String): List<Point> {
        return try {
            val type = object : TypeToken<List<List<Double>>>() {}.type
            val coordinates: List<List<Double>> = gson.fromJson(polygonJson, type)
            coordinates.map { Point(it[0], it[1]) }
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    private fun isPointInPolygon(point: Point, polygon: List<Point>): Boolean {
        if (polygon.size < 3) return false
        
        var inside = false
        var j = polygon.size - 1
        
        for (i in polygon.indices) {
            val xi = polygon[i].lon
            val yi = polygon[i].lat
            val xj = polygon[j].lon
            val yj = polygon[j].lat
            
            val intersect = ((yi > point.lat) != (yj > point.lat)) &&
                    (point.lon < (xj - xi) * (point.lat - yi) / (yj - yi) + xi)
            
            if (intersect) inside = !inside
            j = i
        }
        
        return inside
    }
    
    fun calculateDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadius = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * kotlin.math.atan2(sqrt(a), sqrt(1 - a))
        return earthRadius * c
    }
}
