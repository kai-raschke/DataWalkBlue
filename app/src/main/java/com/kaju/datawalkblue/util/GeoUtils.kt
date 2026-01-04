package com.kaju.datawalkblue.util

import kotlin.math.atan2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

object GeoUtils {

    data class RangeObservation(
        val lat: Double,
        val lon: Double,
        val distanceMeters: Double,
        val weight: Double = 1.0
    )

    class KalmanFilter1D(
        private val processNoise: Double = 1.0,
        private val measurementNoise: Double = 25.0
    ) {
        private var estimate: Double = 0.0
        private var errorCovariance: Double = 1.0
        private var initialized: Boolean = false

        fun filter(measurement: Double): Double {
            if (!initialized) {
                estimate = measurement
                initialized = true
            }

            errorCovariance += processNoise
            val kalmanGain = errorCovariance / (errorCovariance + measurementNoise)
            estimate += kalmanGain * (measurement - estimate)
            errorCovariance *= (1 - kalmanGain)
            return estimate
        }
    }

    class LocalMetersKalmanFilter(
        private val originLat: Double,
        private val originLon: Double,
        processNoise: Double = 1.0,
        measurementNoise: Double = 25.0
    ) {
        private val metersPerDegLat = 110574.0
        private val metersPerDegLon = 111320.0 * cos(Math.toRadians(originLat))
        private val xFilter = KalmanFilter1D(processNoise, measurementNoise)
        private val yFilter = KalmanFilter1D(processNoise, measurementNoise)

        fun filter(point: CollisionDetector.Point): CollisionDetector.Point {
            val x = (point.lon - originLon) * metersPerDegLon
            val y = (point.lat - originLat) * metersPerDegLat
            val fx = xFilter.filter(x)
            val fy = yFilter.filter(y)
            val lat = originLat + (fy / metersPerDegLat)
            val lon = originLon + (fx / metersPerDegLon)
            return CollisionDetector.Point(lat = lat, lon = lon)
        }
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)

        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        val theta = atan2(y, x)
        return (Math.toDegrees(theta) + 360.0) % 360.0
    }

    fun offsetByMeters(lat: Double, lon: Double, distanceMeters: Double, bearingDegrees: Double): CollisionDetector.Point {
        val earthRadius = 6371000.0
        val bearingRad = Math.toRadians(bearingDegrees)
        val latRad = Math.toRadians(lat)

        val deltaLat = (distanceMeters / earthRadius) * cos(bearingRad)
        val deltaLon = (distanceMeters / earthRadius) * sin(bearingRad) / cos(latRad)

        return CollisionDetector.Point(
            lat = lat + Math.toDegrees(deltaLat),
            lon = lon + Math.toDegrees(deltaLon)
        )
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        return CollisionDetector.calculateDistance(lat1, lon1, lat2, lon2)
    }

    fun isBearingReliable(speedMps: Float?, hasBearing: Boolean): Boolean {
        val s = speedMps ?: 0f
        return hasBearing && s >= 0.5f
    }

    fun estimatePositionFromRanges(observations: List<RangeObservation>): CollisionDetector.Point? {
        if (observations.size < 3) return null

        val valid = observations
            .filter { it.distanceMeters.isFinite() && it.distanceMeters > 0.0 && it.lat.isFinite() && it.lon.isFinite() && it.weight.isFinite() && it.weight > 0.0 }
        if (valid.size < 3) return null

        val originLat = valid.map { it.lat }.average()
        val originLon = valid.map { it.lon }.average()
        val metersPerDegLat = 110574.0
        val metersPerDegLon = 111320.0 * cos(Math.toRadians(originLat))

        data class ObsXY(val x: Double, val y: Double, val r: Double, val w: Double)
        val obsXY = valid.map {
            val x = (it.lon - originLon) * metersPerDegLon
            val y = (it.lat - originLat) * metersPerDegLat
            ObsXY(x = x, y = y, r = it.distanceMeters, w = it.weight)
        }

        var x = obsXY.sumOf { it.x * it.w } / obsXY.sumOf { it.w }
        var y = obsXY.sumOf { it.y * it.w } / obsXY.sumOf { it.w }

        repeat(12) {
            var a = 0.0
            var b = 0.0
            var c = 0.0
            var gx = 0.0
            var gy = 0.0

            for (o in obsXY) {
                val dx = x - o.x
                val dy = y - o.y
                val d = hypot(dx, dy).coerceAtLeast(1e-6)
                val residual = d - o.r

                val w = o.w / ((o.r.coerceAtLeast(1.0)) * (o.r.coerceAtLeast(1.0)))
                val jx = dx / d
                val jy = dy / d

                a += w * jx * jx
                b += w * jx * jy
                c += w * jy * jy
                gx += w * jx * residual
                gy += w * jy * residual
            }

            val det = a * c - b * b
            if (det.isNaN() || det.isInfinite() || kotlin.math.abs(det) < 1e-12) return@repeat

            val stepX = -((c * gx - b * gy) / det)
            val stepY = -((a * gy - b * gx) / det)

            x += stepX
            y += stepY

            if (sqrt(stepX * stepX + stepY * stepY) < 0.05) return@repeat
        }

        val lat = originLat + (y / metersPerDegLat)
        val lon = originLon + (x / metersPerDegLon)
        if (!lat.isFinite() || !lon.isFinite()) return null

        return CollisionDetector.Point(lat = lat, lon = lon)
    }

    fun estimatePositionFromTwoRanges(
        observations: List<RangeObservation>,
        hint: CollisionDetector.Point? = null
    ): CollisionDetector.Point? {
        if (observations.size != 2) return null

        val o0 = observations[0]
        val o1 = observations[1]
        if (!o0.distanceMeters.isFinite() || !o1.distanceMeters.isFinite()) return null
        if (o0.distanceMeters <= 0.0 || o1.distanceMeters <= 0.0) return null

        val originLat = (o0.lat + o1.lat) / 2
        val originLon = (o0.lon + o1.lon) / 2
        val metersPerDegLat = 110574.0
        val metersPerDegLon = 111320.0 * cos(Math.toRadians(originLat))

        val x0 = (o0.lon - originLon) * metersPerDegLon
        val y0 = (o0.lat - originLat) * metersPerDegLat
        val x1 = (o1.lon - originLon) * metersPerDegLon
        val y1 = (o1.lat - originLat) * metersPerDegLat
        val r0 = o0.distanceMeters
        val r1 = o1.distanceMeters

        val dx = x1 - x0
        val dy = y1 - y0
        val d = hypot(dx, dy)
        if (!d.isFinite() || d < 1e-6) return null

        if (d > r0 + r1) return null
        if (d < abs(r0 - r1)) return null

        val a = (r0 * r0 - r1 * r1 + d * d) / (2 * d)
        val hSq = r0 * r0 - a * a
        if (!hSq.isFinite() || hSq < 0.0) return null
        val h = sqrt(hSq)

        val x2 = x0 + a * dx / d
        val y2 = y0 + a * dy / d

        val rx = -dy * (h / d)
        val ry = dx * (h / d)

        val pA = CollisionDetector.Point(
            lat = originLat + ((y2 + ry) / metersPerDegLat),
            lon = originLon + ((x2 + rx) / metersPerDegLon)
        )
        val pB = CollisionDetector.Point(
            lat = originLat + ((y2 - ry) / metersPerDegLat),
            lon = originLon + ((x2 - rx) / metersPerDegLon)
        )

        val hPoint = hint
        if (hPoint == null) return pA

        val dA = distanceMeters(hPoint.lat, hPoint.lon, pA.lat, pA.lon)
        val dB = distanceMeters(hPoint.lat, hPoint.lon, pB.lat, pB.lon)
        return if (dA <= dB) pA else pB
    }
}
