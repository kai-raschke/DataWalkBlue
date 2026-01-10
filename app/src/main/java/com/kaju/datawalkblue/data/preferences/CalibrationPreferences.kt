package com.kaju.datawalkblue.data.preferences

import android.content.Context
import android.content.SharedPreferences

class CalibrationPreferences(context: Context) {
    private val sharedPreferences: SharedPreferences = 
        context.getSharedPreferences("calibration_preferences", Context.MODE_PRIVATE)
    
    // Kalman Filter parameters
    var kalmanProcessNoise: Double
        get() = sharedPreferences.getFloat(KEY_KALMAN_PROCESS_NOISE, DEFAULT_KALMAN_PROCESS_NOISE).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_KALMAN_PROCESS_NOISE, value.toFloat()).apply()
    
    var kalmanMeasurementNoise: Double
        get() = sharedPreferences.getFloat(KEY_KALMAN_MEASUREMENT_NOISE, DEFAULT_KALMAN_MEASUREMENT_NOISE).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_KALMAN_MEASUREMENT_NOISE, value.toFloat()).apply()

    /**
     * When enabled, RSSI filtering may adapt measurement noise at runtime from short-window variance.
     * The stored [kalmanMeasurementNoise] acts as a floor.
     */
    var autoRssiMeasurementNoise: Boolean
        get() = sharedPreferences.getBoolean(KEY_AUTO_RSSI_MEASUREMENT_NOISE, DEFAULT_AUTO_RSSI_MEASUREMENT_NOISE)
        set(value) = sharedPreferences.edit().putBoolean(KEY_AUTO_RSSI_MEASUREMENT_NOISE, value).apply()
    
    // Distance Estimator parameters
    var distanceRssiAt1m: Int
        get() = sharedPreferences.getInt(KEY_DISTANCE_RSSI_AT_1M, DEFAULT_DISTANCE_RSSI_AT_1M)
        set(value) = sharedPreferences.edit().putInt(KEY_DISTANCE_RSSI_AT_1M, value).apply()
    
    var distancePathLossExponent: Double
        get() = sharedPreferences.getFloat(KEY_DISTANCE_PATH_LOSS_EXPONENT, DEFAULT_DISTANCE_PATH_LOSS_EXPONENT).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_DISTANCE_PATH_LOSS_EXPONENT, value.toFloat()).apply()
    
    // Calibration status
    var isCalibrated: Boolean
        get() = sharedPreferences.getBoolean(KEY_IS_CALIBRATED, false)
        set(value) = sharedPreferences.edit().putBoolean(KEY_IS_CALIBRATED, value).apply()
    
    var lastCalibrationTime: Long
        get() = sharedPreferences.getLong(KEY_LAST_CALIBRATION_TIME, 0L)
        set(value) = sharedPreferences.edit().putLong(KEY_LAST_CALIBRATION_TIME, value).apply()

    var lastCalibratedMode: String
        get() = sharedPreferences.getString(KEY_LAST_CALIBRATED_MODE, DEFAULT_LAST_CALIBRATED_MODE) ?: DEFAULT_LAST_CALIBRATED_MODE
        set(value) = sharedPreferences.edit().putString(KEY_LAST_CALIBRATED_MODE, value).apply()

    // EKF parameters
    var ekfProcessNoisePosition: Double
        get() = sharedPreferences.getFloat(KEY_EKF_PROCESS_NOISE_POSITION, DEFAULT_EKF_PROCESS_NOISE_POSITION).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_EKF_PROCESS_NOISE_POSITION, value.toFloat()).apply()

    var ekfProcessNoiseVelocity: Double
        get() = sharedPreferences.getFloat(KEY_EKF_PROCESS_NOISE_VELOCITY, DEFAULT_EKF_PROCESS_NOISE_VELOCITY).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_EKF_PROCESS_NOISE_VELOCITY, value.toFloat()).apply()

    var ekfMeasurementNoise: Double
        get() = sharedPreferences.getFloat(KEY_EKF_MEASUREMENT_NOISE, DEFAULT_EKF_MEASUREMENT_NOISE).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_EKF_MEASUREMENT_NOISE, value.toFloat()).apply()

    /**
     * When enabled, EKF inflates measurement noise based on innovation statistics (helps outdoors).
     */
    var autoEkfMeasurementNoise: Boolean
        get() = sharedPreferences.getBoolean(KEY_AUTO_EKF_MEASUREMENT_NOISE, DEFAULT_AUTO_EKF_MEASUREMENT_NOISE)
        set(value) = sharedPreferences.edit().putBoolean(KEY_AUTO_EKF_MEASUREMENT_NOISE, value).apply()

    var ekfMaxVelocity: Double
        get() = sharedPreferences.getFloat(KEY_EKF_MAX_VELOCITY, DEFAULT_EKF_MAX_VELOCITY).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_EKF_MAX_VELOCITY, value.toFloat()).apply()

    // Particle filter parameters
    var particleCount: Int
        get() = sharedPreferences.getInt(KEY_PARTICLE_COUNT, DEFAULT_PARTICLE_COUNT)
        set(value) = sharedPreferences.edit().putInt(KEY_PARTICLE_COUNT, value).apply()

    var particleProcessNoise: Double
        get() = sharedPreferences.getFloat(KEY_PARTICLE_PROCESS_NOISE, DEFAULT_PARTICLE_PROCESS_NOISE).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_PARTICLE_PROCESS_NOISE, value.toFloat()).apply()

    var particleResampleThreshold: Double
        get() = sharedPreferences.getFloat(KEY_PARTICLE_RESAMPLE_THRESHOLD, DEFAULT_PARTICLE_RESAMPLE_THRESHOLD).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_PARTICLE_RESAMPLE_THRESHOLD, value.toFloat()).apply()

    var particleVelocityBound: Double
        get() = sharedPreferences.getFloat(KEY_PARTICLE_VELOCITY_BOUND, DEFAULT_PARTICLE_VELOCITY_BOUND).toDouble()
        set(value) = sharedPreferences.edit().putFloat(KEY_PARTICLE_VELOCITY_BOUND, value.toFloat()).apply()
    
    fun resetToDefaults() {
        sharedPreferences.edit().apply {
            putFloat(KEY_KALMAN_PROCESS_NOISE, DEFAULT_KALMAN_PROCESS_NOISE)
            putFloat(KEY_KALMAN_MEASUREMENT_NOISE, DEFAULT_KALMAN_MEASUREMENT_NOISE)
            putBoolean(KEY_AUTO_RSSI_MEASUREMENT_NOISE, DEFAULT_AUTO_RSSI_MEASUREMENT_NOISE)
            putInt(KEY_DISTANCE_RSSI_AT_1M, DEFAULT_DISTANCE_RSSI_AT_1M)
            putFloat(KEY_DISTANCE_PATH_LOSS_EXPONENT, DEFAULT_DISTANCE_PATH_LOSS_EXPONENT)
            putBoolean(KEY_IS_CALIBRATED, false)
            putLong(KEY_LAST_CALIBRATION_TIME, 0L)
            putString(KEY_LAST_CALIBRATED_MODE, DEFAULT_LAST_CALIBRATED_MODE)

            putFloat(KEY_EKF_PROCESS_NOISE_POSITION, DEFAULT_EKF_PROCESS_NOISE_POSITION)
            putFloat(KEY_EKF_PROCESS_NOISE_VELOCITY, DEFAULT_EKF_PROCESS_NOISE_VELOCITY)
            putFloat(KEY_EKF_MEASUREMENT_NOISE, DEFAULT_EKF_MEASUREMENT_NOISE)
            putFloat(KEY_EKF_MAX_VELOCITY, DEFAULT_EKF_MAX_VELOCITY)
            putBoolean(KEY_AUTO_EKF_MEASUREMENT_NOISE, DEFAULT_AUTO_EKF_MEASUREMENT_NOISE)

            putInt(KEY_PARTICLE_COUNT, DEFAULT_PARTICLE_COUNT)
            putFloat(KEY_PARTICLE_PROCESS_NOISE, DEFAULT_PARTICLE_PROCESS_NOISE)
            putFloat(KEY_PARTICLE_RESAMPLE_THRESHOLD, DEFAULT_PARTICLE_RESAMPLE_THRESHOLD)
            putFloat(KEY_PARTICLE_VELOCITY_BOUND, DEFAULT_PARTICLE_VELOCITY_BOUND)
        }.apply()
    }
    
    fun getAllParameters(): Map<String, Any> {
        return mapOf(
            "kalmanProcessNoise" to kalmanProcessNoise,
            "kalmanMeasurementNoise" to kalmanMeasurementNoise,
            "autoRssiMeasurementNoise" to autoRssiMeasurementNoise,
            "distanceRssiAt1m" to distanceRssiAt1m,
            "distancePathLossExponent" to distancePathLossExponent,
            "isCalibrated" to isCalibrated,
            "lastCalibrationTime" to lastCalibrationTime,
            "lastCalibratedMode" to lastCalibratedMode,
            "ekfProcessNoisePosition" to ekfProcessNoisePosition,
            "ekfProcessNoiseVelocity" to ekfProcessNoiseVelocity,
            "ekfMeasurementNoise" to ekfMeasurementNoise,
            "ekfMaxVelocity" to ekfMaxVelocity,
            "autoEkfMeasurementNoise" to autoEkfMeasurementNoise,
            "particleCount" to particleCount,
            "particleProcessNoise" to particleProcessNoise,
            "particleResampleThreshold" to particleResampleThreshold,
            "particleVelocityBound" to particleVelocityBound
        )
    }
    
    companion object {
        private const val KEY_KALMAN_PROCESS_NOISE = "kalman_process_noise"
        private const val KEY_KALMAN_MEASUREMENT_NOISE = "kalman_measurement_noise"
        private const val KEY_AUTO_RSSI_MEASUREMENT_NOISE = "auto_rssi_measurement_noise"
        private const val KEY_DISTANCE_RSSI_AT_1M = "distance_rssi_at_1m"
        private const val KEY_DISTANCE_PATH_LOSS_EXPONENT = "distance_path_loss_exponent"
        private const val KEY_IS_CALIBRATED = "is_calibrated"
        private const val KEY_LAST_CALIBRATION_TIME = "last_calibration_time"
        private const val KEY_LAST_CALIBRATED_MODE = "last_calibrated_mode"

        private const val KEY_EKF_PROCESS_NOISE_POSITION = "ekf_process_noise_position"
        private const val KEY_EKF_PROCESS_NOISE_VELOCITY = "ekf_process_noise_velocity"
        private const val KEY_EKF_MEASUREMENT_NOISE = "ekf_measurement_noise"
        private const val KEY_EKF_MAX_VELOCITY = "ekf_max_velocity"
        private const val KEY_AUTO_EKF_MEASUREMENT_NOISE = "auto_ekf_measurement_noise"

        private const val KEY_PARTICLE_COUNT = "particle_count"
        private const val KEY_PARTICLE_PROCESS_NOISE = "particle_process_noise"
        private const val KEY_PARTICLE_RESAMPLE_THRESHOLD = "particle_resample_threshold"
        private const val KEY_PARTICLE_VELOCITY_BOUND = "particle_velocity_bound"
        
        // Default values (public so UI / ViewModel can reset single parameters consistently)
        const val DEFAULT_KALMAN_PROCESS_NOISE = 0.125f
        const val DEFAULT_KALMAN_MEASUREMENT_NOISE = 4.0f
        const val DEFAULT_AUTO_RSSI_MEASUREMENT_NOISE = true
        const val DEFAULT_DISTANCE_RSSI_AT_1M = -59
        const val DEFAULT_DISTANCE_PATH_LOSS_EXPONENT = 2.0f

        const val DEFAULT_LAST_CALIBRATED_MODE = "BASELINE"

        const val DEFAULT_EKF_PROCESS_NOISE_POSITION = 1.0f
        const val DEFAULT_EKF_PROCESS_NOISE_VELOCITY = 0.5f
        const val DEFAULT_EKF_MEASUREMENT_NOISE = 5.0f
        const val DEFAULT_EKF_MAX_VELOCITY = 2.0f
        const val DEFAULT_AUTO_EKF_MEASUREMENT_NOISE = true

        const val DEFAULT_PARTICLE_COUNT = 200
        const val DEFAULT_PARTICLE_PROCESS_NOISE = 1.5f
        const val DEFAULT_PARTICLE_RESAMPLE_THRESHOLD = 0.5f
        const val DEFAULT_PARTICLE_VELOCITY_BOUND = 3.0f
    }
}
