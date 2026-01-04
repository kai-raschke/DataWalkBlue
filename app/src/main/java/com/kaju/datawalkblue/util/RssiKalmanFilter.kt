package com.kaju.datawalkblue.util

class RssiKalmanFilter(
    private val processNoise: Double = 0.125,
    private val measurementNoise: Double = 4.0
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
