package com.kaju.datawalkblue.util

import kotlin.math.cos
import kotlin.math.sqrt

object PolygonUtils {

    fun isPointInPolygon(point: CollisionDetector.Point, polygon: List<CollisionDetector.Point>): Boolean {
        if (polygon.size < 3) return false

        var inside = false
        var j = polygon.size - 1

        for (i in polygon.indices) {
            val xi = polygon[i].lon
            val yi = polygon[i].lat
            val xj = polygon[j].lon
            val yj = polygon[j].lat

            val intersect = ((yi > point.lat) != (yj > point.lat)) &&
                (point.lon < (xj - xi) * (point.lat - yi) / ((yj - yi) + 1e-12) + xi)

            if (intersect) inside = !inside
            j = i
        }

        return inside
    }

    fun adjustPointOutsidePolygon(
        point: CollisionDetector.Point,
        polygon: List<CollisionDetector.Point>,
        offsetMeters: Double = 2.0
    ): CollisionDetector.Point {
        val closest = closestPointOnPolygonEdge(point, polygon)

        val direction = normalizeDirection(
            closest.lat - point.lat,
            closest.lon - point.lon
        )

        return CollisionDetector.Point(
            lat = closest.lat + direction.first * (offsetMeters / 111000),
            lon = closest.lon + direction.second * (offsetMeters / (111000 * cos(Math.toRadians(closest.lat))))
        )
    }

    private fun closestPointOnPolygonEdge(
        point: CollisionDetector.Point,
        polygon: List<CollisionDetector.Point>
    ): CollisionDetector.Point {
        if (polygon.size < 2) return point

        var closestPoint = point
        var minDistance = Double.MAX_VALUE

        for (i in polygon.indices) {
            val j = (i + 1) % polygon.size
            val edgeStart = polygon[i]
            val edgeEnd = polygon[j]

            val closest = closestPointOnLineSegment(point, edgeStart, edgeEnd)
            val dist = GeoUtils.distanceMeters(point.lat, point.lon, closest.lat, closest.lon)

            if (dist < minDistance) {
                minDistance = dist
                closestPoint = closest
            }
        }

        return closestPoint
    }

    private fun closestPointOnLineSegment(
        point: CollisionDetector.Point,
        lineStart: CollisionDetector.Point,
        lineEnd: CollisionDetector.Point
    ): CollisionDetector.Point {
        val dx = lineEnd.lon - lineStart.lon
        val dy = lineEnd.lat - lineStart.lat

        if (dx == 0.0 && dy == 0.0) return lineStart

        val t = maxOf(
            0.0,
            minOf(
                1.0,
                ((point.lon - lineStart.lon) * dx + (point.lat - lineStart.lat) * dy) / (dx * dx + dy * dy)
            )
        )

        return CollisionDetector.Point(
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
}
