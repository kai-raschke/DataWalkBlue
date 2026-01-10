package com.kaju.datawalkblue.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.kaju.datawalkblue.MainActivity
import com.kaju.datawalkblue.R
import com.kaju.datawalkblue.data.DataWalkDatabase
import com.kaju.datawalkblue.data.entity.DeviceDetectionEntity
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.data.preferences.CalibrationPreferences
import com.kaju.datawalkblue.data.repository.DataWalkRepository
import com.kaju.datawalkblue.data.repository.MapRepository
import com.kaju.datawalkblue.data.model.UwbRangingData
import com.kaju.datawalkblue.uwb.UwbRangingManager
import com.kaju.datawalkblue.uwb.ble.UwbBleOobManager
import com.kaju.datawalkblue.uwb.ble.UwbOobProtocol
import com.kaju.datawalkblue.util.BluetoothDistanceEstimator
import com.kaju.datawalkblue.util.BuildingSpatialIndex
import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.DeviceIdHasher
import com.kaju.datawalkblue.util.GeoUtils
import com.kaju.datawalkblue.util.OuiVendorLookup
import com.kaju.datawalkblue.util.PolygonUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class TrackingService : Service() {

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var repository: DataWalkRepository
    private lateinit var mapRepository: MapRepository
    
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothLeScanner: BluetoothLeScanner? = null
    private var isScanning = false
    
    private var uwbRangingManager: UwbRangingManager? = null
    private var compassBearing: Float = 0f
    private var uwbBleOobManager: UwbBleOobManager? = null
    private val uwbBleConnectedAddresses = mutableSetOf<String>()
    private val uwbOobConfigReceivedAddresses = mutableSetOf<String>()

    private var currentLocationId: Long? = null
    private var currentSessionId: Long? = null
    private var totalDistance: Double = 0.0
    private var lastLocation: LocationEntity? = null

    private var buildingSpatialIndex: BuildingSpatialIndex? = null
    private var lastBearingDegrees: Double? = null
    private val recentSegmentBearings = ArrayDeque<Double>()
    private val segmentBearingWindowSize = 5

    private val calibrationPreferences by lazy { CalibrationPreferences(this) }

    private val deviceDistanceEstimators = mutableMapOf<String, BluetoothDistanceEstimator>()
    private val sessionUniqueDeviceIds = mutableSetOf<String>()
    private val uwbCapableDevices = mutableSetOf<String>()
    private val _uwbCapableDeviceIds = MutableStateFlow<Set<String>>(emptySet())
    val uwbCapableDeviceIds: StateFlow<Set<String>> = _uwbCapableDeviceIds
    
    private val _uwbRangingData = MutableStateFlow<Map<String, UwbRangingData>>(emptyMap())
    val uwbRangingData: StateFlow<Map<String, UwbRangingData>> = _uwbRangingData

    private val _trackingState = MutableStateFlow(TrackingState())
    val trackingState: StateFlow<TrackingState> = _trackingState

    private val _currentLocation = MutableStateFlow<LocationEntity?>(null)
    val currentLocation: StateFlow<LocationEntity?> = _currentLocation

    private val _recentDevices = MutableStateFlow<List<DeviceDetectionEntity>>(emptyList())
    val recentDevices: StateFlow<List<DeviceDetectionEntity>> = _recentDevices

    data class TrackingState(
        val isTracking: Boolean = false,
        val sessionId: Long? = null,
        val locationCount: Int = 0,
        val deviceCount: Int = 0,
        val collisionCount: Int = 0,
        val totalDistance: Double = 0.0,
        val uwbDeviceCount: Int = 0,
        val isUwbSupported: Boolean = false
    )

    inner class LocalBinder : Binder() {
        fun getService(): TrackingService = this@TrackingService
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        
        val database = DataWalkDatabase.getDatabase(applicationContext)
        repository = DataWalkRepository(
            database.locationDao(),
            database.deviceDetectionDao(),
            database.obstacleDao(),
            database.walkSessionDao()
        )

        mapRepository = MapRepository(this)

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter
        bluetoothLeScanner = bluetoothAdapter?.bluetoothLeScanner

        DeviceIdHasher.initialize(applicationContext)
        
        initializeUwb()
        createNotificationChannel()
    }
    
    private fun initializeUwb() {
        try {
            uwbRangingManager?.cleanup()
        } catch (_: Throwable) {
        }

        uwbRangingManager = UwbRangingManager(this)
        val isSupported = uwbRangingManager?.initialize() == true
        _trackingState.value = _trackingState.value.copy(isUwbSupported = isSupported)
        
        uwbRangingManager?.setCallback(object : UwbRangingManager.UwbRangingCallback {
            override fun onRangingResult(hashedDeviceId: String, data: UwbRangingData) {
                serviceScope.launch {
                    val current = _uwbRangingData.value.toMutableMap()
                    current[hashedDeviceId] = data
                    _uwbRangingData.value = current
                }
            }
            
            override fun onDeviceDisconnected(hashedDeviceId: String) {
                serviceScope.launch {
                    val current = _uwbRangingData.value.toMutableMap()
                    current.remove(hashedDeviceId)
                    _uwbRangingData.value = current
                    uwbCapableDevices.remove(hashedDeviceId)
                    updateUwbDeviceCount()
                }
            }
            
            override fun onRangingError(hashedDeviceId: String, error: Throwable) {
                Log.e(TAG, "UWB ranging error for $hashedDeviceId: ${error.message}")
            }
        })
        
        Log.d(TAG, "UWB initialized, supported: $isSupported")
    }

    private fun initializeUwbBleOob() {
        if (uwbBleOobManager != null) return

        uwbBleOobManager = UwbBleOobManager(
            context = this,
            listener = object : UwbBleOobManager.Listener {
                override fun onAccessoryConnected(deviceAddress: String) {
                    Log.d(TAG, "UWB BLE accessory connected: $deviceAddress")

                    serviceScope.launch {
                        delay(2000)
                        if (!uwbOobConfigReceivedAddresses.contains(deviceAddress)) {
                            try {
                                uwbBleOobManager?.sendLegacyInitialize(deviceAddress)
                            } catch (t: Throwable) {
                                Log.e(TAG, "Failed to send legacy initialize to $deviceAddress: ${t.message}")
                            }
                        }
                    }
                }

                override fun onAccessoryDisconnected(deviceAddress: String) {
                    Log.d(TAG, "UWB BLE accessory disconnected: $deviceAddress")
                    uwbBleConnectedAddresses.remove(deviceAddress)
                    uwbOobConfigReceivedAddresses.remove(deviceAddress)
                }

                override fun onAccessoryOobMessage(deviceAddress: String, data: ByteArray) {
                    handleUwbOobMessage(deviceAddress, data)
                }

                override fun onAccessoryError(deviceAddress: String, error: Throwable) {
                    Log.e(TAG, "UWB BLE accessory error for $deviceAddress: ${error.message}")
                }
            }
        )
    }

    private fun handleUwbOobMessage(deviceAddress: String, data: ByteArray) {
        if (data.isEmpty()) return
        val messageId = data[0]

        when (messageId) {
            UwbOobProtocol.MessageId.UWB_DEVICE_CONFIGURATION_DATA -> {
                val payload = UwbOobProtocol.getTagValue(data, messageId) ?: return
                val parsed = UwbOobProtocol.parseAccessoryConfig(payload)

                uwbOobConfigReceivedAddresses.add(deviceAddress)

                val hashedId = DeviceIdHasher.hashDeviceId(deviceAddress)
                registerUwbDevice(deviceAddress, hashedId)

                val sessionId = Random.nextInt()
                val profileId = parsed.selectedProfileId ?: 1
                val phoneRole = if (parsed.phoneIsController) 0 else 1

                uwbRangingManager?.startRangingControllerForDevice(
                    hashedDeviceId = hashedId,
                    remoteAddress = parsed.deviceUwbAddress,
                    sessionId = sessionId,
                    onSessionConfigured = { sessionConfig ->
                        try {
                            val phoneConfigData = UwbOobProtocol.buildPhoneConfigData(
                                sessionId = sessionConfig.sessionId,
                                channel = sessionConfig.channel,
                                preambleIndex = sessionConfig.preambleIndex,
                                profileId = profileId.toByte(),
                                phoneRole = phoneRole,
                                phoneUwbMac = sessionConfig.localAddress
                            )
                            uwbBleOobManager?.sendPhoneConfig(deviceAddress, phoneConfigData)
                        } catch (t: Throwable) {
                            Log.e(TAG, "Failed to send phone UWB config to $deviceAddress: ${t.message}")
                        }
                    }
                )
            }

            UwbOobProtocol.MessageId.UWB_DID_START -> {
                Log.d(TAG, "Accessory reports UWB did start: $deviceAddress")
            }

            UwbOobProtocol.MessageId.UWB_DID_STOP -> {
                Log.d(TAG, "Accessory reports UWB did stop: $deviceAddress")
            }

            else -> {
                Log.d(TAG, "Unknown UWB OoB messageId=$messageId from $deviceAddress")
            }
        }
    }
    
    private fun updateUwbDeviceCount() {
        _trackingState.value = _trackingState.value.copy(
            uwbDeviceCount = uwbCapableDevices.size
        )
    }
    
    fun updateCompassBearing(bearing: Float) {
        compassBearing = bearing
    }
    
    fun getCompassBearing(): Float = compassBearing
    
    fun isDeviceUwbCapable(hashedDeviceId: String): Boolean {
        return uwbCapableDevices.contains(hashedDeviceId)
    }
    
    fun getUwbDataForDevice(hashedDeviceId: String): UwbRangingData? {
        return _uwbRangingData.value[hashedDeviceId]
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_TRACKING -> startTracking()
            ACTION_STOP_TRACKING -> stopTracking()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            uwbRangingManager?.cleanup()
        } catch (_: Throwable) {
        }

        try {
            uwbBleOobManager?.disconnectAll()
        } catch (_: Throwable) {
        }
        serviceScope.cancel()
    }

    fun startTracking() {
        if (_trackingState.value.isTracking) return

        if (!hasLocationPermission() || !hasBluetoothPermission()) return

        if (uwbRangingManager == null || !_trackingState.value.isUwbSupported) {
            initializeUwb()
        }

        startForeground(NOTIFICATION_ID, createNotification())

        sessionUniqueDeviceIds.clear()
        currentLocationId = null
        totalDistance = 0.0
        lastLocation = null
        lastBearingDegrees = null
        recentSegmentBearings.clear()

        serviceScope.launch {
            currentSessionId = repository.startSession()
            _trackingState.value = _trackingState.value.copy(
                isTracking = true,
                sessionId = currentSessionId,
                locationCount = 0,
                deviceCount = 0,
                collisionCount = 0,
                totalDistance = 0.0
            )

            val mapData = mapRepository.loadSavedMap()
            buildingSpatialIndex = mapData?.let { BuildingSpatialIndex(it) }

            startLocationUpdates()
            startBleScan()
            startUwbRanging()
            updateNotification()
        }
    }

    fun stopTracking() {
        if (!_trackingState.value.isTracking) return

        stopLocationUpdates()
        stopBleScan()
        stopUwbRanging()

        val sessionId = currentSessionId
        val distance = totalDistance
        val deviceCount = sessionUniqueDeviceIds.size
        val collisionCount = _trackingState.value.collisionCount

        serviceScope.launch {
            try {
                if (sessionId != null) {
                    repository.endSession(
                        sessionId,
                        distance,
                        deviceCount,
                        collisionCount
                    )
                }
            } finally {
                currentSessionId = null
                currentLocationId = null
                totalDistance = 0.0
                lastLocation = null
                buildingSpatialIndex = null
                lastBearingDegrees = null
                recentSegmentBearings.clear()
                uwbCapableDevices.clear()
                uwbOobConfigReceivedAddresses.clear()
                uwbBleConnectedAddresses.clear()
                _uwbCapableDeviceIds.value = emptySet()
                _uwbRangingData.value = emptyMap()

                _trackingState.value = TrackingState(
                    isTracking = false,
                    isUwbSupported = _trackingState.value.isUwbSupported
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return

        val locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            LOCATION_UPDATE_INTERVAL
        )
            .setMinUpdateIntervalMillis(LOCATION_FASTEST_INTERVAL)
            .build()

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            locationCallback,
            Looper.getMainLooper()
        )
    }

    private fun stopLocationUpdates() {
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { location ->
                serviceScope.launch {
                    val prev = lastLocation
                    val segmentBearingDegrees: Double? = if (prev != null) {
                        GeoUtils.bearingDegrees(
                            prev.latitude,
                            prev.longitude,
                            location.latitude,
                            location.longitude
                        )
                    } else {
                        null
                    }

                    if (segmentBearingDegrees != null) {
                        recentSegmentBearings.addLast(segmentBearingDegrees)
                        while (recentSegmentBearings.size > segmentBearingWindowSize) {
                            recentSegmentBearings.removeFirst()
                        }
                    }

                    val smoothedSegmentBearing: Double? = if (recentSegmentBearings.isNotEmpty()) {
                        var sumSin = 0.0
                        var sumCos = 0.0
                        for (b in recentSegmentBearings) {
                            val rad = Math.toRadians(b)
                            sumSin += sin(rad)
                            sumCos += cos(rad)
                        }
                        val meanRad = atan2(sumSin, sumCos)
                        (Math.toDegrees(meanRad) + 360.0) % 360.0
                    } else {
                        null
                    }

                    val computedBearing: Float? = when {
                        GeoUtils.isBearingReliable(
                            speedMps = if (location.hasSpeed()) location.speed else null,
                            hasBearing = location.hasBearing()
                        ) -> location.bearing
                        smoothedSegmentBearing != null -> smoothedSegmentBearing.toFloat()
                        segmentBearingDegrees != null -> segmentBearingDegrees.toFloat()
                        else -> null
                    }

                    if (computedBearing != null) {
                        lastBearingDegrees = computedBearing.toDouble()
                    }

                    val locationEntity = LocationEntity(
                        timestamp = System.currentTimeMillis(),
                        sessionId = currentSessionId,
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracy = location.accuracy,
                        altitude = if (location.hasAltitude()) location.altitude else null,
                        speed = if (location.hasSpeed()) location.speed else null,
                        bearing = computedBearing
                    )

                    val locationId = repository.insertLocation(locationEntity)
                    currentLocationId = locationId

                    lastLocation?.let { last ->
                        totalDistance += CollisionDetector.calculateDistance(
                            last.latitude, last.longitude,
                            locationEntity.latitude, locationEntity.longitude
                        )
                    }
                    lastLocation = locationEntity

                    _currentLocation.value = locationEntity
                    _trackingState.value = _trackingState.value.copy(
                        locationCount = _trackingState.value.locationCount + 1,
                        totalDistance = totalDistance
                    )

                    updateNotification()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        if (!hasBluetoothPermission() || bluetoothLeScanner == null) return
        if (isScanning) return

        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0)
            .build()

        bluetoothLeScanner?.startScan(null, scanSettings, bleScanCallback)
        isScanning = true
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan() {
        if (!hasBluetoothPermission() || bluetoothLeScanner == null) return
        if (!isScanning) return

        bluetoothLeScanner?.stopScan(bleScanCallback)
        isScanning = false
    }

    private fun startUwbRanging() {
        if (_trackingState.value.isUwbSupported) {
            Log.d(TAG, "UWB ranging ready - will start for capable devices as they are discovered")
        }

        initializeUwbBleOob()
    }

    private fun stopUwbRanging() {
        uwbRangingManager?.stopAllRanging()
        uwbBleOobManager?.disconnectAll()
        uwbBleConnectedAddresses.clear()
        Log.d(TAG, "Stopped all UWB ranging sessions")
    }

    fun registerUwbDevice(deviceAddress: String, hashedDeviceId: String) {
        if (!_trackingState.value.isUwbSupported) return
        
        uwbRangingManager?.registerDevice(
            deviceAddress = deviceAddress,
            hashedDeviceId = hashedDeviceId,
            isUwbCapable = true
        )
        uwbCapableDevices.add(hashedDeviceId)
        _uwbCapableDeviceIds.value = uwbCapableDevices.toSet()
        updateUwbDeviceCount()
        Log.d(TAG, "Registered UWB device: $hashedDeviceId")
    }

    fun startUwbRangingForDevice(
        hashedDeviceId: String,
        remoteAddress: ByteArray,
        sessionId: Int
    ) {
        if (!_trackingState.value.isUwbSupported) return
        
        uwbRangingManager?.startRangingForDevice(
            hashedDeviceId = hashedDeviceId,
            remoteAddress = remoteAddress,
            sessionId = sessionId
        )
    }

    private val bleScanCallback = object : ScanCallback() {
        private val recentDeviceIds = mutableSetOf<String>()
        private var lastClearTime = System.currentTimeMillis()

        override fun onScanResult(callbackType: Int, result: ScanResult) {
            serviceScope.launch {
                processBleScanResult(result)
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            serviceScope.launch {
                results.forEach { processBleScanResult(it) }
            }
        }

        @SuppressLint("MissingPermission")
        private suspend fun processBleScanResult(result: ScanResult) {
            val currentTime = System.currentTimeMillis()
            
            if (currentTime - lastClearTime > DEVICE_CACHE_CLEAR_INTERVAL) {
                recentDeviceIds.clear()
                lastClearTime = currentTime
            }

            val deviceAddress = result.device.address ?: return
            val hashedId = DeviceIdHasher.hashDeviceId(deviceAddress)
            val vendorName = OuiVendorLookup.lookupVendorName(this@TrackingService, deviceAddress)

            val serviceUuids = uwbBleOobManager?.advertisedUuidsToList(result.scanRecord?.serviceUuids)
            if (serviceUuids != null && uwbBleOobManager?.isUwbAccessory(result.device, serviceUuids) == true) {
                if (uwbBleConnectedAddresses.add(deviceAddress)) {
                    initializeUwbBleOob()
                    uwbBleOobManager?.connect(result.device)
                }
            }

            if (recentDeviceIds.contains(hashedId)) return
            recentDeviceIds.add(hashedId)

            val rssi = result.rssi
            val txPower = result.txPower.takeIf { it != ScanResult.TX_POWER_NOT_PRESENT }
            val distanceEstimator = deviceDistanceEstimators.getOrPut(hashedId) { BluetoothDistanceEstimator() }
            val estimate = distanceEstimator.estimate(
                rssi = rssi,
                txPower = txPower,
                rssiAt1m = calibrationPreferences.distanceRssiAt1m,
                pathLossExponent = calibrationPreferences.distancePathLossExponent,
                processNoise = calibrationPreferences.kalmanProcessNoise,
                measurementNoise = calibrationPreferences.kalmanMeasurementNoise
            )
            val estimatedDistance = estimate.clampedDistanceMeters

            val locationId = currentLocationId ?: return
            val currentLoc = _currentLocation.value ?: return

            val obstacles = repository.getObstaclesNear(currentLoc.latitude, currentLoc.longitude)
            val bearing = currentLoc.bearing?.toDouble() ?: lastBearingDegrees ?: 0.0
            val hasCollision = when {
                buildingSpatialIndex != null -> {
                    val estimatedPoint = GeoUtils.offsetByMeters(
                        lat = currentLoc.latitude,
                        lon = currentLoc.longitude,
                        distanceMeters = estimatedDistance,
                        bearingDegrees = bearing
                    )

                    val index = buildingSpatialIndex
                    if (index != null) {
                        var collision = false
                        for (candidate in index.candidates(estimatedPoint.lat, estimatedPoint.lon)) {
                            if (estimatedPoint.lat < candidate.minLat || estimatedPoint.lat > candidate.maxLat) continue
                            if (estimatedPoint.lon < candidate.minLon || estimatedPoint.lon > candidate.maxLon) continue

                            if (PolygonUtils.isPointInPolygon(estimatedPoint, candidate.polygon)) {
                                collision = true
                                break
                            }
                        }
                        collision
                    } else false
                }
                obstacles.isNotEmpty() -> {
                    CollisionDetector.checkCollision(
                        currentLoc.latitude,
                        currentLoc.longitude,
                        estimatedDistance,
                        bearing,
                        obstacles
                    )
                }
                else -> false
            }

            var deviceName: String? = null
            try {
                if (hasBluetoothPermission()) {
                    deviceName = result.device.name
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Cannot get device name: ${e.message}")
            }

            val detection = DeviceDetectionEntity(
                timestamp = currentTime,
                sessionId = currentSessionId,
                hashedDeviceId = hashedId,
                deviceName = deviceName,
                vendorName = vendorName,
                rssi = rssi,
                rawEstimatedDistance = estimate.rawDistanceMeters,
                estimatedDistance = estimatedDistance,
                isBeyondMaxDistance = estimate.isBeyondMax,
                locationId = locationId,
                hasCollision = hasCollision,
                txPowerLevel = txPower
            )

            repository.insertDetection(detection)

            sessionUniqueDeviceIds.add(hashedId)

            val currentState = _trackingState.value
            _trackingState.value = currentState.copy(
                deviceCount = sessionUniqueDeviceIds.size,
                collisionCount = if (hasCollision) currentState.collisionCount + 1 else currentState.collisionCount
            )

            val currentDevices = _recentDevices.value.toMutableList()
            currentDevices.add(0, detection)
            if (currentDevices.size > MAX_RECENT_DEVICES) {
                currentDevices.removeAt(currentDevices.lastIndex)
            }
            _recentDevices.value = currentDevices
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "BLE scan failed with error code: $errorCode")
            isScanning = false
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ActivityCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasBluetoothPermission(): Boolean {
        return ActivityCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED &&
        ActivityCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Data Walk Tracking",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows tracking status"
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TrackingService::class.java).apply {
            action = ACTION_STOP_TRACKING
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Data Walk Active")
            .setContentText("Tracking: ${_trackingState.value.deviceCount} devices detected")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .addAction(R.drawable.ic_launcher_foreground, "Stop", stopPendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.notify(NOTIFICATION_ID, createNotification())
    }

    companion object {
        private const val TAG = "TrackingService"
        private const val CHANNEL_ID = "datawalk_tracking_channel"
        private const val NOTIFICATION_ID = 1
        
        const val ACTION_START_TRACKING = "com.kaju.datawalkblue.START_TRACKING"
        const val ACTION_STOP_TRACKING = "com.kaju.datawalkblue.STOP_TRACKING"
        
        private const val LOCATION_UPDATE_INTERVAL = 5000L
        private const val LOCATION_FASTEST_INTERVAL = 3000L
        private const val DEVICE_CACHE_CLEAR_INTERVAL = 30000L
        private const val MAX_RECENT_DEVICES = 50
    }
}
