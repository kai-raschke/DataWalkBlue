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
    
    fun resetToDefaults() {
        sharedPreferences.edit().apply {
            putFloat(KEY_KALMAN_PROCESS_NOISE, DEFAULT_KALMAN_PROCESS_NOISE)
            putFloat(KEY_KALMAN_MEASUREMENT_NOISE, DEFAULT_KALMAN_MEASUREMENT_NOISE)
            putInt(KEY_DISTANCE_RSSI_AT_1M, DEFAULT_DISTANCE_RSSI_AT_1M)
            putFloat(KEY_DISTANCE_PATH_LOSS_EXPONENT, DEFAULT_DISTANCE_PATH_LOSS_EXPONENT)
            putBoolean(KEY_IS_CALIBRATED, false)
            putLong(KEY_LAST_CALIBRATION_TIME, 0L)
        }.apply()
    }
    
    fun getAllParameters(): Map<String, Any> {
        return mapOf(
            "kalmanProcessNoise" to kalmanProcessNoise,
            "kalmanMeasurementNoise" to kalmanMeasurementNoise,
            "distanceRssiAt1m" to distanceRssiAt1m,
            "distancePathLossExponent" to distancePathLossExponent,
            "isCalibrated" to isCalibrated,
            "lastCalibrationTime" to lastCalibrationTime
        )
    }
    
    companion object {
        private const val KEY_KALMAN_PROCESS_NOISE = "kalman_process_noise"
        private const val KEY_KALMAN_MEASUREMENT_NOISE = "kalman_measurement_noise"
        private const val KEY_DISTANCE_RSSI_AT_1M = "distance_rssi_at_1m"
        private const val KEY_DISTANCE_PATH_LOSS_EXPONENT = "distance_path_loss_exponent"
        private const val KEY_IS_CALIBRATED = "is_calibrated"
        private const val KEY_LAST_CALIBRATION_TIME = "last_calibration_time"
        
        // Default values
        private const val DEFAULT_KALMAN_PROCESS_NOISE = 0.125f
        private const val DEFAULT_KALMAN_MEASUREMENT_NOISE = 4.0f
        private const val DEFAULT_DISTANCE_RSSI_AT_1M = -59
        private const val DEFAULT_DISTANCE_PATH_LOSS_EXPONENT = 2.0f
    }
}
