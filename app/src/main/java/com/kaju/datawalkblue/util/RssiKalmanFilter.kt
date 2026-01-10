package com.kaju.datawalkblue.util

class RssiKalmanFilter(
    private val processNoise: Double = 0.125,
    private val measurementNoise: Double = 4.0
) {
    private var estimate: Double = 0.0
    private var errorCovariance: Double = 1.0
    private var initialized: Boolean = false

    /**
     * @param measurement RSSI measurement (dBm).
     * @param measurementNoiseOverride Optional measurement noise (variance in dBm^2) to use for this update.
     */
    fun filter(measurement: Double, measurementNoiseOverride: Double? = null): Double {
        if (!initialized) {
            estimate = measurement
            initialized = true
        }

        errorCovariance += processNoise

        val r = measurementNoiseOverride ?: measurementNoise
        val kalmanGain = errorCovariance / (errorCovariance + r)
        estimate += kalmanGain * (measurement - estimate)
        errorCovariance *= (1 - kalmanGain)

        return estimate
    }
}
