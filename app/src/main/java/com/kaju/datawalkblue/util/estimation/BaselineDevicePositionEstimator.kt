package com.kaju.datawalkblue.util.estimation

import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode
import com.kaju.datawalkblue.util.GeoUtils
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

class BaselineDevicePositionEstimator(
    private val windowSize: Int = 10,
    private val kalmanProcessNoise: Double = 1.0,
    private val kalmanMeasurementNoise: Double = 25.0,
    private val staleResetMs: Long = 30_000L,
    // Robustness knobs (for multipath/outliers)
    private val huberK: Double = 2.5,
    private val minSigmaRangeMeters: Double = 2.0,
    private val relSigmaRange: Double = 0.35
) : DevicePositionEstimator {

    private data class TrackState(
        val observations: ArrayDeque<DeviceRangeObservation> = ArrayDeque(),
        var lastEstimate: DeviceEstimate? = null,
        var lastUpdateMs: Long = 0L,
        var kalman: GeoUtils.LocalMetersKalmanFilter? = null
    )

    private val stateById = mutableMapOf<String, TrackState>()

    override fun reset(deviceId: String) {
        stateById.remove(deviceId)
    }

    override fun resetAll() {
        stateById.clear()
    }

    override fun getLastEstimate(deviceId: String): DeviceEstimate? = stateById[deviceId]?.lastEstimate

    override fun update(deviceId: String, observation: DeviceRangeObservation): DeviceEstimate? {
        val s = stateById.getOrPut(deviceId) { TrackState() }

        if (observation.timestampMs <= s.lastUpdateMs) {
            return s.lastEstimate
        }

        if (s.lastUpdateMs > 0 && (observation.timestampMs - s.lastUpdateMs) > staleResetMs) {
            s.observations.clear()
            s.kalman = null
            s.lastEstimate = null
        }

        s.lastUpdateMs = observation.timestampMs

        if (!observation.rangeMeters.isFinite() || observation.rangeMeters <= 0.0) {
            return s.lastEstimate
        }

        s.observations.addLast(observation)
        while (s.observations.size > windowSize) {
            s.observations.removeFirst()
        }

        val rangeObservations = s.observations.mapNotNull { o ->
            if (!o.phoneLat.isFinite() || !o.phoneLon.isFinite()) return@mapNotNull null
            if (!o.weight.isFinite() || o.weight <= 0.0) return@mapNotNull null
            GeoUtils.RangeObservation(
                lat = o.phoneLat,
                lon = o.phoneLon,
                distanceMeters = o.rangeMeters,
                weight = o.weight
            )
        }

        val rawPoint: CollisionDetector.Point? = when {
            rangeObservations.size >= 3 -> estimateRobustPosition(rangeObservations)
            rangeObservations.size == 2 -> GeoUtils.estimatePositionFromTwoRanges(
                rangeObservations,
                hint = s.lastEstimate?.point
            )
            else -> null
        }

        val point = rawPoint ?: s.lastEstimate?.point ?: return null

        val kalman = s.kalman ?: GeoUtils.LocalMetersKalmanFilter(
            originLat = point.lat,
            originLon = point.lon,
            processNoise = kalmanProcessNoise,
            measurementNoise = kalmanMeasurementNoise
        ).also { s.kalman = it }

        val smoothed = kalman.filter(point)

        val rms = computeRmsResidualMeters(
            estimated = smoothed,
            observations = s.observations
        )

        val confidence = computeConfidence(
            rmsErrorMeters = rms,
            observationCount = rangeObservations.size,
            newestTimestampMs = observation.timestampMs,
            oldestTimestampMs = s.observations.firstOrNull()?.timestampMs
        )

        val estimate = DeviceEstimate(
            point = smoothed,
            confidence = confidence,
            observationCount = rangeObservations.size,
            timestampMs = observation.timestampMs,
            mode = EstimatorMode.BASELINE,
            rmsErrorMeters = rms
        )

        s.lastEstimate = estimate
        return estimate
    }

    private fun computeRmsResidualMeters(
        estimated: CollisionDetector.Point,
        observations: Collection<DeviceRangeObservation>
    ): Double? {
        if (observations.isEmpty()) return null

        var sum = 0.0
        var count = 0
        for (o in observations) {
            val d = GeoUtils.distanceMeters(o.phoneLat, o.phoneLon, estimated.lat, estimated.lon)
            val r = d - o.rangeMeters
            if (!r.isFinite()) continue
            sum += r * r
            count += 1
        }
        if (count == 0) return null
        return sqrt(sum / count.toDouble())
    }

    private fun computeConfidence(
        rmsErrorMeters: Double?,
        observationCount: Int,
        newestTimestampMs: Long,
        oldestTimestampMs: Long?
    ): Double {
        val nScore = (observationCount / 10.0).coerceIn(0.0, 1.0)

        val err = rmsErrorMeters ?: 10.0
        val errScore = 1.0 / (1.0 + (err / 3.0).pow(2.0))

        val ageMs = if (oldestTimestampMs != null) newestTimestampMs - oldestTimestampMs else 0L
        val ageScore = when {
            ageMs <= 5_000L -> 1.0
            ageMs >= 30_000L -> 0.4
            else -> 1.0 - ((ageMs - 5_000L).toDouble() / 25_000.0) * 0.6
        }

        return (0.15 + 0.85 * nScore) * errScore * ageScore
            .coerceIn(0.0, 1.0)
    }

    /**
     * Robust IRLS-style refinement around the existing weighted least-squares solver.
     * This helps suppress spurious ranges from multipath/fast fading.
     */
    private fun estimateRobustPosition(observations: List<GeoUtils.RangeObservation>): CollisionDetector.Point? {
        var point = GeoUtils.estimatePositionFromRanges(observations) ?: return null

        // 1–2 reweighting iterations is usually enough.
        repeat(2) {
            val reweighted = observations.map { o ->
                val pred = GeoUtils.distanceMeters(o.lat, o.lon, point.lat, point.lon)
                val residual = pred - o.distanceMeters
                val sigma = maxOf(minSigmaRangeMeters, relSigmaRange * o.distanceMeters)
                val limit = huberK * sigma
                val factor = if (!residual.isFinite()) 0.0 else {
                    val a = abs(residual)
                    if (a <= limit) 1.0 else (limit / a)
                }
                o.copy(weight = (o.weight * factor).coerceAtLeast(1e-6))
            }

            val next = GeoUtils.estimatePositionFromRanges(reweighted) ?: return point
            point = next
        }

        return point
    }
}

