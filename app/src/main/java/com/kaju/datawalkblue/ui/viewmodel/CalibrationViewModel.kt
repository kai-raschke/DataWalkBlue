package com.kaju.datawalkblue.ui.viewmodel

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaju.datawalkblue.data.preferences.CalibrationPreferences
import com.kaju.datawalkblue.ui.screens.BluetoothDevice as UiBluetoothDevice
import com.kaju.datawalkblue.util.RssiKalmanFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

class CalibrationViewModel(
    context: Context,
    private val preferences: CalibrationPreferences
) : ViewModel() {
    private val context = context.applicationContext
    
    private val bluetoothAdapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()
    private val bluetoothLeScanner: BluetoothLeScanner? = bluetoothAdapter?.bluetoothLeScanner
    private val handler = Handler(Looper.getMainLooper())
    
    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()
    
    private val _scannedDevices = MutableStateFlow<List<UiBluetoothDevice>>(emptyList())
    val scannedDevices: StateFlow<List<UiBluetoothDevice>> = _scannedDevices.asStateFlow()
    
    private val _selectedDevice = MutableStateFlow<UiBluetoothDevice?>(null)
    val selectedDevice: StateFlow<UiBluetoothDevice?> = _selectedDevice.asStateFlow()
    
    private val _calibrationDistance = MutableStateFlow(1.0f)
    val calibrationDistance: StateFlow<Float> = _calibrationDistance.asStateFlow()
    
    // Kalman Filter parameters
    private val _kalmanProcessNoise = MutableStateFlow(preferences.kalmanProcessNoise)
    val kalmanProcessNoise: StateFlow<Double> = _kalmanProcessNoise.asStateFlow()
    
    private val _kalmanMeasurementNoise = MutableStateFlow(preferences.kalmanMeasurementNoise)
    val kalmanMeasurementNoise: StateFlow<Double> = _kalmanMeasurementNoise.asStateFlow()
    
    // Distance Estimator parameters
    private val _distanceRssiAt1m = MutableStateFlow(preferences.distanceRssiAt1m)
    val distanceRssiAt1m: StateFlow<Int> = _distanceRssiAt1m.asStateFlow()
    
    private val _distancePathLossExponent = MutableStateFlow(preferences.distancePathLossExponent)
    val distancePathLossExponent: StateFlow<Double> = _distancePathLossExponent.asStateFlow()
    
    private val _isCalibrating = MutableStateFlow(false)
    val isCalibrating: StateFlow<Boolean> = _isCalibrating.asStateFlow()
    
    private val _calibrationProgress = MutableStateFlow("")
    val calibrationProgress: StateFlow<String> = _calibrationProgress.asStateFlow()
    
    private val rssiReadings = mutableListOf<Int>()
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val rssi = result.rssi
            
            val uiDevice = UiBluetoothDevice(
                address = device.address,
                name = device.name ?: "Unknown Device",
                rssi = rssi
            )
            
            _scannedDevices.value = _scannedDevices.value.toMutableList().let { devices ->
                val existingIndex = devices.indexOfFirst { it.address == uiDevice.address }
                if (existingIndex >= 0) {
                    devices[existingIndex] = uiDevice
                } else {
                    devices.add(uiDevice)
                }
                devices.sortedByDescending { it.rssi }
            }
        }
        
        override fun onScanFailed(errorCode: Int) {
            _isScanning.value = false
        }
    }
    
    init {
        // Load saved preferences
        loadPreferences()
    }
    
    private fun loadPreferences() {
        _kalmanProcessNoise.value = preferences.kalmanProcessNoise
        _kalmanMeasurementNoise.value = preferences.kalmanMeasurementNoise
        _distanceRssiAt1m.value = preferences.distanceRssiAt1m
        _distancePathLossExponent.value = preferences.distancePathLossExponent
    }
    
    fun startScan() {
        if (!hasBluetoothPermissions()) {
            return
        }
        
        if (bluetoothAdapter?.isEnabled == false) {
            return
        }
        
        _scannedDevices.value = emptyList()
        _isScanning.value = true
        
        val scanFilters = listOf<ScanFilter>()
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        
        bluetoothLeScanner?.startScan(scanFilters, scanSettings, scanCallback)
        
        // Auto-stop after 30 seconds
        handler.postDelayed({
            stopScan()
        }, 30000)
    }
    
    fun stopScan() {
        _isScanning.value = false
        bluetoothLeScanner?.stopScan(scanCallback)
        handler.removeCallbacksAndMessages(null)
    }
    
    fun selectDevice(device: UiBluetoothDevice) {
        _selectedDevice.value = device
    }
    
    fun updateCalibrationDistance(distance: Float) {
        _calibrationDistance.value = distance
    }
    
    fun updateKalmanProcessNoise(noise: Double) {
        _kalmanProcessNoise.value = noise
        preferences.kalmanProcessNoise = noise
    }
    
    fun updateKalmanMeasurementNoise(noise: Double) {
        _kalmanMeasurementNoise.value = noise
        preferences.kalmanMeasurementNoise = noise
    }
    
    fun updateDistanceRssiAt1m(rssi: Int) {
        _distanceRssiAt1m.value = rssi
        preferences.distanceRssiAt1m = rssi
    }
    
    fun updateDistancePathLossExponent(exponent: Double) {
        _distancePathLossExponent.value = exponent
        preferences.distancePathLossExponent = exponent
    }
    
    fun calibrate() {
        val device = _selectedDevice.value ?: return
        
        viewModelScope.launch {
            _isCalibrating.value = true
            _calibrationProgress.value = "Starting calibration..."
            
            try {
                // Collect RSSI readings
                _calibrationProgress.value = "Collecting RSSI readings..."
                rssiReadings.clear()
                
                val kalmanFilter = RssiKalmanFilter(
                    processNoise = _kalmanProcessNoise.value,
                    measurementNoise = _kalmanMeasurementNoise.value
                )
                
                // Collect multiple readings
                for (i in 1..20) {
                    _calibrationProgress.value = "Reading $i/20..."
                    
                    // Find the device in current scan results
                    val currentDevice = _scannedDevices.value.find { it.address == device.address }
                    currentDevice?.let {
                        rssiReadings.add(it.rssi)
                    }
                    
                    delay(500)
                }
                
                if (rssiReadings.isEmpty()) {
                    _calibrationProgress.value = "No RSSI readings collected"
                    _isCalibrating.value = false
                    return@launch
                }
                
                // Apply Kalman filter to readings
                _calibrationProgress.value = "Processing readings..."
                val filteredReadings = rssiReadings
                    .map { kalmanFilter.filter(it.toDouble()).roundToInt() }
                    .toIntArray()
                val averageRssi = filteredReadings.average()
                
                // Calculate optimal path loss exponent
                _calibrationProgress.value = "Calculating optimal parameters..."
                val knownDistance = _calibrationDistance.value.toDouble()
                val currentRssiAt1m = _distanceRssiAt1m.value
                
                // Using the log-distance path loss formula: d = 10^((RSSI1m - RSSI) / (10 * n))
                // Solving for n: n = (RSSI1m - RSSI) / (10 * log10(d))
                val optimalPathLossExponent = if (knownDistance > 0 && averageRssi < currentRssiAt1m) {
                    (currentRssiAt1m - averageRssi) / (10 * log10(knownDistance))
                } else {
                    _distancePathLossExponent.value
                }
                
                // Clamp to reasonable range
                val clampedPathLossExponent = optimalPathLossExponent.coerceIn(1.0, 4.0)
                
                // Update parameters
                _distancePathLossExponent.value = clampedPathLossExponent
                preferences.distancePathLossExponent = clampedPathLossExponent
                
                // Also update RSSI at 1m based on the readings
                val estimatedRssiAt1m = (averageRssi + 10 * clampedPathLossExponent * log10(knownDistance)).toInt()
                _distanceRssiAt1m.value = estimatedRssiAt1m
                preferences.distanceRssiAt1m = estimatedRssiAt1m
                
                // Mark as calibrated
                preferences.isCalibrated = true
                preferences.lastCalibrationTime = System.currentTimeMillis()
                
                _calibrationProgress.value = "Calibration complete! Path loss exponent: ${String.format("%.2f", clampedPathLossExponent)}"
                
            } catch (e: Exception) {
                _calibrationProgress.value = "Calibration failed: ${e.message}"
            } finally {
                _isCalibrating.value = false
                stopScan()
            }
        }
    }
    
    fun resetToDefaults() {
        preferences.resetToDefaults()
        loadPreferences()
    }
    
    private fun hasBluetoothPermissions(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }
    
    override fun onCleared() {
        super.onCleared()
        stopScan()
    }
}
