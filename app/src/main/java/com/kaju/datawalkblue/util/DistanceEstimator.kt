package com.kaju.datawalkblue.util

import kotlin.math.pow

object DistanceEstimator {
    
    private const val DEFAULT_RSSI_AT_1M = -59
    private const val DEFAULT_PATH_LOSS_EXPONENT = 2.0

    // Android's ScanResult.txPower is typically "Tx Power Level" (transmit power in dBm),
    // NOT a calibrated "RSSI at 1m". Only treat it as reference RSSI if it looks like one.
    private const val MIN_PLAUSIBLE_RSSI_AT_1M = -100
    private const val MAX_PLAUSIBLE_RSSI_AT_1M = -30
    
    fun estimateDistance(
        rssi: Int,
        txPower: Int? = null,
        rssiAt1m: Int = DEFAULT_RSSI_AT_1M,
        pathLossExponent: Double = DEFAULT_PATH_LOSS_EXPONENT
    ): Double {
        val referenceRssi = txPower
            ?.takeIf { it in MIN_PLAUSIBLE_RSSI_AT_1M..MAX_PLAUSIBLE_RSSI_AT_1M }
            ?: rssiAt1m

        val ple = pathLossExponent.takeIf { it.isFinite() && it > 0.1 } ?: DEFAULT_PATH_LOSS_EXPONENT
        
        if (rssi >= referenceRssi) {
            return 0.5
        }
        
        val ratio = (referenceRssi - rssi) / (10.0 * ple)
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
