package com.kaju.datawalkblue.util

import com.kaju.datawalkblue.data.model.PositionSource
import com.kaju.datawalkblue.data.model.UwbRangingData
import kotlin.math.cos
import kotlin.math.sin

object PositionFusion {

    private const val UWB_WEIGHT = 0.80
    private const val RSSI_WEIGHT = 0.20

    data class FusedPosition(
        val lat: Double,
        val lon: Double,
        val source: PositionSource,
        val uwbContribution: Double = 0.0,
        val rssiContribution: Double = 0.0
    )

    data class PositionEstimate(
        val lat: Double,
        val lon: Double,
        val distanceMeters: Double,
        val bearingDegrees: Double
    )

    fun calculateUwbPosition(
        myLat: Double,
        myLon: Double,
        compassBearing: Float,
        uwbData: UwbRangingData
    ): PositionEstimate? {
        val distance = uwbData.distance ?: return null
        val azimuth = uwbData.azimuth ?: return null
        
        val absoluteBearing = (compassBearing + azimuth + 360.0) % 360.0
        
        val position = GeoUtils.offsetByMeters(
            lat = myLat,
            lon = myLon,
            distanceMeters = distance.toDouble(),
            bearingDegrees = absoluteBearing
        )
        
        return PositionEstimate(
            lat = position.lat,
            lon = position.lon,
            distanceMeters = distance.toDouble(),
            bearingDegrees = absoluteBearing
        )
    }

    fun fusePositions(
        uwbPosition: PositionEstimate?,
        rssiPosition: CollisionDetector.Point?,
        uwbData: UwbRangingData?
    ): FusedPosition? {
        if (uwbPosition == null && rssiPosition == null) {
            return null
        }
        
        if (uwbPosition != null && rssiPosition == null) {
            return FusedPosition(
                lat = uwbPosition.lat,
                lon = uwbPosition.lon,
                source = PositionSource.UWB_ONLY,
                uwbContribution = 1.0,
                rssiContribution = 0.0
            )
        }
        
        if (uwbPosition == null && rssiPosition != null) {
            return FusedPosition(
                lat = rssiPosition.lat,
                lon = rssiPosition.lon,
                source = PositionSource.RSSI_ONLY,
                uwbContribution = 0.0,
                rssiContribution = 1.0
            )
        }
        
        val uwb = uwbPosition!!
        val rssi = rssiPosition!!
        
        val uwbWeight = calculateDynamicUwbWeight(uwbData)
        val rssiWeight = 1.0 - uwbWeight
        
        val fusedLat = (uwb.lat * uwbWeight) + (rssi.lat * rssiWeight)
        val fusedLon = (uwb.lon * uwbWeight) + (rssi.lon * rssiWeight)
        
        return FusedPosition(
            lat = fusedLat,
            lon = fusedLon,
            source = PositionSource.UWB_RSSI_FUSED,
            uwbContribution = uwbWeight,
            rssiContribution = rssiWeight
        )
    }

    private fun calculateDynamicUwbWeight(uwbData: UwbRangingData?): Double {
        if (uwbData == null) return 0.0
        
        var weight = UWB_WEIGHT
        
        if (!uwbData.hasValidPosition) {
            weight *= 0.5
        }
        
        if (uwbData.hasValidAzimuth && uwbData.hasValidDistance) {
            weight = weight.coerceAtLeast(UWB_WEIGHT)
        }
        
        val age = System.currentTimeMillis() - uwbData.timestamp
        if (age > 5000) {
            val ageFactor = 1.0 - ((age - 5000).coerceAtMost(10000) / 10000.0) * 0.5
            weight *= ageFactor
        }
        
        return weight.coerceIn(0.0, 0.95)
    }

    fun fusePositionWithUwb(
        myLat: Double,
        myLon: Double,
        compassBearing: Float,
        uwbData: UwbRangingData?,
        rssiEstimatedPoint: CollisionDetector.Point?,
        rssiDistanceMeters: Double?,
        rssiBearingDegrees: Double?
    ): FusedPosition {
        val uwbPosition = if (uwbData != null && uwbData.hasValidDistance) {
            calculateUwbPosition(myLat, myLon, compassBearing, uwbData)
        } else null
        
        val rssiPosition = rssiEstimatedPoint ?: if (rssiDistanceMeters != null && rssiBearingDegrees != null) {
            GeoUtils.offsetByMeters(myLat, myLon, rssiDistanceMeters, rssiBearingDegrees)
        } else null
        
        return fusePositions(uwbPosition, rssiPosition, uwbData) ?: FusedPosition(
            lat = myLat,
            lon = myLon,
            source = PositionSource.RSSI_ONLY,
            uwbContribution = 0.0,
            rssiContribution = 0.0
        )
    }

    fun shouldPreferUwb(uwbData: UwbRangingData?, rssiDistanceMeters: Double?): Boolean {
        if (uwbData == null || !uwbData.hasValidDistance) {
            return false
        }
        
        val uwbAge = System.currentTimeMillis() - uwbData.timestamp
        if (uwbAge > 10000) {
            return false
        }
        
        return true
    }
}
