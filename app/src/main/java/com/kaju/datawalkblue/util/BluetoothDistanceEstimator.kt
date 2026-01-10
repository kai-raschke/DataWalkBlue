package com.kaju.datawalkblue.util

import kotlin.math.max
import kotlin.math.min
import kotlin.math.abs
import kotlin.math.sqrt

class BluetoothDistanceEstimator(
    rssiAt1m: Int = DEFAULT_RSSI_AT_1M,
    pathLossExponent: Double = DEFAULT_PATH_LOSS_EXPONENT,
    processNoise: Double = DEFAULT_PROCESS_NOISE,
    measurementNoise: Double = DEFAULT_MEASUREMENT_NOISE,
    private val minDistanceMeters: Double = 0.5,
    private val maxDistanceMeters: Double = 100.0
) {
    private var kalmanFilter = RssiKalmanFilter(processNoise, measurementNoise)
    private var currentRssiAt1m: Int = rssiAt1m
    private var currentPathLossExponent: Double = pathLossExponent
    private var currentProcessNoise: Double = processNoise
    private var currentMeasurementNoise: Double = measurementNoise
    private val recentRssiWindow: ArrayDeque<Double> = ArrayDeque()

    data class Estimate(
        val rawDistanceMeters: Double,
        val clampedDistanceMeters: Double,
        val isBeyondMax: Boolean,
        val filteredRssiDbm: Double,
        val usedRssiDbm: Double,
        val rssiOutlierRejected: Boolean,
        val rssiWindowStdDevDb: Double?,
        val effectiveMeasurementNoise: Double?,
        val rangeSigmaMeters: Double?
    )

    /**
     * Estimates distance using a log-distance path loss model:
     *   d = 10 ^ ((rssiAt1m - rssi) / (10 * n))
     *
     * Uses an RSSI Kalman filter for smoothing. If [txPower] is present it is used
     * as the reference RSSI at 1m (only if it looks like a real RSSI@1m value);
     * otherwise [rssiAt1m] is used.
     */
    fun estimate(
        rssi: Int,
        txPower: Int? = null,
        rssiAt1m: Int = currentRssiAt1m,
        pathLossExponent: Double = currentPathLossExponent,
        processNoise: Double = currentProcessNoise,
        measurementNoise: Double = currentMeasurementNoise
    ): Estimate {
        // If tuning changes (via calibration), reset the filter so it matches the new model.
        if (rssiAt1m != currentRssiAt1m ||
            pathLossExponent != currentPathLossExponent ||
            processNoise != currentProcessNoise ||
            measurementNoise != currentMeasurementNoise
        ) {
            currentRssiAt1m = rssiAt1m
            currentPathLossExponent = pathLossExponent
            currentProcessNoise = processNoise
            currentMeasurementNoise = measurementNoise
            kalmanFilter = RssiKalmanFilter(processNoise, measurementNoise)
            recentRssiWindow.clear()
        }

        // Robust pre-filter: Hampel-style outlier rejection on the raw RSSI stream.
        val rawRssi = rssi.toDouble()
        val (usedRssi, rejected, winStd, adaptiveR) = robustRssiPreFilter(
            measurement = rawRssi,
            baseMeasurementNoise = measurementNoise
        )

        val filteredRssi = kalmanFilter.filter(usedRssi, measurementNoiseOverride = adaptiveR)

        val rawDistance = DistanceEstimator.estimateDistance(
            rssi = filteredRssi.toInt(),
            txPower = txPower,
            rssiAt1m = rssiAt1m,
            pathLossExponent = pathLossExponent
        )
        val clamped = max(minDistanceMeters, min(maxDistanceMeters, rawDistance))
        val rangeSigma = max(2.0, 0.35 * clamped)
        return Estimate(
            rawDistanceMeters = rawDistance,
            clampedDistanceMeters = clamped,
            isBeyondMax = rawDistance > maxDistanceMeters,
            filteredRssiDbm = filteredRssi,
            usedRssiDbm = usedRssi,
            rssiOutlierRejected = rejected,
            rssiWindowStdDevDb = winStd,
            effectiveMeasurementNoise = adaptiveR,
            rangeSigmaMeters = rangeSigma
        )
    }

    fun estimateDistanceMeters(
        rssi: Int,
        txPower: Int? = null,
        rssiAt1m: Int = currentRssiAt1m,
        pathLossExponent: Double = currentPathLossExponent,
        processNoise: Double = currentProcessNoise,
        measurementNoise: Double = currentMeasurementNoise
    ): Double {
        return estimate(rssi, txPower, rssiAt1m, pathLossExponent, processNoise, measurementNoise).clampedDistanceMeters
    }

    private companion object {
        private const val DEFAULT_RSSI_AT_1M = -59
        private const val DEFAULT_PATH_LOSS_EXPONENT = 2.0
        private const val DEFAULT_PROCESS_NOISE = 0.125
        private const val DEFAULT_MEASUREMENT_NOISE = 4.0
        private const val RSSI_WINDOW_SIZE = 9
        private const val HAMPEL_SIGMA = 3.0
    }

    private data class RobustRssiResult(
        val usedRssiDbm: Double,
        val rejected: Boolean,
        val windowStdDevDb: Double?,
        val adaptiveMeasurementNoise: Double?
    )

    private fun robustRssiPreFilter(measurement: Double, baseMeasurementNoise: Double): RobustRssiResult {
        // Update window with raw measurement first so median reflects current history quickly.
        recentRssiWindow.addLast(measurement)
        while (recentRssiWindow.size > RSSI_WINDOW_SIZE) recentRssiWindow.removeFirst()

        // Not enough history: no rejection, no adapt.
        if (recentRssiWindow.size < 5) {
            return RobustRssiResult(
                usedRssiDbm = measurement,
                rejected = false,
                windowStdDevDb = null,
                adaptiveMeasurementNoise = null
            )
        }

        val sorted = recentRssiWindow.sorted()
        val median = sorted[sorted.size / 2]
        val absDevs = sorted.map { abs(it - median) }.sorted()
        val mad = absDevs[absDevs.size / 2]

        // Convert MAD to robust sigma estimate for normal distribution.
        val sigma = (1.4826 * mad).coerceAtLeast(0.5)
        val limit = HAMPEL_SIGMA * sigma

        val rejected = abs(measurement - median) > limit
        val used = if (rejected) median else measurement

        // Replace the last element with the used value so variance reflects the cleaned stream.
        recentRssiWindow.removeLast()
        recentRssiWindow.addLast(used)

        // Adaptive measurement noise (variance in dBm^2): max(base, observed variance).
        val mean = recentRssiWindow.average()
        var sumSq = 0.0
        for (v in recentRssiWindow) {
            val d = v - mean
            sumSq += d * d
        }
        val varDb = (sumSq / recentRssiWindow.size.toDouble()).coerceAtLeast(0.0)
        val stdDb = sqrt(varDb)
        val adaptiveR = max(baseMeasurementNoise, varDb)

        return RobustRssiResult(
            usedRssiDbm = used,
            rejected = rejected,
            windowStdDevDb = stdDb,
            adaptiveMeasurementNoise = adaptiveR
        )
    }
}
