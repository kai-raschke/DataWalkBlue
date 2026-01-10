package com.kaju.datawalkblue.util.estimation

import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode
import com.kaju.datawalkblue.util.GeoUtils
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Offline evaluator to compare estimator behavior using recorded observations.
 *
 * This does NOT have ground truth; it reports proxy metrics like measurement residual and jitter.
 */
object EstimatorOfflineEvaluator {

    data class TrackStats(
        val mode: EstimatorMode,
        val estimates: Int,
        val rmsResidualMeters: Double?,
        val meanAbsResidualMeters: Double?,
        val meanStepMeters: Double?
    )

    /**
     * Evaluates each mode per device id.
     */
    fun evaluate(
        observationsByDevice: Map<String, List<DeviceRangeObservation>>
    ): Map<String, List<TrackStats>> {
        return observationsByDevice.mapValues { (deviceId, obs) ->
            val sorted = obs.sortedBy { it.timestampMs }
            listOf(
                EstimatorMode.BASELINE,
                EstimatorMode.EKF,
                EstimatorMode.PARTICLE
            ).map { mode ->
                val estimator = createEstimator(mode)
                val points = ArrayList<CollisionDetector.Point>(sorted.size)
                val residuals = ArrayList<Double>(sorted.size)

                for (o in sorted) {
                    val est = estimator.update(deviceId, o) ?: continue
                    points.add(est.point)
                    val d = GeoUtils.distanceMeters(o.phoneLat, o.phoneLon, est.point.lat, est.point.lon)
                    residuals.add(d - o.rangeMeters)
                }

                val rms = residuals.takeIf { it.isNotEmpty() }?.let { rs ->
                    sqrt(rs.sumOf { it * it } / rs.size.toDouble())
                }
                val meanAbs = residuals.takeIf { it.isNotEmpty() }?.let { rs ->
                    rs.sumOf { abs(it) } / rs.size.toDouble()
                }
                val meanStep = meanStepMeters(points)

                TrackStats(
                    mode = mode,
                    estimates = points.size,
                    rmsResidualMeters = rms,
                    meanAbsResidualMeters = meanAbs,
                    meanStepMeters = meanStep
                )
            }
        }
    }

    private fun meanStepMeters(points: List<CollisionDetector.Point>): Double? {
        if (points.size < 2) return null
        var sum = 0.0
        var count = 0
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            sum += GeoUtils.distanceMeters(a.lat, a.lon, b.lat, b.lon)
            count += 1
        }
        return if (count == 0) null else sum / count.toDouble()
    }

    private fun createEstimator(mode: EstimatorMode): DevicePositionEstimator {
        return when (mode) {
            EstimatorMode.BASELINE -> BaselineDevicePositionEstimator()
            EstimatorMode.EKF -> EkfDevicePositionEstimator()
            EstimatorMode.PARTICLE -> ParticleDevicePositionEstimator()
        }
    }
}

