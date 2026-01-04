package com.kaju.datawalkblue.util

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class BluetoothDistanceEstimator(
    processNoise: Double = 0.125,
    measurementNoise: Double = 4.0,
    private val minDistanceMeters: Double = 0.5,
    private val maxDistanceMeters: Double = 100.0
) {
    private val kalmanFilter = RssiKalmanFilter(processNoise, measurementNoise)

    data class Estimate(
        val rawDistanceMeters: Double,
        val clampedDistanceMeters: Double,
        val isBeyondMax: Boolean
    )

    fun estimate(rssi: Int, txPower: Int? = null): Estimate {
        val referenceTxPower = txPower ?: DEFAULT_TX_POWER
        val filteredRssi = kalmanFilter.filter(rssi.toDouble())
        val rawDistance = 10.0.pow((referenceTxPower - filteredRssi) / 20.0)
        val clamped = max(minDistanceMeters, min(maxDistanceMeters, rawDistance))
        return Estimate(
            rawDistanceMeters = rawDistance,
            clampedDistanceMeters = clamped,
            isBeyondMax = rawDistance > maxDistanceMeters
        )
    }

    fun estimateDistanceMeters(rssi: Int, txPower: Int? = null): Double {
        return estimate(rssi, txPower).clampedDistanceMeters
    }

    private companion object {
        private const val DEFAULT_TX_POWER = -59
    }
}
