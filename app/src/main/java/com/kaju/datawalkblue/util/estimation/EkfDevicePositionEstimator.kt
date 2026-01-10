package com.kaju.datawalkblue.util.estimation

import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Range-only EKF for tracking a device position (and velocity) in a local tangent plane.
 *
 * State: [x, y, vx, vy] in meters / meters-per-second relative to a per-device origin lat/lon.
 * Measurement: z = rangeMeters to phone position (xp, yp).
 */
class EkfDevicePositionEstimator(
    private val staleResetMs: Long = 30_000L,
    private val maxDtSeconds: Double = 5.0,
    // Calibratable parameters
    private val processNoisePosition: Double = 1.0, // meters per second (stddev)
    private val processNoiseVelocity: Double = 0.5, // m/s per second (stddev)
    private val measurementNoise: Double = 5.0, // meters (stddev)
    private val maxVelocity: Double = 2.0, // m/s
    // Additional behavior knobs
    private val minSigmaRange: Double = 2.0, // meters
    private val relSigmaRange: Double = 0.35, // as fraction of range
    private val huberK: Double = 3.0, // in sigmas
    private val adaptiveNoiseAlpha: Double = 0.10, // EMA update
    private val adaptiveNoiseClamp: Double = 2.5 // max sigma inflation
) : DevicePositionEstimator {

    private data class TrackState(
        val originLat: Double,
        val originLon: Double,
        val metersPerDegLat: Double,
        val metersPerDegLon: Double,
        var x: Double,
        var y: Double,
        var vx: Double,
        var vy: Double,
        var p: DoubleArray, // 4x4 row-major
        var lastUpdateMs: Long,
        var lastEstimate: DeviceEstimate?,
        var innovationAbsEma: Double = 1.0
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
        if (!observation.rangeMeters.isFinite() || observation.rangeMeters <= 0.0) {
            return getLastEstimate(deviceId)
        }
        if (!observation.phoneLat.isFinite() || !observation.phoneLon.isFinite()) {
            return getLastEstimate(deviceId)
        }

        val existing = stateById[deviceId]
        val s = if (existing == null) {
            val originLat = observation.phoneLat
            val originLon = observation.phoneLon
            val metersPerDegLat = 110574.0
            val metersPerDegLon = 111320.0 * cos(Math.toRadians(originLat))

            // First phone position is at (0,0) in this frame.
            val initialX = observation.rangeMeters
            val initialY = 0.0

            TrackState(
                originLat = originLat,
                originLon = originLon,
                metersPerDegLat = metersPerDegLat,
                metersPerDegLon = metersPerDegLon,
                x = initialX,
                y = initialY,
                vx = 0.0,
                vy = 0.0,
                p = diag4(
                    posVar = max(9.0, observation.rangeMeters * observation.rangeMeters),
                    velVar = 25.0
                ),
                lastUpdateMs = observation.timestampMs,
                lastEstimate = null
            ).also { stateById[deviceId] = it }
        } else {
            existing
        }

        if (observation.timestampMs <= s.lastUpdateMs) {
            return s.lastEstimate
        }

        if ((observation.timestampMs - s.lastUpdateMs) > staleResetMs) {
            reset(deviceId)
            return update(deviceId, observation)
        }

        val dt = ((observation.timestampMs - s.lastUpdateMs).toDouble() / 1000.0)
            .coerceIn(0.0, maxDtSeconds)
        s.lastUpdateMs = observation.timestampMs

        val (xp, yp) = toLocalMeters(s, observation.phoneLat, observation.phoneLon)

        // Predict
        predict(s, dt)

        // Update (range)
        val dx = s.x - xp
        val dy = s.y - yp
        val h = sqrt(max(1e-9, dx * dx + dy * dy))

        var innovation = observation.rangeMeters - h
        val baseSigmaR = max(minSigmaRange, max(measurementNoise, relSigmaRange * observation.rangeMeters))
        val huberLimit = huberK * baseSigmaR
        if (abs(innovation) > huberLimit) {
            innovation = huberLimit * innovation.sign()
        }

        // Simple innovation-statistics adaptive measurement noise (robust outdoors).
        val nu = abs(innovation) / max(1e-6, baseSigmaR)
        s.innovationAbsEma = ((1.0 - adaptiveNoiseAlpha) * s.innovationAbsEma + adaptiveNoiseAlpha * nu)
            .coerceIn(1.0, adaptiveNoiseClamp)

        val sigmaR = baseSigmaR * s.innovationAbsEma
        val rVar = (sigmaR / max(1e-6, observation.weight)).pow(2.0)

        val hx = dx / h
        val hy = dy / h

        // S = H P H^T + R (scalar)
        val p = s.p
        val s11 = hx * (p[0] * hx + p[1] * hy) + hy * (p[4] * hx + p[5] * hy) + rVar
        if (!s11.isFinite() || s11 <= 1e-12) {
            // skip update if numerically unstable
            return updateEstimate(s)
        }

        // K = P H^T / S  => 4x1
        val k0 = (p[0] * hx + p[1] * hy) / s11
        val k1 = (p[4] * hx + p[5] * hy) / s11
        val k2 = (p[8] * hx + p[9] * hy) / s11
        val k3 = (p[12] * hx + p[13] * hy) / s11

        // State update
        s.x += k0 * innovation
        s.y += k1 * innovation
        s.vx += k2 * innovation
        s.vy += k3 * innovation

        // Joseph update: P = (I-KH) P (I-KH)^T + K R K^T
        val kh00 = k0 * hx
        val kh01 = k0 * hy
        val kh10 = k1 * hx
        val kh11 = k1 * hy
        val kh20 = k2 * hx
        val kh21 = k2 * hy
        val kh30 = k3 * hx
        val kh31 = k3 * hy

        val iKh = doubleArrayOf(
            1 - kh00, -kh01, 0.0, 0.0,
            -kh10, 1 - kh11, 0.0, 0.0,
            -kh20, -kh21, 1.0, 0.0,
            -kh30, -kh31, 0.0, 1.0
        )

        val tmp = mul4(iKh, p)
        val newP = mul4(tmp, transpose4(iKh))

        // Add K R K^T
        newP[0] += k0 * k0 * rVar
        newP[1] += k0 * k1 * rVar
        newP[2] += k0 * k2 * rVar
        newP[3] += k0 * k3 * rVar

        newP[4] += k1 * k0 * rVar
        newP[5] += k1 * k1 * rVar
        newP[6] += k1 * k2 * rVar
        newP[7] += k1 * k3 * rVar

        newP[8] += k2 * k0 * rVar
        newP[9] += k2 * k1 * rVar
        newP[10] += k2 * k2 * rVar
        newP[11] += k2 * k3 * rVar

        newP[12] += k3 * k0 * rVar
        newP[13] += k3 * k1 * rVar
        newP[14] += k3 * k2 * rVar
        newP[15] += k3 * k3 * rVar

        s.p = symmetrize4(newP)

        return updateEstimate(s, rmsErrorMeters = abs(innovation))
    }

    private fun predict(s: TrackState, dt: Double) {
        if (dt <= 0.0) return

        s.x += s.vx * dt
        s.y += s.vy * dt

        // Clamp velocity to keep the filter stable in RSSI noise.
        s.vx = s.vx.coerceIn(-maxVelocity, maxVelocity)
        s.vy = s.vy.coerceIn(-maxVelocity, maxVelocity)

        // F = [[1,0,dt,0],[0,1,0,dt],[0,0,1,0],[0,0,0,1]]
        val f = doubleArrayOf(
            1.0, 0.0, dt, 0.0,
            0.0, 1.0, 0.0, dt,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0
        )

        val qPosVar = (processNoisePosition * dt).pow(2.0)
        val qVelVar = (processNoiseVelocity * dt).pow(2.0)

        val qMat = doubleArrayOf(
            qPosVar, 0.0, 0.0, 0.0,
            0.0, qPosVar, 0.0, 0.0,
            0.0, 0.0, qVelVar, 0.0,
            0.0, 0.0, 0.0, qVelVar
        )

        val fp = mul4(f, s.p)
        val fpfT = mul4(fp, transpose4(f))
        s.p = symmetrize4(add4(fpfT, qMat))
    }

    private fun updateEstimate(s: TrackState, rmsErrorMeters: Double? = null): DeviceEstimate? {
        val point = toLatLonPoint(s, s.x, s.y)

        val posSigma = sqrt(max(1e-9, (s.p[0] + s.p[5]) / 2.0))
        val sigmaScore = 1.0 / (1.0 + (posSigma / 10.0).pow(2.0))

        val err = rmsErrorMeters ?: 0.0
        val errScore = 1.0 / (1.0 + (err / 5.0).pow(2.0))

        val confidence = (0.15 + 0.85 * sigmaScore) * errScore
            .coerceIn(0.0, 1.0)

        val estimate = DeviceEstimate(
            point = point,
            confidence = confidence,
            observationCount = (s.lastEstimate?.observationCount ?: 0) + 1,
            timestampMs = s.lastUpdateMs,
            mode = EstimatorMode.EKF,
            rmsErrorMeters = rmsErrorMeters
        )

        s.lastEstimate = estimate
        return estimate
    }

    private fun toLocalMeters(s: TrackState, lat: Double, lon: Double): Pair<Double, Double> {
        val x = (lon - s.originLon) * s.metersPerDegLon
        val y = (lat - s.originLat) * s.metersPerDegLat
        return x to y
    }

    private fun toLatLonPoint(s: TrackState, x: Double, y: Double): CollisionDetector.Point {
        val lat = s.originLat + (y / s.metersPerDegLat)
        val lon = s.originLon + (x / s.metersPerDegLon)
        return CollisionDetector.Point(lat = lat, lon = lon)
    }

    private fun Double.sign(): Double = if (this < 0) -1.0 else 1.0

    private fun diag4(posVar: Double, velVar: Double): DoubleArray = doubleArrayOf(
        posVar, 0.0, 0.0, 0.0,
        0.0, posVar, 0.0, 0.0,
        0.0, 0.0, velVar, 0.0,
        0.0, 0.0, 0.0, velVar
    )

    private fun add4(a: DoubleArray, b: DoubleArray): DoubleArray =
        DoubleArray(16) { i -> a[i] + b[i] }

    private fun transpose4(m: DoubleArray): DoubleArray = doubleArrayOf(
        m[0], m[4], m[8], m[12],
        m[1], m[5], m[9], m[13],
        m[2], m[6], m[10], m[14],
        m[3], m[7], m[11], m[15]
    )

    private fun mul4(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(16)
        for (r in 0..3) {
            val r0 = r * 4
            for (c in 0..3) {
                out[r0 + c] =
                    a[r0 + 0] * b[0 * 4 + c] +
                        a[r0 + 1] * b[1 * 4 + c] +
                        a[r0 + 2] * b[2 * 4 + c] +
                        a[r0 + 3] * b[3 * 4 + c]
            }
        }
        return out
    }

    private fun symmetrize4(m: DoubleArray): DoubleArray {
        // enforce symmetry for numerical stability
        val out = m.copyOf()
        for (r in 0..3) {
            for (c in (r + 1)..3) {
                val a = out[r * 4 + c]
                val b = out[c * 4 + r]
                val avg = (a + b) / 2.0
                out[r * 4 + c] = avg
                out[c * 4 + r] = avg
            }
        }
        // clamp tiny negative variances
        out[0] = max(1e-9, out[0])
        out[5] = max(1e-9, out[5])
        out[10] = max(1e-9, out[10])
        out[15] = max(1e-9, out[15])
        return out
    }
}


