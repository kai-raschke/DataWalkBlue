package com.kaju.datawalkblue.util

import kotlin.math.pow

object DistanceEstimator {
    
    private const val DEFAULT_RSSI_AT_1M = -59
    private const val DEFAULT_PATH_LOSS_EXPONENT = 2.0
    
    fun estimateDistance(
        rssi: Int,
        txPower: Int? = null,
        rssiAt1m: Int = DEFAULT_RSSI_AT_1M,
        pathLossExponent: Double = DEFAULT_PATH_LOSS_EXPONENT
    ): Double {
        val referenceRssi = txPower ?: rssiAt1m
        
        if (rssi >= referenceRssi) {
            return 0.5
        }
        
        val ratio = (referenceRssi - rssi) / (10.0 * pathLossExponent)
        return 10.0.pow(ratio)
    }
    
    fun getDistanceCategory(distance: Double): DistanceCategory {
        return when {
            distance < 1.0 -> DistanceCategory.IMMEDIATE
            distance < 3.0 -> DistanceCategory.NEAR
            distance < 10.0 -> DistanceCategory.FAR
            else -> DistanceCategory.UNKNOWN
        }
    }
    
    enum class DistanceCategory(val displayName: String) {
        IMMEDIATE("Immediate (<1m)"),
        NEAR("Near (1-3m)"),
        FAR("Far (3-10m)"),
        UNKNOWN("Unknown (>10m)")
    }
}
