package com.kaju.datawalkblue.util.estimation

import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Range-only particle filter for tracking a device position (and velocity) in a local tangent plane.
 *
 * State per particle: [x, y, vx, vy] in meters / meters-per-second.
 */
class ParticleDevicePositionEstimator(
    private val particleCount: Int = 250,
    private val staleResetMs: Long = 30_000L,
    private val maxDtSeconds: Double = 5.0,
    // Calibratable parameters
    private val particleProcessNoise: Double = 2.0, // m/s^2 (acceleration noise proxy)
    private val particleVelocityBound: Double = 6.0, // m/s
    private val measurementNoise: Double = 5.0, // meters (stddev)
    private val minSigmaRange: Double = 2.0, // meters
    private val relSigmaRange: Double = 0.40, // fraction of range
    private val resampleThresholdFraction: Double = 0.55
) : DevicePositionEstimator {

    private data class Particle(
        var x: Double,
        var y: Double,
        var vx: Double,
        var vy: Double,
        var w: Double
    )

    private data class TrackState(
        val originLat: Double,
        val originLon: Double,
        val metersPerDegLat: Double,
        val metersPerDegLon: Double,
        val particles: ArrayList<Particle>,
        var lastUpdateMs: Long,
        var lastEstimate: DeviceEstimate?
    )

    private val stateById = mutableMapOf<String, TrackState>()
    private val rng = Random.Default
    private val gaussian = Gaussian(rng)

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
            val particles = ArrayList<Particle>(particleCount)

            val sigmaR = max(minSigmaRange, relSigmaRange * observation.rangeMeters)
            // Sample around the measurement circle because we don't have AoA.
            for (i in 0 until particleCount) {
                val theta = rng.nextDouble(0.0, 2.0 * PI)
                val radius = max(0.5, observation.rangeMeters + gaussian.next() * (sigmaR * 1.5))
                val x = radius * cos(theta)
                val y = radius * sin(theta)
                val vx = gaussian.next() * 0.5
                val vy = gaussian.next() * 0.5
                particles.add(Particle(x, y, vx, vy, 1.0 / particleCount.toDouble()))
            }

            TrackState(
                originLat = originLat,
                originLon = originLon,
                metersPerDegLat = metersPerDegLat,
                metersPerDegLon = metersPerDegLon,
                particles = particles,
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

        // Predict + weight
        val sigmaR = max(minSigmaRange, max(measurementNoise, relSigmaRange * observation.rangeMeters)) /
            max(1e-6, observation.weight)
        val sigmaAccDt = particleProcessNoise * sqrt(dt.coerceAtLeast(1e-6))

        var wSum = 0.0
        for (p in s.particles) {
            // Constant-velocity with random acceleration
            val ax = gaussian.next() * sigmaAccDt
            val ay = gaussian.next() * sigmaAccDt
            p.vx = (p.vx + ax).coerceIn(-particleVelocityBound, particleVelocityBound)
            p.vy = (p.vy + ay).coerceIn(-particleVelocityBound, particleVelocityBound)

            p.x += p.vx * dt
            p.y += p.vy * dt

            val dx = p.x - xp
            val dy = p.y - yp
            val pred = sqrt(max(1e-9, dx * dx + dy * dy))
            val res = observation.rangeMeters - pred

            // Heavy-tailed (Cauchy-like) likelihood
            val scaled = res / sigmaR
            val likelihood = 1.0 / (1.0 + scaled * scaled)

            p.w *= likelihood
            wSum += p.w
        }

        if (!wSum.isFinite() || wSum <= 0.0) {
            // Reset weights if we degenerated.
            val uniform = 1.0 / particleCount.toDouble()
            for (p in s.particles) p.w = uniform
        } else {
            for (p in s.particles) p.w /= wSum
        }

        // Resample if needed
        val neff = effectiveSampleSize(s.particles)
        if (neff < particleCount.toDouble() * resampleThresholdFraction) {
            systematicResample(s.particles)
        }

        // Estimate from weighted mean
        val (mx, my) = weightedMeanXY(s.particles)
        val (varx, vary) = weightedVarXY(s.particles, mx, my)

        val point = toLatLonPoint(s, mx, my)

        val spread = sqrt(max(1e-9, (varx + vary) / 2.0))
        val spreadScore = 1.0 / (1.0 + (spread / 10.0).pow(2.0))

        // Use a cheap residual proxy: compare mean-predicted range vs measured range
        val mdx = mx - xp
        val mdy = my - yp
        val meanRange = sqrt(max(1e-9, mdx * mdx + mdy * mdy))
        val err = abs(observation.rangeMeters - meanRange)
        val errScore = 1.0 / (1.0 + (err / 5.0).pow(2.0))

        val confidence = (0.15 + 0.85 * spreadScore) * errScore
            .coerceIn(0.0, 1.0)

        val estimate = DeviceEstimate(
            point = point,
            confidence = confidence,
            observationCount = (s.lastEstimate?.observationCount ?: 0) + 1,
            timestampMs = observation.timestampMs,
            mode = EstimatorMode.PARTICLE,
            rmsErrorMeters = err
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

    private fun effectiveSampleSize(particles: List<Particle>): Double {
        var sumSq = 0.0
        for (p in particles) sumSq += p.w * p.w
        return if (sumSq <= 0.0 || !sumSq.isFinite()) 0.0 else 1.0 / sumSq
    }

    private fun weightedMeanXY(particles: List<Particle>): Pair<Double, Double> {
        var mx = 0.0
        var my = 0.0
        for (p in particles) {
            mx += p.x * p.w
            my += p.y * p.w
        }
        return mx to my
    }

    private fun weightedVarXY(particles: List<Particle>, mx: Double, my: Double): Pair<Double, Double> {
        var vx = 0.0
        var vy = 0.0
        for (p in particles) {
            val dx = p.x - mx
            val dy = p.y - my
            vx += p.w * dx * dx
            vy += p.w * dy * dy
        }
        return vx to vy
    }

    private fun systematicResample(particles: ArrayList<Particle>) {
        val n = particles.size
        val cdf = DoubleArray(n)
        var sum = 0.0
        for (i in 0 until n) {
            sum += particles[i].w
            cdf[i] = sum
        }
        if (sum <= 0.0 || !sum.isFinite()) {
            val uniform = 1.0 / n.toDouble()
            for (p in particles) p.w = uniform
            return
        }
        for (i in 0 until n) cdf[i] /= sum

        val step = 1.0 / n.toDouble()
        var u = rng.nextDouble(0.0, step)
        var idx = 0

        val newParticles = ArrayList<Particle>(n)
        for (i in 0 until n) {
            while (idx < n - 1 && u > cdf[idx]) idx++
            val src = particles[idx]
            newParticles.add(Particle(src.x, src.y, src.vx, src.vy, step))
            u += step
        }

        particles.clear()
        particles.addAll(newParticles)
    }

    private class Gaussian(private val rng: Random) {
        private var hasSpare = false
        private var spare = 0.0

        fun next(): Double {
            if (hasSpare) {
                hasSpare = false
                return spare
            }

            var u: Double
            var v: Double
            var s: Double
            do {
                u = rng.nextDouble(-1.0, 1.0)
                v = rng.nextDouble(-1.0, 1.0)
                s = u * u + v * v
            } while (s >= 1.0 || s <= 1e-12)

            val mul = sqrt(-2.0 * kotlin.math.ln(s) / s)
            spare = v * mul
            hasSpare = true
            return u * mul
        }
    }
}


