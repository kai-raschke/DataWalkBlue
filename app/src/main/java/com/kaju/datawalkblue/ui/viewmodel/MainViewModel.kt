package com.kaju.datawalkblue.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.kaju.datawalkblue.DataWalkApplication
import com.kaju.datawalkblue.data.entity.DeviceDetectionEntity
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.data.entity.WalkSessionEntity
import com.kaju.datawalkblue.data.model.BoundingBox
import com.kaju.datawalkblue.data.model.DeviceLocation
import com.kaju.datawalkblue.data.model.DownloadMode
import com.kaju.datawalkblue.data.model.MapCacheInfo
import com.kaju.datawalkblue.data.model.PositionSource
import com.kaju.datawalkblue.data.model.TilePlan
import com.kaju.datawalkblue.data.model.UwbRangingData
import com.kaju.datawalkblue.data.model.WalkMapData
import com.kaju.datawalkblue.data.preferences.EstimationPreferences
import com.kaju.datawalkblue.data.preferences.CalibrationPreferences
import com.kaju.datawalkblue.data.repository.MapRepository
import com.kaju.datawalkblue.data.api.OverpassApi.DataEstimation
import com.kaju.datawalkblue.util.BuildingSpatialIndex
import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode
import com.kaju.datawalkblue.util.GeoUtils
import com.kaju.datawalkblue.util.PolygonUtils
import com.kaju.datawalkblue.util.PositionFusion
import com.kaju.datawalkblue.util.estimation.BaselineDevicePositionEstimator
import com.kaju.datawalkblue.util.estimation.DevicePositionEstimator
import com.kaju.datawalkblue.util.estimation.DeviceRangeObservation
import com.kaju.datawalkblue.util.estimation.EkfDevicePositionEstimator
import com.kaju.datawalkblue.util.estimation.ParticleDevicePositionEstimator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    
    private val repository = (application as DataWalkApplication).repository
    private val mapRepository = MapRepository(application)
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(application)
    private val estimationPreferences = EstimationPreferences(application)
    private val calibrationPreferences = CalibrationPreferences(application)

    private var buildingSpatialIndex: BuildingSpatialIndex? = null
    private var activeSessionId: Long? = null
    private var lastExportedSessionId: Long? = null

    private val lastDevicePointById = mutableMapOf<String, com.kaju.datawalkblue.util.CollisionDetector.Point>()
    private val _estimatorMode = MutableStateFlow(estimationPreferences.estimatorMode)
    val estimatorMode: StateFlow<EstimatorMode> = _estimatorMode

    private var devicePositionEstimator: DevicePositionEstimator = createEstimator(_estimatorMode.value)
    
    private val _uwbRangingData = MutableStateFlow<Map<String, UwbRangingData>>(emptyMap())
    val uwbRangingData: StateFlow<Map<String, UwbRangingData>> = _uwbRangingData
    
    private val _compassBearing = MutableStateFlow(0f)
    val compassBearing: StateFlow<Float> = _compassBearing
    
    private var uwbCapableDevices: Set<String> = emptySet()
    
    val locationCount = repository.locationCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    
    val uniqueDeviceCount = repository.uniqueDeviceCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    
    val collisionCount = repository.collisionCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    
    val recentDetections = repository.getRecentDetections(50)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    
    val allLocations = repository.allLocations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    
    val allSessions = repository.allSessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    
    private val _isTracking = MutableStateFlow(false)
    val isTracking: StateFlow<Boolean> = _isTracking
    
    private val _currentLocation = MutableStateFlow<LocationEntity?>(null)
    val currentLocation: StateFlow<LocationEntity?> = _currentLocation
    
    private val _mapData = MutableStateFlow<WalkMapData?>(null)
    val mapData: StateFlow<WalkMapData?> = _mapData

    private val _mapCacheInfo = MutableStateFlow<MapCacheInfo?>(null)
    val mapCacheInfo: StateFlow<MapCacheInfo?> = _mapCacheInfo
    
    private val _deviceLocations = MutableStateFlow<List<DeviceLocation>>(emptyList())
    val deviceLocations: StateFlow<List<DeviceLocation>> = _deviceLocations

    private val lastProcessedDetectionTimestampByDevice = mutableMapOf<String, Long>()
    
    init {
        viewModelScope.launch {
            val savedMap = mapRepository.loadSavedMap()
            savedMap?.let {
                _mapData.value = it
                buildingSpatialIndex = BuildingSpatialIndex(it)
            }
        }

        viewModelScope.launch {
            refreshMapCacheInfo()
        }
        
        viewModelScope.launch {
            recentDetections.collect { detections ->
                updateDeviceLocations(detections)
            }
        }
    }
    
    fun updateUwbRangingData(data: Map<String, UwbRangingData>) {
        _uwbRangingData.value = data
        viewModelScope.launch {
            updateDeviceLocations(recentDetections.value)
        }
    }
    
    fun updateCompassBearing(bearing: Float) {
        _compassBearing.value = bearing
    }
    
    fun updateUwbCapableDevices(ids: Set<String>) {
        uwbCapableDevices = ids
    }

    fun setEstimatorMode(mode: EstimatorMode) {
        if (_estimatorMode.value == mode) return
        estimationPreferences.estimatorMode = mode
        _estimatorMode.value = mode
        devicePositionEstimator = createEstimator(mode)
        lastProcessedDetectionTimestampByDevice.clear()
        lastDevicePointById.clear()
        viewModelScope.launch {
            updateDeviceLocations(recentDetections.value)
        }
    }
    
    fun isDeviceUwbCapable(hashedDeviceId: String): Boolean {
        return uwbCapableDevices.contains(hashedDeviceId)
    }
    
    private suspend fun updateDeviceLocations(detections: List<DeviceDetectionEntity>) {
        val deviceMap = mutableMapOf<String, MutableList<DeviceDetectionEntity>>()
        
        detections.forEach { detection ->
            deviceMap.getOrPut(detection.hashedDeviceId) { mutableListOf() }.add(detection)
        }
        
        val sessionId = activeSessionId

        val recentDetectionsByDevice = deviceMap.mapValues { (_, deviceDetections) ->
            deviceDetections
                .asSequence()
                .sortedByDescending { it.timestamp }
                .take(10)
                .toList()
        }

        val neededLocationIds = recentDetectionsByDevice.values
            .asSequence()
            .flatten()
            .map { it.locationId }
            .toSet()

        val locationById = mutableMapOf<Long, LocationEntity>()
        for (id in neededLocationIds) {
            repository.getLocationById(id)?.let { locationById[id] = it }
        }

        val detectionCountByDevice = mutableMapOf<String, Int>()
        for ((hashedId, dets) in deviceMap) {
            val count = if (sessionId != null) {
                repository.getDetectionCountForDeviceInSession(sessionId, hashedId)
            } else {
                dets.size
            }
            detectionCountByDevice[hashedId] = count
        }

        val locations = deviceMap.map { (hashedId, deviceDetections) ->
            val latestDetection = deviceDetections.maxByOrNull { it.timestamp }!!
            val latestLocation = locationById[latestDetection.locationId]
            val detectionCount = detectionCountByDevice[hashedId] ?: deviceDetections.size

            if (latestLocation != null) {
                val recent = recentDetectionsByDevice[hashedId].orEmpty()
                val lastPoint = lastDevicePointById[hashedId]
                
                val uwbData = _uwbRangingData.value[hashedId]
                val isUwbCapable = uwbCapableDevices.contains(hashedId) || uwbData != null
                val currentCompassBearing = _compassBearing.value

                val observations = recent
                    .mapNotNull { det ->
                        val loc = locationById[det.locationId] ?: return@mapNotNull null
                        if (!det.estimatedDistance.isFinite() || det.estimatedDistance <= 0.0) return@mapNotNull null
                        val weight = if (det.isBeyondMaxDistance) 0.2 else 1.0
                        DeviceRangeObservation(
                            phoneLat = loc.latitude,
                            phoneLon = loc.longitude,
                            rangeMeters = det.estimatedDistance,
                            timestampMs = det.timestamp,
                            weight = weight
                        )
                    }
                    .sortedBy { it.timestampMs }

                val lastProcessedTs = lastProcessedDetectionTimestampByDevice[hashedId] ?: 0L
                val newObservations = observations.filter { it.timestampMs > lastProcessedTs }
                val estimate = if (newObservations.isNotEmpty()) {
                    var last: com.kaju.datawalkblue.util.estimation.DeviceEstimate? = null
                    for (obs in newObservations) {
                        last = devicePositionEstimator.update(hashedId, obs) ?: last
                    }
                    lastProcessedDetectionTimestampByDevice[hashedId] = newObservations.last().timestampMs
                    last
                } else {
                    devicePositionEstimator.getLastEstimate(hashedId)
                }

                val rssiEstimatedPoint = estimate?.point
                    ?: lastPoint
                    ?: GeoUtils.offsetByMeters(
                        lat = latestLocation.latitude,
                        lon = latestLocation.longitude,
                        distanceMeters = latestDetection.estimatedDistance,
                        bearingDegrees = latestLocation.bearing?.toDouble() ?: 0.0
                    )

                val (estimatedPoint, positionSource) = if (uwbData != null && uwbData.hasValidDistance) {
                    val fusedPosition = PositionFusion.fusePositionWithUwb(
                        myLat = latestLocation.latitude,
                        myLon = latestLocation.longitude,
                        compassBearing = currentCompassBearing,
                        uwbData = uwbData,
                        rssiEstimatedPoint = rssiEstimatedPoint,
                        rssiDistanceMeters = latestDetection.estimatedDistance,
                        rssiBearingDegrees = latestLocation.bearing?.toDouble() ?: 0.0
                    )
                    com.kaju.datawalkblue.util.CollisionDetector.Point(
                        lat = fusedPosition.lat,
                        lon = fusedPosition.lon
                    ) to fusedPosition.source
                } else {
                    rssiEstimatedPoint to PositionSource.RSSI_ONLY
                }

                val index = buildingSpatialIndex
                var finalPoint = estimatedPoint
                var isInBuilding = false

                if (index != null) {
                    for (candidate in index.candidates(finalPoint.lat, finalPoint.lon)) {
                        if (finalPoint.lat < candidate.minLat || finalPoint.lat > candidate.maxLat) continue
                        if (finalPoint.lon < candidate.minLon || finalPoint.lon > candidate.maxLon) continue

                        if (PolygonUtils.isPointInPolygon(finalPoint, candidate.polygon)) {
                            finalPoint = PolygonUtils.adjustPointOutsidePolygon(finalPoint, candidate.polygon)
                            isInBuilding = true
                            break
                        }
                    }
                }

                lastDevicePointById[hashedId] = finalPoint
                
                DeviceLocation(
                    hashedId = hashedId,
                    lat = finalPoint.lat,
                    lon = finalPoint.lon,
                    detectionCount = detectionCount,
                    lastSeen = latestDetection.timestamp,
                    isInBuilding = isInBuilding || latestDetection.hasCollision,
                    isBeyondMaxDistance = latestDetection.isBeyondMaxDistance,
                    rawEstimatedDistance = latestDetection.rawEstimatedDistance,
                    isUwbSupported = isUwbCapable,
                    uwbDistance = uwbData?.distance,
                    uwbAzimuth = uwbData?.azimuth,
                    uwbElevation = uwbData?.elevation,
                    positionSource = positionSource,
                    estimatorMode = estimate?.mode,
                    confidence = estimate?.confidence,
                    rmsErrorMeters = estimate?.rmsErrorMeters
                )
            } else null
        }.filterNotNull()
        
        _deviceLocations.value = locations
    }

    private fun createEstimator(mode: EstimatorMode): DevicePositionEstimator {
        return when (mode) {
            EstimatorMode.BASELINE -> BaselineDevicePositionEstimator()
            EstimatorMode.EKF -> EkfDevicePositionEstimator(
                processNoisePosition = calibrationPreferences.ekfProcessNoisePosition,
                processNoiseVelocity = calibrationPreferences.ekfProcessNoiseVelocity,
                measurementNoise = calibrationPreferences.ekfMeasurementNoise,
                maxVelocity = calibrationPreferences.ekfMaxVelocity,
                adaptiveNoiseAlpha = if (calibrationPreferences.autoEkfMeasurementNoise) 0.10 else 0.0,
                adaptiveNoiseClamp = if (calibrationPreferences.autoEkfMeasurementNoise) 2.5 else 1.0
            )
            EstimatorMode.PARTICLE -> ParticleDevicePositionEstimator(
                particleCount = calibrationPreferences.particleCount,
                particleProcessNoise = calibrationPreferences.particleProcessNoise,
                particleVelocityBound = calibrationPreferences.particleVelocityBound,
                resampleThresholdFraction = calibrationPreferences.particleResampleThreshold,
                measurementNoise = calibrationPreferences.ekfMeasurementNoise
            )
        }
    }

    /**
     * Creates a fresh estimator instance for ad-hoc/offline use (e.g. replay),
     * using the current global calibration parameters.
     */
    fun newEstimator(mode: EstimatorMode): DevicePositionEstimator = createEstimator(mode)
    
    fun setTrackingState(isTracking: Boolean) {
        _isTracking.value = isTracking
    }

    fun setActiveSessionId(sessionId: Long?) {
        if (activeSessionId == sessionId) return
        activeSessionId = sessionId

        viewModelScope.launch {
            updateDeviceLocations(recentDetections.value)
        }
    }

    fun saveMapExportForSessionIfNeeded(sessionId: Long?, mapData: WalkMapData?) {
        if (sessionId == null || mapData == null) return
        if (lastExportedSessionId == sessionId) return
        lastExportedSessionId = sessionId

        viewModelScope.launch {
            mapRepository.saveWalkExport(mapData, sessionId)
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            repository.deleteSession(sessionId)
            mapRepository.deleteWalkExport(sessionId)
        }
    }

    suspend fun loadSession(sessionId: Long): WalkSessionEntity? {
        return repository.getSessionById(sessionId)
    }

    suspend fun loadSessionLocations(sessionId: Long): List<LocationEntity> {
        return repository.getLocationsForSession(sessionId)
    }

    suspend fun loadSessionDetections(sessionId: Long): List<DeviceDetectionEntity> {
        return repository.getDetectionsForSession(sessionId)
    }

    suspend fun loadSessionMap(sessionId: Long): WalkMapData? {
        return mapRepository.loadWalkExport(sessionId)
    }

    suspend fun exportSessionGeoJson(sessionId: Long): Result<Uri> = withContext(Dispatchers.IO) {
        try {
            val app = getApplication<Application>()
            val session = repository.getSessionById(sessionId) ?: return@withContext Result.failure(Exception("Session not found"))
            val locations = repository.getLocationsForSession(sessionId)
            val detections = repository.getDetectionsForSession(sessionId)

            val locationById = locations.associateBy { it.id }
            val sortedLocations = locations.sortedBy { it.timestamp }

            val exportDir = File(app.cacheDir, "exports").also { it.mkdirs() }
            val file = File(exportDir, "walk_${sessionId}.geojson")

            fun esc(value: String): String = value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")

            val sb = StringBuilder(1024 * 64)
            sb.append("{\"type\":\"FeatureCollection\",\"features\":[")

            var firstFeature = true
            fun sep() {
                if (firstFeature) firstFeature = false else sb.append(',')
            }

            if (sortedLocations.size >= 2) {
                sep()
                sb.append("{\"type\":\"Feature\",\"properties\":{")
                sb.append("\"kind\":\"track\",")
                sb.append("\"sessionId\":").append(sessionId).append(',')
                sb.append("\"startTime\":").append(session.startTime).append(',')
                sb.append("\"endTime\":").append(session.endTime ?: 0)
                sb.append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[")
                sortedLocations.forEachIndexed { idx, loc ->
                    if (idx > 0) sb.append(',')
                    sb.append('[').append(loc.longitude).append(',').append(loc.latitude).append(']')
                }
                sb.append("]}}")
            }

            val detectionsByDevice = detections
                .asSequence()
                .filter { locationById.containsKey(it.locationId) }
                .groupBy { it.hashedDeviceId }

            detectionsByDevice.forEach { (hashedId, dets) ->
                val sortedDets = dets.sortedBy { it.timestamp }
                if (sortedDets.isEmpty()) return@forEach

                val rawPoints = ArrayList<CollisionDetector.Point>()
                val fittedPoints = ArrayList<CollisionDetector.Point>()

                val windowSize = 10
                for (i in sortedDets.indices) {
                    val det = sortedDets[i]
                    val loc = locationById[det.locationId] ?: continue

                    val bearing = loc.bearing?.toDouble() ?: 0.0
                    val rawPoint = GeoUtils.offsetByMeters(
                        lat = loc.latitude,
                        lon = loc.longitude,
                        distanceMeters = det.estimatedDistance,
                        bearingDegrees = bearing
                    )
                    rawPoints.add(rawPoint)

                    val windowStart = (i - (windowSize - 1)).coerceAtLeast(0)
                    val window = sortedDets.subList(windowStart, i + 1)
                    val observations = window.mapNotNull { d ->
                        val l = locationById[d.locationId] ?: return@mapNotNull null
                        if (!d.estimatedDistance.isFinite() || d.estimatedDistance <= 0.0) return@mapNotNull null
                        val weight = if (d.isBeyondMaxDistance) 0.2 else 1.0
                        GeoUtils.RangeObservation(
                            lat = l.latitude,
                            lon = l.longitude,
                            distanceMeters = d.estimatedDistance,
                            weight = weight
                        )
                    }
                    val fitted = GeoUtils.estimatePositionFromRanges(observations) ?: rawPoint
                    fittedPoints.add(fitted)

                    sep()
                    sb.append("{\"type\":\"Feature\",\"properties\":{")
                    sb.append("\"kind\":\"device_point_raw\",")
                    sb.append("\"sessionId\":").append(sessionId).append(',')
                    sb.append("\"timestamp\":").append(det.timestamp).append(',')
                    sb.append("\"hashedDeviceId\":\"").append(esc(hashedId)).append("\",")
                    sb.append("\"estimatedDistance\":").append(det.estimatedDistance).append(',')
                    sb.append("\"rawEstimatedDistance\":").append(det.rawEstimatedDistance).append(',')
                    sb.append("\"isBeyondMaxDistance\":").append(if (det.isBeyondMaxDistance) "true" else "false").append(',')
                    sb.append("\"hasCollision\":").append(if (det.hasCollision) "true" else "false")
                    sb.append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                    sb.append(rawPoint.lon).append(',').append(rawPoint.lat)
                    sb.append("]}}")

                    sep()
                    sb.append("{\"type\":\"Feature\",\"properties\":{")
                    sb.append("\"kind\":\"device_point_fitted\",")
                    sb.append("\"sessionId\":").append(sessionId).append(',')
                    sb.append("\"timestamp\":").append(det.timestamp).append(',')
                    sb.append("\"hashedDeviceId\":\"").append(esc(hashedId)).append("\"")
                    sb.append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                    sb.append(fitted.lon).append(',').append(fitted.lat)
                    sb.append("]}}")
                }

                if (rawPoints.size >= 2) {
                    sep()
                    sb.append("{\"type\":\"Feature\",\"properties\":{")
                    sb.append("\"kind\":\"device_path_raw\",")
                    sb.append("\"sessionId\":").append(sessionId).append(',')
                    sb.append("\"hashedDeviceId\":\"").append(esc(hashedId)).append("\"")
                    sb.append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[")
                    rawPoints.forEachIndexed { idx, p ->
                        if (idx > 0) sb.append(',')
                        sb.append('[').append(p.lon).append(',').append(p.lat).append(']')
                    }
                    sb.append("]}}")
                }

                if (fittedPoints.size >= 2) {
                    sep()
                    sb.append("{\"type\":\"Feature\",\"properties\":{")
                    sb.append("\"kind\":\"device_path_fitted\",")
                    sb.append("\"sessionId\":").append(sessionId).append(',')
                    sb.append("\"hashedDeviceId\":\"").append(esc(hashedId)).append("\"")
                    sb.append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[")
                    fittedPoints.forEachIndexed { idx, p ->
                        if (idx > 0) sb.append(',')
                        sb.append('[').append(p.lon).append(',').append(p.lat).append(']')
                    }
                    sb.append("]}}")
                }
            }

            sortedLocations.forEach { loc ->
                sep()
                sb.append("{\"type\":\"Feature\",\"properties\":{")
                sb.append("\"kind\":\"location\",")
                sb.append("\"sessionId\":").append(sessionId).append(',')
                sb.append("\"locationId\":").append(loc.id).append(',')
                sb.append("\"timestamp\":").append(loc.timestamp).append(',')
                sb.append("\"accuracy\":").append(loc.accuracy)
                loc.altitude?.let { sb.append(",\"altitude\":").append(it) }
                loc.speed?.let { sb.append(",\"speed\":").append(it) }
                loc.bearing?.let { sb.append(",\"bearing\":").append(it) }
                sb.append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                sb.append(loc.longitude).append(',').append(loc.latitude)
                sb.append("]}}")
            }

            detections.forEach { det ->
                val loc = locationById[det.locationId] ?: return@forEach

                sep()
                sb.append("{\"type\":\"Feature\",\"properties\":{")
                sb.append("\"kind\":\"detection\",")
                sb.append("\"sessionId\":").append(sessionId).append(',')
                sb.append("\"timestamp\":").append(det.timestamp).append(',')
                sb.append("\"hashedDeviceId\":\"").append(esc(det.hashedDeviceId)).append("\",")
                det.deviceName?.let { sb.append("\"deviceName\":\"").append(esc(it)).append("\",") }
                det.vendorName?.let { sb.append("\"vendorName\":\"").append(esc(it)).append("\",") }
                sb.append("\"rssi\":").append(det.rssi).append(',')
                sb.append("\"estimatedDistance\":").append(det.estimatedDistance).append(',')
                sb.append("\"rawEstimatedDistance\":").append(det.rawEstimatedDistance).append(',')
                sb.append("\"isBeyondMaxDistance\":").append(if (det.isBeyondMaxDistance) "true" else "false").append(',')
                sb.append("\"hasCollision\":").append(if (det.hasCollision) "true" else "false")
                det.txPowerLevel?.let { sb.append(",\"txPowerLevel\":").append(it) }
                sb.append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                sb.append(loc.longitude).append(',').append(loc.latitude)
                sb.append("]}}")
            }

            sb.append("]}")
            file.writeText(sb.toString())

            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            Result.success(uri)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    fun updateCurrentLocation(location: LocationEntity?) {
        _currentLocation.value = location
    }

    fun requestSingleLocation() {
        if (!hasAnyLocationPermission()) return

        viewModelScope.launch {
            try {
                val tokenSource = CancellationTokenSource()
                val location = fusedLocationClient
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
                    .await()

                if (location != null) {
                    _currentLocation.value = LocationEntity(
                        timestamp = System.currentTimeMillis(),
                        sessionId = null,
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracy = location.accuracy,
                        altitude = if (location.hasAltitude()) location.altitude else null,
                        speed = if (location.hasSpeed()) location.speed else null,
                        bearing = if (location.hasBearing()) location.bearing else null
                    )
                }
            } catch (_: SecurityException) {
                // Permissions not granted or revoked.
            } catch (_: Exception) {
                // Ignore transient location failures.
            }
        }
    }

    private fun hasAnyLocationPermission(): Boolean {
        val app = getApplication<Application>()
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }
    
    suspend fun estimateMapSize(boundingBox: BoundingBox): Result<DataEstimation> {
        return mapRepository.estimateDownloadSize(boundingBox)
    }

    suspend fun planTiles(boundingBox: BoundingBox): TilePlan {
        return mapRepository.planTiles(boundingBox)
    }
    
    suspend fun downloadMap(boundingBox: BoundingBox): Result<WalkMapData> {
        return downloadMap(boundingBox, DownloadMode.CACHE)
    }

    suspend fun downloadMap(boundingBox: BoundingBox, mode: DownloadMode): Result<WalkMapData> {
        val result = mapRepository.downloadMap(boundingBox, mode)
        result.onSuccess { mapData ->
            _mapData.value = mapData
            buildingSpatialIndex = BuildingSpatialIndex(mapData)
            refreshMapCacheInfo()
        }
        return result
    }
    
    fun setMapData(mapData: WalkMapData) {
        _mapData.value = mapData
        buildingSpatialIndex = BuildingSpatialIndex(mapData)
        refreshMapCacheInfo()
    }
    
    fun clearMapData() {
        _mapData.value = null
        mapRepository.clearCurrentMap()
        buildingSpatialIndex = null
        viewModelScope.launch {
            refreshMapCacheInfo()
        }
    }

    fun refreshMapCacheInfo() {
        viewModelScope.launch {
            _mapCacheInfo.value = mapRepository.getMapCacheInfo()
        }
    }
    
    fun deleteAllData() {
        viewModelScope.launch {
            repository.deleteAllData()
        }
    }
    
    fun deleteOldData(daysOld: Int) {
        viewModelScope.launch {
            val cutoffTime = System.currentTimeMillis() - (daysOld * 24 * 60 * 60 * 1000L)
            repository.deleteOldData(cutoffTime)
        }
    }
}
