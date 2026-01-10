package com.kaju.datawalkblue.util

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Provides a smoothed azimuth/heading in degrees [0, 360).
 *
 * Prefers [Sensor.TYPE_ROTATION_VECTOR] and falls back to accelerometer+magnetometer.
 *
 * Note: This is magnetic azimuth (not true north) unless you apply declination correction.
 */
class HeadingProvider(
    context: Context,
    private val windowSize: Int = 12
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val rotationVector: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var accelValues: FloatArray? = null
    private var magValues: FloatArray? = null

    private val recentHeadings = ArrayDeque<Float>(windowSize)

    private var listener: ((headingDegrees: Float) -> Unit)? = null

    fun start(onHeading: (headingDegrees: Float) -> Unit) {
        listener = onHeading
        recentHeadings.clear()

        if (rotationVector != null) {
            sensorManager.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_GAME)
        } else {
            // Fallback
            accelerometer?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
            magnetometer?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        }
    }

    fun stop() {
        listener = null
        sensorManager.unregisterListener(this)
        accelValues = null
        magValues = null
        recentHeadings.clear()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val heading = when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                radToDegrees360(orientationAngles[0].toDouble()).toFloat()
            }

            Sensor.TYPE_ACCELEROMETER -> {
                accelValues = event.values.clone()
                computeFallbackHeading()
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                magValues = event.values.clone()
                computeFallbackHeading()
            }

            else -> null
        } ?: return

        val smoothed = smoothCircular(heading)
        listener?.invoke(smoothed)
    }

    private fun computeFallbackHeading(): Float? {
        val a = accelValues ?: return null
        val m = magValues ?: return null
        val r = FloatArray(9)
        val i = FloatArray(9)
        val ok = SensorManager.getRotationMatrix(r, i, a, m)
        if (!ok) return null
        SensorManager.getOrientation(r, orientationAngles)
        return radToDegrees360(orientationAngles[0].toDouble()).toFloat()
    }

    private fun smoothCircular(deg: Float): Float {
        if (recentHeadings.size == windowSize) recentHeadings.removeFirst()
        recentHeadings.addLast(deg)

        var sumSin = 0.0
        var sumCos = 0.0
        for (h in recentHeadings) {
            val rad = Math.toRadians(h.toDouble())
            sumSin += sin(rad)
            sumCos += cos(rad)
        }
        val meanRad = atan2(sumSin, sumCos)
        return ((Math.toDegrees(meanRad) + 360.0) % 360.0).toFloat()
    }

    private fun radToDegrees360(rad: Double): Double {
        return (Math.toDegrees(rad) + 360.0) % 360.0
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not used for now.
    }
}

