package com.kaju.datawalkblue.util.estimation

import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode

data class DeviceRangeObservation(
    val phoneLat: Double,
    val phoneLon: Double,
    val rangeMeters: Double,
    val timestampMs: Long,
    val weight: Double = 1.0
)

data class DeviceEstimate(
    val point: CollisionDetector.Point,
    val confidence: Double,
    val observationCount: Int,
    val timestampMs: Long,
    val mode: EstimatorMode,
    val rmsErrorMeters: Double? = null
)

interface DevicePositionEstimator {
    fun reset(deviceId: String)
    fun resetAll()

    fun update(deviceId: String, observation: DeviceRangeObservation): DeviceEstimate?

    fun getLastEstimate(deviceId: String): DeviceEstimate?
}

