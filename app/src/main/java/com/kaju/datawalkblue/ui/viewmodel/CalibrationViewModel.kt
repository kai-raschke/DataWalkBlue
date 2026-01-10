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
import com.kaju.datawalkblue.data.preferences.EstimationPreferences
import com.kaju.datawalkblue.ui.screens.BluetoothDevice as UiBluetoothDevice
import com.kaju.datawalkblue.util.EstimatorMode
import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.GeoUtils
import com.kaju.datawalkblue.util.RssiKalmanFilter
import com.kaju.datawalkblue.util.DistanceEstimator
import com.kaju.datawalkblue.util.estimation.BaselineDevicePositionEstimator
import com.kaju.datawalkblue.util.estimation.DeviceEstimate
import com.kaju.datawalkblue.util.estimation.DeviceRangeObservation
import com.kaju.datawalkblue.util.estimation.EkfDevicePositionEstimator
import com.kaju.datawalkblue.util.estimation.ParticleDevicePositionEstimator
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

class CalibrationViewModel(
    context: Context,
    private val preferences: CalibrationPreferences,
    private val estimationPreferences: EstimationPreferences
) : ViewModel() {
    private val context = context.applicationContext
    
    private val bluetoothAdapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()
    private val bluetoothLeScanner: BluetoothLeScanner? = bluetoothAdapter?.bluetoothLeScanner
    private val handler = Handler(Looper.getMainLooper())
    private val fusedLocationClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(this.context)
    
    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _isLiveTracking = MutableStateFlow(false)
    val isLiveTracking: StateFlow<Boolean> = _isLiveTracking.asStateFlow()

    // Distinguish UI-driven discovery scan vs background scan for live tracking.
    // - Discovery scan: clears/refreshes list, can add new devices, auto-stops after a short time.
    // - Live scan: keeps list stable; only updates RSSI/names for already-listed devices.
    private var discoveryScanActive: Boolean = false
    private var liveScanActive: Boolean = false
    private var bleScanRunning: Boolean = false
    
    private val _scannedDevices = MutableStateFlow<List<UiBluetoothDevice>>(emptyList())
    val scannedDevices: StateFlow<List<UiBluetoothDevice>> = _scannedDevices.asStateFlow()
    
    private val _selectedDevice = MutableStateFlow<UiBluetoothDevice?>(null)
    val selectedDevice: StateFlow<UiBluetoothDevice?> = _selectedDevice.asStateFlow()

    private val _selectedMode = MutableStateFlow(estimationPreferences.estimatorMode)
    val selectedMode: StateFlow<EstimatorMode> = _selectedMode.asStateFlow()

    data class PhoneLocation(
        val lat: Double,
        val lon: Double,
        val accuracyMeters: Float? = null,
        val timestampMs: Long = System.currentTimeMillis()
    )

    private val _phoneLocation = MutableStateFlow<PhoneLocation?>(null)
    val phoneLocation: StateFlow<PhoneLocation?> = _phoneLocation.asStateFlow()
    
    private val _calibrationDistance = MutableStateFlow(1.0f)
    val calibrationDistance: StateFlow<Float> = _calibrationDistance.asStateFlow()
    
    // Kalman Filter parameters
    private val _kalmanProcessNoise = MutableStateFlow(preferences.kalmanProcessNoise)
    val kalmanProcessNoise: StateFlow<Double> = _kalmanProcessNoise.asStateFlow()
    
    private val _kalmanMeasurementNoise = MutableStateFlow(preferences.kalmanMeasurementNoise)
    val kalmanMeasurementNoise: StateFlow<Double> = _kalmanMeasurementNoise.asStateFlow()

    private val _autoRssiMeasurementNoise = MutableStateFlow(preferences.autoRssiMeasurementNoise)
    val autoRssiMeasurementNoise: StateFlow<Boolean> = _autoRssiMeasurementNoise.asStateFlow()
    
    // Distance Estimator parameters
    private val _distanceRssiAt1m = MutableStateFlow(preferences.distanceRssiAt1m)
    val distanceRssiAt1m: StateFlow<Int> = _distanceRssiAt1m.asStateFlow()
    
    private val _distancePathLossExponent = MutableStateFlow(preferences.distancePathLossExponent)
    val distancePathLossExponent: StateFlow<Double> = _distancePathLossExponent.asStateFlow()

    // EKF parameters
    private val _ekfProcessNoisePosition = MutableStateFlow(preferences.ekfProcessNoisePosition)
    val ekfProcessNoisePosition: StateFlow<Double> = _ekfProcessNoisePosition.asStateFlow()

    private val _ekfProcessNoiseVelocity = MutableStateFlow(preferences.ekfProcessNoiseVelocity)
    val ekfProcessNoiseVelocity: StateFlow<Double> = _ekfProcessNoiseVelocity.asStateFlow()

    private val _ekfMeasurementNoise = MutableStateFlow(preferences.ekfMeasurementNoise)
    val ekfMeasurementNoise: StateFlow<Double> = _ekfMeasurementNoise.asStateFlow()

    private val _autoEkfMeasurementNoise = MutableStateFlow(preferences.autoEkfMeasurementNoise)
    val autoEkfMeasurementNoise: StateFlow<Boolean> = _autoEkfMeasurementNoise.asStateFlow()

    private val _ekfMaxVelocity = MutableStateFlow(preferences.ekfMaxVelocity)
    val ekfMaxVelocity: StateFlow<Double> = _ekfMaxVelocity.asStateFlow()

    // Particle parameters
    private val _particleCount = MutableStateFlow(preferences.particleCount)
    val particleCount: StateFlow<Int> = _particleCount.asStateFlow()

    private val _particleProcessNoise = MutableStateFlow(preferences.particleProcessNoise)
    val particleProcessNoise: StateFlow<Double> = _particleProcessNoise.asStateFlow()

    private val _particleResampleThreshold = MutableStateFlow(preferences.particleResampleThreshold)
    val particleResampleThreshold: StateFlow<Double> = _particleResampleThreshold.asStateFlow()

    private val _particleVelocityBound = MutableStateFlow(preferences.particleVelocityBound)
    val particleVelocityBound: StateFlow<Double> = _particleVelocityBound.asStateFlow()

    private val _baselineEstimate = MutableStateFlow<DeviceEstimate?>(null)
    val baselineEstimate: StateFlow<DeviceEstimate?> = _baselineEstimate.asStateFlow()

    private val _ekfEstimate = MutableStateFlow<DeviceEstimate?>(null)
    val ekfEstimate: StateFlow<DeviceEstimate?> = _ekfEstimate.asStateFlow()

    private val _particleEstimate = MutableStateFlow<DeviceEstimate?>(null)
    val particleEstimate: StateFlow<DeviceEstimate?> = _particleEstimate.asStateFlow()

    data class EstimatorMetrics(
        val mode: EstimatorMode,
        val distanceMeters: Double?,
        val bearingDegrees: Double?,
        val confidence: Double?,
        val rmsErrorMeters: Double?
    )

    private val _metrics = MutableStateFlow<List<EstimatorMetrics>>(emptyList())
    val metrics: StateFlow<List<EstimatorMetrics>> = _metrics.asStateFlow()
    
    private val _isCalibrating = MutableStateFlow(false)
    val isCalibrating: StateFlow<Boolean> = _isCalibrating.asStateFlow()
    
    private val _calibrationProgress = MutableStateFlow("")
    val calibrationProgress: StateFlow<String> = _calibrationProgress.asStateFlow()

    // --- Wizard state ---
    private val _isWizardRunning = MutableStateFlow(false)
    val isWizardRunning: StateFlow<Boolean> = _isWizardRunning.asStateFlow()

    private val _isWizardPaused = MutableStateFlow(false)
    val isWizardPaused: StateFlow<Boolean> = _isWizardPaused.asStateFlow()

    private val _wizardMode = MutableStateFlow<EstimatorMode?>(null)
    val wizardMode: StateFlow<EstimatorMode?> = _wizardMode.asStateFlow()

    private val _wizardTrialIndex = MutableStateFlow(0)
    val wizardTrialIndex: StateFlow<Int> = _wizardTrialIndex.asStateFlow()

    private val _wizardTrialCount = MutableStateFlow(0)
    val wizardTrialCount: StateFlow<Int> = _wizardTrialCount.asStateFlow()

    private val _wizardStatus = MutableStateFlow("")
    val wizardStatus: StateFlow<String> = _wizardStatus.asStateFlow()

    data class WizardScore(
        val normalized: Double,
        val meanPositionErrorM: Double,
        val meanRangeErrorM: Double,
        val stdRangeErrorM: Double,
        val sampleCount: Int
    )

    data class WizardTrialResult(
        val candidateLabel: String,
        val score: WizardScore
    )

    private val _wizardCurrentCandidateLabel = MutableStateFlow<String?>(null)
    val wizardCurrentCandidateLabel: StateFlow<String?> = _wizardCurrentCandidateLabel.asStateFlow()

    private val _wizardBest = MutableStateFlow<WizardTrialResult?>(null)
    val wizardBest: StateFlow<WizardTrialResult?> = _wizardBest.asStateFlow()

    private val _wizardLast = MutableStateFlow<WizardTrialResult?>(null)
    val wizardLast: StateFlow<WizardTrialResult?> = _wizardLast.asStateFlow()

    private var wizardStopRequested: Boolean = false
    private var wizardCollecting: Boolean = false
    private val wizardLock = Any()
    private var wizardTruthPoint: CollisionDetector.Point? = null
    private var wizardCompassBearing: Float = 0f
    private val wizardSamples = ArrayList<WizardSample>(256)
    
    private val rssiReadings = mutableListOf<Int>()
    private val liveRssiWindow = ArrayDeque<Double>()

    private var selectedRssiFilter: RssiKalmanFilter? = null
    private var baselineEstimator: BaselineDevicePositionEstimator? = null
    private var ekfEstimator: EkfDevicePositionEstimator? = null
    private var particleEstimator: ParticleDevicePositionEstimator? = null

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            _phoneLocation.value = PhoneLocation(
                lat = loc.latitude,
                lon = loc.longitude,
                accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else null,
                timestampMs = System.currentTimeMillis()
            )
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val rssi = result.rssi

            val advName = result.scanRecord?.deviceName
            val resolvedName = device.name ?: advName ?: "Unknown Device"

            val uiDevice = UiBluetoothDevice(
                address = device.address,
                name = resolvedName,
                rssi = rssi
            )

            _scannedDevices.value = _scannedDevices.value.toMutableList().let { devices ->
                val existingIndex = devices.indexOfFirst { it.address == uiDevice.address }
                when {
                    existingIndex >= 0 -> {
                        // Always update known devices (RSSI and name).
                        devices[existingIndex] = uiDevice
                    }
                    discoveryScanActive -> {
                        // Only discovery scan is allowed to add new devices to the list.
                        devices.add(uiDevice)
                    }
                    else -> {
                        // Live scan should not add new devices (keeps list stable for selection).
                    }
                }
                devices
            }

            val selected = _selectedDevice.value
            val phone = _phoneLocation.value
            if (selected != null && phone != null && selected.address == uiDevice.address && _isLiveTracking.value) {
                onSelectedDeviceRssi(phone, rssi, result.txPower)
            }
        }
        
        override fun onScanFailed(errorCode: Int) {
            discoveryScanActive = false
            liveScanActive = false
            bleScanRunning = false
            _isScanning.value = false
            _isLiveTracking.value = false
        }
    }
    
    init {
        // Load saved preferences
        loadPreferences()
    }
    
    private fun loadPreferences() {
        _kalmanProcessNoise.value = preferences.kalmanProcessNoise
        _kalmanMeasurementNoise.value = preferences.kalmanMeasurementNoise
        _autoRssiMeasurementNoise.value = preferences.autoRssiMeasurementNoise
        _distanceRssiAt1m.value = preferences.distanceRssiAt1m
        _distancePathLossExponent.value = preferences.distancePathLossExponent

        _ekfProcessNoisePosition.value = preferences.ekfProcessNoisePosition
        _ekfProcessNoiseVelocity.value = preferences.ekfProcessNoiseVelocity
        _ekfMeasurementNoise.value = preferences.ekfMeasurementNoise
        _ekfMaxVelocity.value = preferences.ekfMaxVelocity
        _autoEkfMeasurementNoise.value = preferences.autoEkfMeasurementNoise

        _particleCount.value = preferences.particleCount
        _particleProcessNoise.value = preferences.particleProcessNoise
        _particleResampleThreshold.value = preferences.particleResampleThreshold
        _particleVelocityBound.value = preferences.particleVelocityBound
    }

    private fun updateBleScanState() {
        if (!hasBluetoothPermissions()) return
        if (bluetoothAdapter?.isEnabled == false) return

        val shouldRun = discoveryScanActive || liveScanActive
        if (shouldRun && !bleScanRunning) {
            val scanFilters = listOf<ScanFilter>()
            val scanSettings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            bluetoothLeScanner?.startScan(scanFilters, scanSettings, scanCallback)
            bleScanRunning = true
        } else if (!shouldRun && bleScanRunning) {
            bluetoothLeScanner?.stopScan(scanCallback)
            bleScanRunning = false
        }
    }

    private fun startDiscoveryScanInternal(clearExisting: Boolean) {
        if (!hasBluetoothPermissions()) {
            return
        }
        
        if (bluetoothAdapter?.isEnabled == false) {
            return
        }

        if (clearExisting) {
            _scannedDevices.value = emptyList()
        }

        discoveryScanActive = true
        _isScanning.value = true
        updateBleScanState()

        // Auto-stop after 15 seconds (discovery scan only).
        handler.postDelayed({ stopScan() }, 15_000L)
    }

    /** UI discovery scan: clears list, runs briefly. */
    fun startScan() {
        // Discovery scan is the UI "Start Scan" flow: clear + refresh + allow new devices.
        handler.removeCallbacksAndMessages(null)
        startDiscoveryScanInternal(clearExisting = true)
    }
    
    fun stopScan() {
        discoveryScanActive = false
        _isScanning.value = false
        handler.removeCallbacksAndMessages(null)
        updateBleScanState()
    }

    fun startLiveTracking() {
        if (!hasBluetoothPermissions() || !hasAnyLocationPermission()) return
        _isLiveTracking.value = true
        startLocationUpdates()
        liveScanActive = true
        updateBleScanState()
    }

    fun stopLiveTracking() {
        _isLiveTracking.value = false
        stopLocationUpdates()
        liveScanActive = false
        updateBleScanState()
    }
    
    fun selectDevice(device: UiBluetoothDevice) {
        _selectedDevice.value = device
        resetEstimators()
    }
    
    fun updateCalibrationDistance(distance: Float) {
        _calibrationDistance.value = distance
    }
    
    fun updateKalmanProcessNoise(noise: Double) {
        _kalmanProcessNoise.value = noise
        preferences.kalmanProcessNoise = noise
        resetRssiFilter()
    }
    
    fun updateKalmanMeasurementNoise(noise: Double) {
        _kalmanMeasurementNoise.value = noise
        preferences.kalmanMeasurementNoise = noise
        resetRssiFilter()
    }

    fun updateAutoRssiMeasurementNoise(enabled: Boolean) {
        _autoRssiMeasurementNoise.value = enabled
        preferences.autoRssiMeasurementNoise = enabled
        resetRssiFilter()
    }
    
    fun updateDistanceRssiAt1m(rssi: Int) {
        _distanceRssiAt1m.value = rssi
        preferences.distanceRssiAt1m = rssi
    }
    
    fun updateDistancePathLossExponent(exponent: Double) {
        _distancePathLossExponent.value = exponent
        preferences.distancePathLossExponent = exponent
    }

    fun updateSelectedMode(mode: EstimatorMode) {
        if (_selectedMode.value == mode) return
        _selectedMode.value = mode
        estimationPreferences.estimatorMode = mode
    }

    fun updateEkfProcessNoisePosition(value: Double) {
        _ekfProcessNoisePosition.value = value
        preferences.ekfProcessNoisePosition = value
        resetEstimators()
    }

    fun updateEkfProcessNoiseVelocity(value: Double) {
        _ekfProcessNoiseVelocity.value = value
        preferences.ekfProcessNoiseVelocity = value
        resetEstimators()
    }

    fun updateEkfMeasurementNoise(value: Double) {
        _ekfMeasurementNoise.value = value
        preferences.ekfMeasurementNoise = value
        resetEstimators()
    }

    fun updateAutoEkfMeasurementNoise(enabled: Boolean) {
        _autoEkfMeasurementNoise.value = enabled
        preferences.autoEkfMeasurementNoise = enabled
        resetEstimators()
    }

    fun updateEkfMaxVelocity(value: Double) {
        _ekfMaxVelocity.value = value
        preferences.ekfMaxVelocity = value
        resetEstimators()
    }

    fun updateParticleCount(value: Int) {
        _particleCount.value = value
        preferences.particleCount = value
        resetEstimators()
    }

    fun updateParticleProcessNoise(value: Double) {
        _particleProcessNoise.value = value
        preferences.particleProcessNoise = value
        resetEstimators()
    }

    fun updateParticleResampleThreshold(value: Double) {
        _particleResampleThreshold.value = value
        preferences.particleResampleThreshold = value
        resetEstimators()
    }

    fun updateParticleVelocityBound(value: Double) {
        _particleVelocityBound.value = value
        preferences.particleVelocityBound = value
        resetEstimators()
    }

    private fun resetRssiFilter() {
        selectedRssiFilter = RssiKalmanFilter(
            processNoise = _kalmanProcessNoise.value,
            measurementNoise = _kalmanMeasurementNoise.value
        )
        liveRssiWindow.clear()
    }

    private fun resetEstimators() {
        _baselineEstimate.value = null
        _ekfEstimate.value = null
        _particleEstimate.value = null
        _metrics.value = emptyList()

        resetRssiFilter()

        baselineEstimator = BaselineDevicePositionEstimator()
        ekfEstimator = EkfDevicePositionEstimator(
            processNoisePosition = _ekfProcessNoisePosition.value,
            processNoiseVelocity = _ekfProcessNoiseVelocity.value,
            measurementNoise = _ekfMeasurementNoise.value,
            maxVelocity = _ekfMaxVelocity.value,
            adaptiveNoiseAlpha = if (_autoEkfMeasurementNoise.value) 0.10 else 0.0,
            adaptiveNoiseClamp = if (_autoEkfMeasurementNoise.value) 2.5 else 1.0
        )
        particleEstimator = ParticleDevicePositionEstimator(
            particleCount = _particleCount.value,
            particleProcessNoise = _particleProcessNoise.value,
            particleVelocityBound = _particleVelocityBound.value,
            resampleThresholdFraction = _particleResampleThreshold.value
        )
    }

    private fun onSelectedDeviceRssi(phone: PhoneLocation, rssi: Int, txPower: Int) {
        val filter = selectedRssiFilter ?: run {
            resetRssiFilter()
            selectedRssiFilter!!
        }
        val adaptiveR = if (_autoRssiMeasurementNoise.value) {
            // Estimate RSSI variance from a short window; treat stored measurement noise as a floor.
            liveRssiWindow.addLast(rssi.toDouble())
            while (liveRssiWindow.size > 12) liveRssiWindow.removeFirst()

            if (liveRssiWindow.size >= 6) {
                val mean = liveRssiWindow.average()
                var sumSq = 0.0
                for (v in liveRssiWindow) {
                    val d = v - mean
                    sumSq += d * d
                }
                val varDb = (sumSq / liveRssiWindow.size.toDouble()).coerceAtLeast(0.0)
                max(_kalmanMeasurementNoise.value, varDb)
            } else null
        } else null

        val filteredRssi = filter.filter(rssi.toDouble(), measurementNoiseOverride = adaptiveR)
        val distance = DistanceEstimator.estimateDistance(
            rssi = filteredRssi.roundToInt(),
            txPower = txPower.takeIf { it != ScanResult.TX_POWER_NOT_PRESENT },
            rssiAt1m = _distanceRssiAt1m.value,
            pathLossExponent = _distancePathLossExponent.value
        )
        if (!distance.isFinite() || distance <= 0.0) return

        val deviceId = _selectedDevice.value?.address ?: return
        val obs = DeviceRangeObservation(
            phoneLat = phone.lat,
            phoneLon = phone.lon,
            rangeMeters = distance,
            timestampMs = System.currentTimeMillis(),
            weight = 1.0
        )

        val b = baselineEstimator?.update(deviceId, obs)
        val e = ekfEstimator?.update(deviceId, obs)
        val p = particleEstimator?.update(deviceId, obs)

        _baselineEstimate.value = b
        _ekfEstimate.value = e
        _particleEstimate.value = p

        _metrics.value = listOf(
            metricsFor(EstimatorMode.BASELINE, phone, b),
            metricsFor(EstimatorMode.EKF, phone, e),
            metricsFor(EstimatorMode.PARTICLE, phone, p)
        )

        // Wizard sample capture (thread-safe)
        if (_isWizardRunning.value && wizardCollecting) {
            synchronized(wizardLock) {
                wizardSamples.add(
                    WizardSample(
                        timestampMs = System.currentTimeMillis(),
                        phone = phone,
                        baseline = b,
                        ekf = e,
                        particle = p
                    )
                )
            }
        }
    }

    private fun metricsFor(mode: EstimatorMode, phone: PhoneLocation, estimate: DeviceEstimate?): EstimatorMetrics {
        if (estimate == null) {
            return EstimatorMetrics(mode, null, null, null, null)
        }
        val dist = GeoUtils.distanceMeters(phone.lat, phone.lon, estimate.point.lat, estimate.point.lon)
        val bearing = GeoUtils.bearingDegrees(phone.lat, phone.lon, estimate.point.lat, estimate.point.lon)
        return EstimatorMetrics(
            mode = mode,
            distanceMeters = dist,
            bearingDegrees = bearing,
            confidence = estimate.confidence,
            rmsErrorMeters = estimate.rmsErrorMeters
        )
    }

    private fun startLocationUpdates() {
        if (!hasAnyLocationPermission()) return
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .build()
        try {
            fusedLocationClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        } catch (_: SecurityException) {
        }
    }

    private fun stopLocationUpdates() {
        fusedLocationClient.removeLocationUpdates(locationCallback)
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
                
                // Robustly reject outliers, then filter + summarize.
                _calibrationProgress.value = "Processing readings..."
                val cleaned = rejectOutlierRssi(rssiReadings.map { it.toDouble() })
                if (cleaned.isEmpty()) {
                    _calibrationProgress.value = "Too many outliers; try again"
                    _isCalibrating.value = false
                    return@launch
                }

                val filteredReadings = cleaned
                    .map { kalmanFilter.filter(it).roundToInt() }
                    .toIntArray()

                val averageRssi = filteredReadings.average()
                val rssiStd = cleaned.stdDev()
                val gpsAcc = _phoneLocation.value?.accuracyMeters?.toDouble()
                val quality = calibrationQualityScore(rssiStd, gpsAcc)
                
                val knownDistance = _calibrationDistance.value.toDouble()
                val currentRssiAt1m = _distanceRssiAt1m.value

                when (_selectedMode.value) {
                    EstimatorMode.BASELINE -> {
                        // Calculate optimal path loss exponent
                        _calibrationProgress.value = "Calculating optimal parameters..."
                        val optimalPathLossExponent = if (knownDistance > 0 && averageRssi < currentRssiAt1m) {
                            (currentRssiAt1m - averageRssi) / (10 * log10(knownDistance))
                        } else {
                            _distancePathLossExponent.value
                        }

                        val clampedPathLossExponent = optimalPathLossExponent.coerceIn(1.0, 4.0)

                        _distancePathLossExponent.value = clampedPathLossExponent
                        preferences.distancePathLossExponent = clampedPathLossExponent

                        val estimatedRssiAt1m = (averageRssi + 10 * clampedPathLossExponent * log10(knownDistance)).toInt()
                        _distanceRssiAt1m.value = estimatedRssiAt1m
                        preferences.distanceRssiAt1m = estimatedRssiAt1m

                        preferences.lastCalibratedMode = EstimatorMode.BASELINE.name
                        // Optionally nudge the RSSI measurement noise floor from observed RSSI variance.
                        if (_autoRssiMeasurementNoise.value) {
                            val varDb = (rssiStd * rssiStd).coerceIn(0.1, 10.0)
                            _kalmanMeasurementNoise.value = max(_kalmanMeasurementNoise.value, varDb)
                            preferences.kalmanMeasurementNoise = _kalmanMeasurementNoise.value
                        }

                        _calibrationProgress.value = buildString {
                            append("Calibration complete (Baseline)! ")
                            append("PLE: ").append(String.format("%.2f", clampedPathLossExponent))
                            append("  Quality: ").append(String.format("%.0f%%", quality * 100.0))
                        }
                    }

                    EstimatorMode.EKF -> {
                        _calibrationProgress.value = "Calibrating EKF measurement noise..."
                        val residuals = filteredReadings.map { rssiInt ->
                            val d = DistanceEstimator.estimateDistance(
                                rssi = rssiInt,
                                txPower = null,
                                rssiAt1m = _distanceRssiAt1m.value,
                                pathLossExponent = _distancePathLossExponent.value
                            )
                            (d - knownDistance)
                        }.filter { it.isFinite() }

                        val std = residuals.stdDev().coerceIn(1.0, 25.0)
                        _ekfMeasurementNoise.value = std
                        preferences.ekfMeasurementNoise = std
                        preferences.lastCalibratedMode = EstimatorMode.EKF.name
                        _calibrationProgress.value =
                            "Calibration complete (EKF)! Measurement noise: ${String.format("%.2f", std)}m  Quality: ${String.format("%.0f%%", quality * 100.0)}"
                    }

                    EstimatorMode.PARTICLE -> {
                        _calibrationProgress.value = "Calibrating Particle filter parameters..."
                        val residuals = filteredReadings.map { rssiInt ->
                            val d = DistanceEstimator.estimateDistance(
                                rssi = rssiInt,
                                txPower = null,
                                rssiAt1m = _distanceRssiAt1m.value,
                                pathLossExponent = _distancePathLossExponent.value
                            )
                            (d - knownDistance)
                        }.filter { it.isFinite() }

                        val std = residuals.stdDev().coerceIn(1.0, 25.0)
                        // Heuristic: higher noise -> higher process noise to avoid overconfidence
                        val proc = (std / 2.5).coerceIn(0.5, 6.0)
                        _particleProcessNoise.value = proc
                        preferences.particleProcessNoise = proc
                        preferences.lastCalibratedMode = EstimatorMode.PARTICLE.name
                        _calibrationProgress.value =
                            "Calibration complete (Particle)! Process noise: ${String.format("%.2f", proc)}  Quality: ${String.format("%.0f%%", quality * 100.0)}"
                    }
                }
                
                // Mark as calibrated
                preferences.isCalibrated = true
                preferences.lastCalibrationTime = System.currentTimeMillis()
                resetEstimators()
                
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
        resetEstimators()
    }

    // ---------------------------
    // Wizard public API
    // ---------------------------
    fun startWizard(compassBearing: Float) {
        if (_isCalibrating.value || _isWizardRunning.value) return
        val device = _selectedDevice.value ?: return
        wizardStopRequested = false
        wizardCompassBearing = compassBearing
        _wizardBest.value = null
        _wizardLast.value = null
        _wizardTrialIndex.value = 0
        _wizardTrialCount.value = 0
        _wizardStatus.value = "Starting wizard..."
        _wizardCurrentCandidateLabel.value = null
        _isWizardPaused.value = false
        _isWizardRunning.value = true

        // Ensure live updates for samples
        startLiveTracking()
        if (!_isScanning.value) startScan()

        viewModelScope.launch {
            try {
                runWizard(deviceId = device.address)
            } finally {
                wizardCollecting = false
                _wizardCurrentCandidateLabel.value = null
                _wizardMode.value = null
                _isWizardRunning.value = false
                _isWizardPaused.value = false
            }
        }
    }

    fun pauseWizard(paused: Boolean) {
        if (!_isWizardRunning.value) return
        _isWizardPaused.value = paused
        _wizardStatus.value = if (paused) "Paused" else "Resuming..."
    }

    fun stopWizard() {
        wizardStopRequested = true
        _wizardStatus.value = "Stopping..."
        wizardCollecting = false
    }

    // ---------------------------
    // Wizard internals
    // ---------------------------
    private data class WizardSample(
        val timestampMs: Long,
        val phone: PhoneLocation,
        val baseline: DeviceEstimate?,
        val ekf: DeviceEstimate?,
        val particle: DeviceEstimate?
    )

    private sealed class WizardCandidate(val label: String, val mode: EstimatorMode) {
        data class Baseline(
            val kalmanProcessNoise: Double,
            val kalmanMeasurementNoise: Double,
            val autoRssiMeasurementNoise: Boolean,
            val distanceRssiAt1m: Int,
            val distancePathLossExponent: Double,
            val candidateLabel: String
        ) : WizardCandidate(candidateLabel, EstimatorMode.BASELINE)

        data class Ekf(
            val processNoisePosition: Double,
            val processNoiseVelocity: Double,
            val measurementNoise: Double,
            val maxVelocity: Double,
            val autoMeasurementNoise: Boolean,
            val candidateLabel: String
        ) : WizardCandidate(candidateLabel, EstimatorMode.EKF)

        data class Particle(
            val particleCount: Int,
            val particleProcessNoise: Double,
            val particleResampleThreshold: Double,
            val particleVelocityBound: Double,
            val candidateLabel: String
        ) : WizardCandidate(candidateLabel, EstimatorMode.PARTICLE)
    }

    private suspend fun runWizard(deviceId: String) {
        val methods = listOf(EstimatorMode.BASELINE, EstimatorMode.EKF, EstimatorMode.PARTICLE)
        val totalTrialsPerMethodMax = 10
        val trialDurationMs = 10_000L
        val warmupMs = 2_000L
        val minTrialsBeforeAccept = 5
        val goodThreshold = 0.10 // 10% normalized error

        for ((methodIndex, mode) in methods.withIndex()) {
            if (wizardStopRequested) return
            _wizardMode.value = mode
            _wizardStatus.value = "Calibrating ${mode.name} (${methodIndex + 1}/${methods.size})"

            var best: WizardTrialResult? = null
            var bestCandidate: WizardCandidate? = null
            var lastTwoGood = 0

            val exploration = buildExplorationCandidates(mode)
            val candidates = ArrayList<WizardCandidate>(exploration)
            _wizardTrialCount.value = min(totalTrialsPerMethodMax, exploration.size + 6)
            _wizardTrialIndex.value = 0

            var idx = 0
            while (idx < candidates.size && idx < totalTrialsPerMethodMax) {
                if (wizardStopRequested) return
                waitWhilePausedOrStopped()

                val cand = candidates[idx]
                _wizardTrialIndex.value = idx + 1
                _wizardCurrentCandidateLabel.value = cand.label

                applyCandidate(cand)

                // establish per-trial ground truth point from the current phone fix + compass bearing
                wizardTruthPoint = null
                val truth = waitForTruthPoint()
                if (truth == null) {
                    _wizardStatus.value = "Waiting for phone location..."
                    idx += 1
                    continue
                }

                // collect samples
                synchronized(wizardLock) { wizardSamples.clear() }
                wizardCollecting = true
                _wizardStatus.value = "Trial ${idx + 1}: ${cand.label}"

                delay(warmupMs)
                val start = System.currentTimeMillis()
                while (!wizardStopRequested && !_isWizardPaused.value && System.currentTimeMillis() - start < (trialDurationMs - warmupMs)) {
                    delay(100)
                }
                wizardCollecting = false

                val score = computeScore(mode = mode, truthPoint = truth)
                if (score == null) {
                    _wizardStatus.value = "Trial ${idx + 1}: not enough samples"
                    idx += 1
                    continue
                }

                val result = WizardTrialResult(candidateLabel = cand.label, score = score)
                _wizardLast.value = result

                if (best == null || result.score.normalized < best.score.normalized) {
                    best = result
                    bestCandidate = cand
                    _wizardBest.value = result
                }

                if (result.score.normalized <= goodThreshold) lastTwoGood += 1 else lastTwoGood = 0

                // after exploration, generate refinement around current best
                if (idx == exploration.size - 1 && bestCandidate != null) {
                    val refinement = buildRefinementCandidates(bestCandidate)
                    candidates.addAll(refinement)
                }

                // early stop (but only after minimum trials)
                // At this point best is guaranteed non-null because we just evaluated a scored candidate.
                if ((idx + 1) >= minTrialsBeforeAccept && best!!.score.normalized <= goodThreshold && lastTwoGood >= 2) {
                    break
                }

                idx += 1
            }

            // persist best candidate for this mode
            if (bestCandidate != null) {
                applyCandidate(bestCandidate)
                preferences.isCalibrated = true
                preferences.lastCalibrationTime = System.currentTimeMillis()
                preferences.lastCalibratedMode = mode.name
                resetEstimators()
                _wizardStatus.value = "Best for ${mode.name}: ${best!!.candidateLabel} (${String.format("%.1f%%", best.score.normalized * 100.0)})"
            } else {
                _wizardStatus.value = "No valid result for ${mode.name}"
            }
        }

        _wizardStatus.value = "Wizard complete"
    }

    private suspend fun waitWhilePausedOrStopped() {
        while (!wizardStopRequested && _isWizardPaused.value) {
            delay(150)
        }
    }

    private suspend fun waitForTruthPoint(): CollisionDetector.Point? {
        val phone = _phoneLocation.value ?: run {
            // wait up to ~3s for a fix
            repeat(15) {
                if (wizardStopRequested) return null
                val p = _phoneLocation.value
                if (p != null) return@repeat
                delay(200)
            }
            _phoneLocation.value ?: return null
        }

        val dist = _calibrationDistance.value.toDouble().coerceAtLeast(0.5)
        val truth = GeoUtils.offsetByMeters(
            lat = phone.lat,
            lon = phone.lon,
            distanceMeters = dist,
            bearingDegrees = wizardCompassBearing.toDouble()
        )
        wizardTruthPoint = truth
        return truth
    }

    private fun computeScore(mode: EstimatorMode, truthPoint: CollisionDetector.Point): WizardScore? {
        val samplesCopy: List<WizardSample> = synchronized(wizardLock) { wizardSamples.toList() }
        if (samplesCopy.size < 8) return null

        val posErr = ArrayList<Double>(samplesCopy.size)
        val rangeErr = ArrayList<Double>(samplesCopy.size)
        val truthRange = ArrayList<Double>(samplesCopy.size)

        for (s in samplesCopy) {
            val est = when (mode) {
                EstimatorMode.BASELINE -> s.baseline
                EstimatorMode.EKF -> s.ekf
                EstimatorMode.PARTICLE -> s.particle
            } ?: continue

            val pe = GeoUtils.distanceMeters(truthPoint.lat, truthPoint.lon, est.point.lat, est.point.lon)
            if (!pe.isFinite()) continue

            val tr = GeoUtils.distanceMeters(s.phone.lat, s.phone.lon, truthPoint.lat, truthPoint.lon)
            val er = GeoUtils.distanceMeters(s.phone.lat, s.phone.lon, est.point.lat, est.point.lon)
            if (!tr.isFinite() || !er.isFinite()) continue

            posErr.add(pe)
            truthRange.add(tr)
            rangeErr.add(abs(er - tr))
        }

        if (posErr.size < 6) return null

        val meanPos = posErr.average()
        val meanRangeErr = rangeErr.average()
        val stdRangeErr = rangeErr.stdDev()
        val meanTruthRange = truthRange.average().coerceAtLeast(0.5)

        val normalized = (0.7 * (meanPos / meanTruthRange)) +
            (0.3 * ((meanRangeErr / meanTruthRange) + 0.5 * (stdRangeErr / meanTruthRange)))

        return WizardScore(
            normalized = normalized.coerceIn(0.0, 10.0),
            meanPositionErrorM = meanPos,
            meanRangeErrorM = meanRangeErr,
            stdRangeErrorM = stdRangeErr,
            sampleCount = posErr.size
        )
    }

    private fun buildExplorationCandidates(mode: EstimatorMode): List<WizardCandidate> {
        val out = ArrayList<WizardCandidate>()
        val rng = kotlin.random.Random.Default

        fun randBool(): Boolean = rng.nextBoolean()
        fun randIn(a: Double, b: Double): Double = a + rng.nextDouble() * (b - a)
        fun randInF(a: Float, b: Float): Double = (a + rng.nextFloat() * (b - a)).toDouble()

        when (mode) {
            EstimatorMode.BASELINE -> {
                // include current as a baseline trial
                out.add(
                    WizardCandidate.Baseline(
                        kalmanProcessNoise = _kalmanProcessNoise.value,
                        kalmanMeasurementNoise = _kalmanMeasurementNoise.value,
                        autoRssiMeasurementNoise = _autoRssiMeasurementNoise.value,
                        distanceRssiAt1m = _distanceRssiAt1m.value,
                        distancePathLossExponent = _distancePathLossExponent.value,
                        candidateLabel = "Current"
                    )
                )

                // reasonable perturbations
                repeat(2) { i ->
                    val pn = (_kalmanProcessNoise.value * randIn(0.7, 1.3)).coerceIn(0.001, 1.0)
                    val mn = (_kalmanMeasurementNoise.value * randIn(0.7, 1.3)).coerceIn(0.1, 10.0)
                    val ple = (_distancePathLossExponent.value * randIn(0.85, 1.15)).coerceIn(1.0, 4.0)
                    val rssi1m = (_distanceRssiAt1m.value + rng.nextInt(-6, 7)).coerceIn(-100, -30)
                    out.add(
                        WizardCandidate.Baseline(
                            kalmanProcessNoise = pn,
                            kalmanMeasurementNoise = mn,
                            autoRssiMeasurementNoise = _autoRssiMeasurementNoise.value,
                            distanceRssiAt1m = rssi1m,
                            distancePathLossExponent = ple,
                            candidateLabel = "Nearby ${i + 1}"
                        )
                    )
                }

                // unreasonable/random spans
                repeat(3) { i ->
                    out.add(
                        WizardCandidate.Baseline(
                            kalmanProcessNoise = randIn(0.001, 1.0),
                            kalmanMeasurementNoise = randIn(0.1, 10.0),
                            autoRssiMeasurementNoise = randBool(),
                            distanceRssiAt1m = rng.nextInt(-100, -29),
                            distancePathLossExponent = randIn(1.0, 4.0),
                            candidateLabel = "Random ${i + 1}"
                        )
                    )
                }
            }

            EstimatorMode.EKF -> {
                out.add(
                    WizardCandidate.Ekf(
                        processNoisePosition = _ekfProcessNoisePosition.value,
                        processNoiseVelocity = _ekfProcessNoiseVelocity.value,
                        measurementNoise = _ekfMeasurementNoise.value,
                        maxVelocity = _ekfMaxVelocity.value,
                        autoMeasurementNoise = _autoEkfMeasurementNoise.value,
                        candidateLabel = "Current"
                    )
                )

                repeat(2) { i ->
                    out.add(
                        WizardCandidate.Ekf(
                            processNoisePosition = (_ekfProcessNoisePosition.value * randIn(0.75, 1.35)).coerceIn(0.1, 10.0),
                            processNoiseVelocity = (_ekfProcessNoiseVelocity.value * randIn(0.75, 1.35)).coerceIn(0.1, 10.0),
                            measurementNoise = (_ekfMeasurementNoise.value * randIn(0.75, 1.35)).coerceIn(0.5, 25.0),
                            maxVelocity = (_ekfMaxVelocity.value * randIn(0.75, 1.35)).coerceIn(0.5, 10.0),
                            autoMeasurementNoise = _autoEkfMeasurementNoise.value,
                            candidateLabel = "Nearby ${i + 1}"
                        )
                    )
                }

                repeat(3) { i ->
                    out.add(
                        WizardCandidate.Ekf(
                            processNoisePosition = randIn(0.1, 10.0),
                            processNoiseVelocity = randIn(0.1, 10.0),
                            measurementNoise = randIn(0.5, 25.0),
                            maxVelocity = randIn(0.5, 10.0),
                            autoMeasurementNoise = randBool(),
                            candidateLabel = "Random ${i + 1}"
                        )
                    )
                }
            }

            EstimatorMode.PARTICLE -> {
                out.add(
                    WizardCandidate.Particle(
                        particleCount = _particleCount.value,
                        particleProcessNoise = _particleProcessNoise.value,
                        particleResampleThreshold = _particleResampleThreshold.value,
                        particleVelocityBound = _particleVelocityBound.value,
                        candidateLabel = "Current"
                    )
                )

                repeat(2) { i ->
                    out.add(
                        WizardCandidate.Particle(
                            particleCount = (_particleCount.value + rng.nextInt(-80, 81)).coerceIn(50, 800),
                            particleProcessNoise = (_particleProcessNoise.value * randIn(0.75, 1.35)).coerceIn(0.2, 8.0),
                            particleResampleThreshold = (_particleResampleThreshold.value + randIn(-0.15, 0.15)).coerceIn(0.1, 0.9),
                            particleVelocityBound = (_particleVelocityBound.value * randIn(0.75, 1.35)).coerceIn(0.5, 10.0),
                            candidateLabel = "Nearby ${i + 1}"
                        )
                    )
                }

                repeat(3) { i ->
                    out.add(
                        WizardCandidate.Particle(
                            particleCount = rng.nextInt(50, 801),
                            particleProcessNoise = randIn(0.2, 8.0),
                            particleResampleThreshold = randIn(0.1, 0.9),
                            particleVelocityBound = randIn(0.5, 10.0),
                            candidateLabel = "Random ${i + 1}"
                        )
                    )
                }
            }
        }

        return out
    }

    private fun buildRefinementCandidates(best: WizardCandidate): List<WizardCandidate> {
        val out = ArrayList<WizardCandidate>()

        fun label(base: String): String = "Refine $base"

        when (best) {
            is WizardCandidate.Baseline -> {
                val pnDown = (best.kalmanProcessNoise * 0.7).coerceIn(0.001, 1.0)
                val pnUp = (best.kalmanProcessNoise * 1.3).coerceIn(0.001, 1.0)
                val mnDown = (best.kalmanMeasurementNoise * 0.7).coerceIn(0.1, 10.0)
                val mnUp = (best.kalmanMeasurementNoise * 1.3).coerceIn(0.1, 10.0)
                val pleDown = (best.distancePathLossExponent * 0.9).coerceIn(1.0, 4.0)
                val pleUp = (best.distancePathLossExponent * 1.1).coerceIn(1.0, 4.0)
                val rssiDown = (best.distanceRssiAt1m - 4).coerceIn(-100, -30)
                val rssiUp = (best.distanceRssiAt1m + 4).coerceIn(-100, -30)

                out.add(best.copy(kalmanProcessNoise = pnDown, candidateLabel = label("PN down")))
                out.add(best.copy(kalmanProcessNoise = pnUp, candidateLabel = label("PN up")))
                out.add(best.copy(kalmanMeasurementNoise = mnDown, candidateLabel = label("MN down")))
                out.add(best.copy(kalmanMeasurementNoise = mnUp, candidateLabel = label("MN up")))
                out.add(best.copy(distancePathLossExponent = pleDown, candidateLabel = label("PLE down")))
                out.add(best.copy(distancePathLossExponent = pleUp, candidateLabel = label("PLE up")))
                out.add(best.copy(distanceRssiAt1m = rssiDown, candidateLabel = label("RSSI1m down")))
                out.add(best.copy(distanceRssiAt1m = rssiUp, candidateLabel = label("RSSI1m up")))
            }

            is WizardCandidate.Ekf -> {
                out.add(best.copy(processNoisePosition = (best.processNoisePosition * 0.75).coerceIn(0.1, 10.0), candidateLabel = label("Qpos down")))
                out.add(best.copy(processNoisePosition = (best.processNoisePosition * 1.35).coerceIn(0.1, 10.0), candidateLabel = label("Qpos up")))
                out.add(best.copy(processNoiseVelocity = (best.processNoiseVelocity * 0.75).coerceIn(0.1, 10.0), candidateLabel = label("Qvel down")))
                out.add(best.copy(processNoiseVelocity = (best.processNoiseVelocity * 1.35).coerceIn(0.1, 10.0), candidateLabel = label("Qvel up")))
                out.add(best.copy(measurementNoise = (best.measurementNoise * 0.75).coerceIn(0.5, 25.0), candidateLabel = label("R down")))
                out.add(best.copy(measurementNoise = (best.measurementNoise * 1.35).coerceIn(0.5, 25.0), candidateLabel = label("R up")))
                out.add(best.copy(maxVelocity = (best.maxVelocity * 0.8).coerceIn(0.5, 10.0), candidateLabel = label("Vmax down")))
                out.add(best.copy(maxVelocity = (best.maxVelocity * 1.25).coerceIn(0.5, 10.0), candidateLabel = label("Vmax up")))
            }

            is WizardCandidate.Particle -> {
                out.add(best.copy(particleCount = (best.particleCount - 60).coerceIn(50, 800), candidateLabel = label("N down")))
                out.add(best.copy(particleCount = (best.particleCount + 60).coerceIn(50, 800), candidateLabel = label("N up")))
                out.add(best.copy(particleProcessNoise = (best.particleProcessNoise * 0.75).coerceIn(0.2, 8.0), candidateLabel = label("Q down")))
                out.add(best.copy(particleProcessNoise = (best.particleProcessNoise * 1.35).coerceIn(0.2, 8.0), candidateLabel = label("Q up")))
                out.add(best.copy(particleResampleThreshold = (best.particleResampleThreshold - 0.10).coerceIn(0.1, 0.9), candidateLabel = label("Resample down")))
                out.add(best.copy(particleResampleThreshold = (best.particleResampleThreshold + 0.10).coerceIn(0.1, 0.9), candidateLabel = label("Resample up")))
                out.add(best.copy(particleVelocityBound = (best.particleVelocityBound * 0.8).coerceIn(0.5, 10.0), candidateLabel = label("Vbound down")))
                out.add(best.copy(particleVelocityBound = (best.particleVelocityBound * 1.25).coerceIn(0.5, 10.0), candidateLabel = label("Vbound up")))
            }
        }

        return out
    }

    private fun applyCandidate(candidate: WizardCandidate) {
        when (candidate) {
            is WizardCandidate.Baseline -> {
                _kalmanProcessNoise.value = candidate.kalmanProcessNoise
                preferences.kalmanProcessNoise = candidate.kalmanProcessNoise
                _kalmanMeasurementNoise.value = candidate.kalmanMeasurementNoise
                preferences.kalmanMeasurementNoise = candidate.kalmanMeasurementNoise
                _autoRssiMeasurementNoise.value = candidate.autoRssiMeasurementNoise
                preferences.autoRssiMeasurementNoise = candidate.autoRssiMeasurementNoise

                _distanceRssiAt1m.value = candidate.distanceRssiAt1m
                preferences.distanceRssiAt1m = candidate.distanceRssiAt1m
                _distancePathLossExponent.value = candidate.distancePathLossExponent
                preferences.distancePathLossExponent = candidate.distancePathLossExponent
            }

            is WizardCandidate.Ekf -> {
                _ekfProcessNoisePosition.value = candidate.processNoisePosition
                preferences.ekfProcessNoisePosition = candidate.processNoisePosition
                _ekfProcessNoiseVelocity.value = candidate.processNoiseVelocity
                preferences.ekfProcessNoiseVelocity = candidate.processNoiseVelocity
                _ekfMeasurementNoise.value = candidate.measurementNoise
                preferences.ekfMeasurementNoise = candidate.measurementNoise
                _ekfMaxVelocity.value = candidate.maxVelocity
                preferences.ekfMaxVelocity = candidate.maxVelocity
                _autoEkfMeasurementNoise.value = candidate.autoMeasurementNoise
                preferences.autoEkfMeasurementNoise = candidate.autoMeasurementNoise
            }

            is WizardCandidate.Particle -> {
                _particleCount.value = candidate.particleCount
                preferences.particleCount = candidate.particleCount
                _particleProcessNoise.value = candidate.particleProcessNoise
                preferences.particleProcessNoise = candidate.particleProcessNoise
                _particleResampleThreshold.value = candidate.particleResampleThreshold
                preferences.particleResampleThreshold = candidate.particleResampleThreshold
                _particleVelocityBound.value = candidate.particleVelocityBound
                preferences.particleVelocityBound = candidate.particleVelocityBound
            }
        }

        resetEstimators()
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

    private fun hasAnyLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }
    
    override fun onCleared() {
        super.onCleared()
        stopScan()
        stopLocationUpdates()
    }
}

private fun List<Double>.stdDev(): Double {
    if (isEmpty()) return Double.NaN
    val mean = average()
    var sum = 0.0
    for (v in this) {
        val d = v - mean
        sum += d * d
    }
    return sqrt(sum / size.toDouble())
}

private fun rejectOutlierRssi(values: List<Double>): List<Double> {
    if (values.size < 6) return values
    val sorted = values.sorted()
    val median = sorted[sorted.size / 2]
    val absDevs = sorted.map { abs(it - median) }.sorted()
    val mad = absDevs[absDevs.size / 2]
    val sigma = (1.4826 * mad).coerceAtLeast(0.5)
    val limit = 3.0 * sigma
    return values.filter { abs(it - median) <= limit }
}

private fun calibrationQualityScore(rssiStdDb: Double, gpsAccuracyMeters: Double?): Double {
    val rssiScore = 1.0 / (1.0 + (rssiStdDb / 3.0).pow(2.0))
    val gpsScore = if (gpsAccuracyMeters != null && gpsAccuracyMeters.isFinite()) {
        1.0 / (1.0 + (gpsAccuracyMeters / 8.0).pow(2.0))
    } else 0.85
    return (0.6 * rssiScore + 0.4 * gpsScore).coerceIn(0.0, 1.0)
}
