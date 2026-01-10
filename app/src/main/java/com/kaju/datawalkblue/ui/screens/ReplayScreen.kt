package com.kaju.datawalkblue.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.data.entity.DeviceDetectionEntity
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.data.model.DeviceLocation
import com.kaju.datawalkblue.data.model.WalkMapData
import com.kaju.datawalkblue.ui.viewmodel.MainViewModel
import com.kaju.datawalkblue.ui.util.applyZoomPanGesture
import com.kaju.datawalkblue.util.BuildingSpatialIndex
import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode
import com.kaju.datawalkblue.util.GeoUtils
import com.kaju.datawalkblue.util.PolygonUtils
import com.kaju.datawalkblue.util.estimation.DevicePositionEstimator
import com.kaju.datawalkblue.util.estimation.DeviceRangeObservation
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplayScreen(
    sessionId: Long,
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    var sessionStartTime by remember { mutableStateOf<Long?>(null) }
    var sessionEndTime by remember { mutableStateOf<Long?>(null) }

    var mapData by remember { mutableStateOf<WalkMapData?>(null) }
    var locations by remember { mutableStateOf<List<LocationEntity>>(emptyList()) }
    var detections by remember { mutableStateOf<List<DeviceDetectionEntity>>(emptyList()) }

    var isPlaying by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(1f) }

    var selectedDeviceId by remember { mutableStateOf<String?>(null) }

    var showSingleDetections by remember { mutableStateOf(true) }
    var showMultipleDetections by remember { mutableStateOf(true) }
    var hideOtherDevices by remember { mutableStateOf(false) }

    var showBuildings by remember { mutableStateOf(true) }
    var showStreets by remember { mutableStateOf(true) }
    var showDevices by remember { mutableStateOf(true) }
    var showPath by remember { mutableStateOf(true) }
    var showSelectedRaw by remember { mutableStateOf(true) }
    var showSelectedFitted by remember { mutableStateOf(true) }

    var showRuntime by remember { mutableStateOf(true) }

    var replayEstimatorMode by remember { mutableStateOf(EstimatorMode.BASELINE) }
    var showEstimatorMenu by remember { mutableStateOf(false) }

    LaunchedEffect(sessionId) {
        isLoading = true
        error = null
        isPlaying = false
        try {
            val session = viewModel.loadSession(sessionId)
            mapData = viewModel.loadSessionMap(sessionId)
            locations = viewModel.loadSessionLocations(sessionId)
            detections = viewModel.loadSessionDetections(sessionId)

            sessionStartTime = session?.startTime ?: locations.firstOrNull()?.timestamp
            sessionEndTime = session?.endTime ?: locations.lastOrNull()?.timestamp
            progress = 1f
            selectedDeviceId = null
            replayEstimatorMode = viewModel.estimatorMode.value
        } catch (e: Exception) {
            error = e.message ?: "Failed to load replay"
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(isPlaying, locations) {
        if (!isPlaying) return@LaunchedEffect
        if (locations.isEmpty()) return@LaunchedEffect

        while (isPlaying && progress < 1f) {
            delay(100)
            progress = (progress + 0.005f).coerceAtMost(1f)
        }
        if (progress >= 1f) {
            isPlaying = false
        }
    }

    val sessionStart = sessionStartTime
    val sessionEnd = sessionEndTime

    fun interpolateBearingDegrees(a: Float?, b: Float?, alpha: Double): Float? {
        val aa = a?.toDouble()
        val bb = b?.toDouble()
        if (aa == null && bb == null) return null
        if (aa == null) return b
        if (bb == null) return a

        // interpolate shortest arc on circle in degrees
        var delta = (bb - aa) % 360.0
        if (delta > 180.0) delta -= 360.0
        if (delta < -180.0) delta += 360.0
        val out = (aa + delta * alpha) % 360.0
        return (if (out < 0.0) out + 360.0 else out).toFloat()
    }

    fun formatRuntime(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format("%02d:%02d", minutes, seconds)
    }

    fun interpolatedLocationAtTime(t: Long, locs: List<LocationEntity>): LocationEntity? {
        if (locs.isEmpty()) return null
        if (locs.size == 1) return locs.first()

        var prev: LocationEntity? = null
        var next: LocationEntity? = null

        for (loc in locs) {
            if (loc.timestamp <= t) {
                prev = loc
            } else {
                next = loc
                break
            }
        }

        if (prev == null) return locs.first()
        if (next == null) return prev
        if (next.timestamp <= prev.timestamp) return prev

        val dt = (next.timestamp - prev.timestamp).coerceAtLeast(1)
        val alpha = ((t - prev.timestamp).toDouble() / dt.toDouble()).coerceIn(0.0, 1.0)

        val lat = prev.latitude + (next.latitude - prev.latitude) * alpha
        val lon = prev.longitude + (next.longitude - prev.longitude) * alpha
        val accuracy = maxOf(prev.accuracy, next.accuracy)
        val bearing = interpolateBearingDegrees(prev.bearing, next.bearing, alpha)

        return LocationEntity(
            timestamp = t,
            sessionId = prev.sessionId,
            latitude = lat,
            longitude = lon,
            accuracy = accuracy,
            altitude = null,
            speed = null,
            bearing = bearing
        )
    }

    val currentTime = if (sessionStart != null && sessionEnd != null) {
        (sessionStart + ((sessionEnd - sessionStart) * progress).toLong())
    } else {
        null
    }

    val interpolatedLocation = if (currentTime != null) {
        interpolatedLocationAtTime(currentTime, locations)
    } else null

    val currentLocation = interpolatedLocation

    val pathUpToNowBase = if (currentTime != null) {
        locations.filter { it.timestamp <= currentTime }
    } else {
        emptyList()
    }

    val pathUpToNow = if (
        currentTime != null &&
        interpolatedLocation != null &&
        pathUpToNowBase.isNotEmpty() &&
        pathUpToNowBase.last().timestamp < currentTime
    ) {
        pathUpToNowBase + interpolatedLocation
    } else {
        pathUpToNowBase
    }

    val detectionsUpToNow = if (currentTime != null) {
        detections.filter { it.timestamp <= currentTime }
    } else {
        emptyList()
    }

    val locationById = remember(locations) { locations.associateBy { it.id } }
    val buildingIndex = remember(mapData) { mapData?.let { BuildingSpatialIndex(it) } }

    fun snapToBuildings(point: CollisionDetector.Point): Pair<CollisionDetector.Point, Boolean> {
        val index = buildingIndex ?: return point to false
        for (candidate in index.candidates(point.lat, point.lon)) {
            if (point.lat < candidate.minLat || point.lat > candidate.maxLat) continue
            if (point.lon < candidate.minLon || point.lon > candidate.maxLon) continue

            if (PolygonUtils.isPointInPolygon(point, candidate.polygon)) {
                return PolygonUtils.adjustPointOutsidePolygon(point, candidate.polygon) to true
            }
        }
        return point to false
    }

    data class TimelineEntry(
        val timestamp: Long,
        val point: CollisionDetector.Point,
        val isInBuilding: Boolean,
        val confidence: Double?,
        val rmsErrorMeters: Double?
    )

    fun createEstimator(mode: EstimatorMode): DevicePositionEstimator = viewModel.newEstimator(mode)

    fun latestBefore(entries: List<TimelineEntry>, t: Long): TimelineEntry? {
        if (entries.isEmpty()) return null
        // entries are time-sorted
        var lo = 0
        var hi = entries.lastIndex
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val ts = entries[mid].timestamp
            if (ts <= t) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return if (best >= 0) entries[best] else null
    }

    // Precompute estimator output per device for this session + mode (cached by remember).
    val estimatorTimelineByDevice = remember(detections, locationById, replayEstimatorMode, buildingIndex) {
        val grouped = detections
            .asSequence()
            .filter { locationById.containsKey(it.locationId) }
            .groupBy { it.hashedDeviceId }

        grouped.mapValues { (deviceId, dets) ->
            val estimator = createEstimator(replayEstimatorMode)
            val sorted = dets.sortedBy { it.timestamp }
            val timeline = ArrayList<TimelineEntry>(sorted.size)

            for (det in sorted) {
                val loc = locationById[det.locationId] ?: continue
                if (!det.estimatedDistance.isFinite() || det.estimatedDistance <= 0.0) continue
                val w = if (det.isBeyondMaxDistance) 0.2 else 1.0
                val obs = DeviceRangeObservation(
                    phoneLat = loc.latitude,
                    phoneLon = loc.longitude,
                    rangeMeters = det.estimatedDistance,
                    timestampMs = det.timestamp,
                    weight = w
                )
                val est = estimator.update(deviceId, obs) ?: continue
                val snapped = snapToBuildings(est.point)
                timeline.add(
                    TimelineEntry(
                        timestamp = det.timestamp,
                        point = snapped.first,
                        isInBuilding = snapped.second || det.hasCollision,
                        confidence = est.confidence,
                        rmsErrorMeters = est.rmsErrorMeters
                    )
                )
            }

            timeline
        }
    }

    val deviceLocations = remember(detectionsUpToNow, locationById, estimatorTimelineByDevice, currentTime) {
        val t = currentTime ?: return@remember emptyList()

        detectionsUpToNow
            .groupBy { it.hashedDeviceId }
            .mapNotNull { (hashedId, dets) ->
                val latest = dets.maxByOrNull { it.timestamp } ?: return@mapNotNull null
                val loc = locationById[latest.locationId] ?: return@mapNotNull null

                val estimated = estimatorTimelineByDevice[hashedId]?.let { latestBefore(it, t) }

                val point = estimated?.point ?: GeoUtils.offsetByMeters(
                    lat = loc.latitude,
                    lon = loc.longitude,
                    distanceMeters = latest.estimatedDistance,
                    bearingDegrees = loc.bearing?.toDouble() ?: 0.0
                )

                val snapped = if (estimated != null) (estimated.point to estimated.isInBuilding) else snapToBuildings(point)

                DeviceLocation(
                    hashedId = hashedId,
                    lat = snapped.first.lat,
                    lon = snapped.first.lon,
                    detectionCount = dets.size,
                    lastSeen = latest.timestamp,
                    isInBuilding = snapped.second || latest.hasCollision,
                    isBeyondMaxDistance = latest.isBeyondMaxDistance,
                    rawEstimatedDistance = latest.rawEstimatedDistance,
                    estimatorMode = replayEstimatorMode,
                    confidence = estimated?.confidence,
                    rmsErrorMeters = estimated?.rmsErrorMeters
                )
            }
    }

    val filteredDeviceLocations = remember(deviceLocations, showSingleDetections, showMultipleDetections, selectedDeviceId, hideOtherDevices) {
        val base = deviceLocations.filter { device ->
            val isSingle = device.detectionCount <= 1
            (isSingle && showSingleDetections) || (!isSingle && showMultipleDetections)
        }

        val selected = selectedDeviceId
        if (hideOtherDevices && selected != null) {
            base.filter { it.hashedId == selected }
        } else {
            base
        }
    }

    val selectedRawPath = remember(selectedDeviceId, detections, locationById, currentTime) {
        val selected = selectedDeviceId ?: return@remember null
        val t = currentTime ?: return@remember null

        val points = detections
            .asSequence()
            .filter { it.hashedDeviceId == selected && it.timestamp <= t }
            .sortedBy { it.timestamp }
            .mapNotNull { det ->
                val loc = locationById[det.locationId] ?: return@mapNotNull null
                val p = GeoUtils.offsetByMeters(
                    lat = loc.latitude,
                    lon = loc.longitude,
                    distanceMeters = det.estimatedDistance,
                    bearingDegrees = loc.bearing?.toDouble() ?: 0.0
                )
                snapToBuildings(p).first
            }
            .toList()

        points
    }

    val selectedFittedPath = remember(selectedDeviceId, estimatorTimelineByDevice, currentTime) {
        val selected = selectedDeviceId ?: return@remember null
        val t = currentTime ?: return@remember null
        val entries = estimatorTimelineByDevice[selected].orEmpty()
        val points = entries
            .asSequence()
            .filter { it.timestamp <= t }
            .map { it.point }
            .toList()

        if (points.size < 2) null else points
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Replay") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                error != null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(error ?: "Error")
                    }
                }
                mapData == null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No exported map data found for this walk.")
                    }
                }
                else -> {
                    var scale by remember { mutableFloatStateOf(1f) }
                    var offsetX by remember { mutableFloatStateOf(0f) }
                    var offsetY by remember { mutableFloatStateOf(0f) }
                    var viewportCenter by remember { mutableStateOf(Offset.Zero) }
                    val minScale = 0.25f
                    val maxScale = 50f

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFFF5F5DC))
                                .onSizeChanged { viewportCenter = Offset(it.width / 2f, it.height / 2f) }
                                .pointerInput(Unit) {
                                    detectTransformGestures { centroid, pan, zoom, _ ->
                                        val (s, o) = applyZoomPanGesture(
                                            oldScale = scale,
                                            oldOffset = Offset(offsetX, offsetY),
                                            centroid = centroid,
                                            pan = pan,
                                            zoom = zoom,
                                            minScale = minScale,
                                            maxScale = maxScale,
                                            viewportCenter = viewportCenter
                                        )
                                        scale = s
                                        offsetX = o.x
                                        offsetY = o.y
                                    }
                                }
                        ) {
                            VectorMapCanvas(
                                mapData = mapData!!,
                                currentLocation = currentLocation,
                                deviceLocations = filteredDeviceLocations,
                                locationHistory = pathUpToNow,
                                scale = scale,
                                offsetX = offsetX,
                                offsetY = offsetY,
                                showBuildings = showBuildings,
                                showStreets = showStreets,
                                showDevices = showDevices,
                                showPath = showPath,
                                compassBearing = currentLocation?.bearing ?: 0f,
                                selectedDeviceId = selectedDeviceId,
                                highlightPath = if (showSelectedFitted) selectedFittedPath else null,
                                highlightPathSecondary = if (showSelectedRaw) selectedRawPath else null,
                                onDeviceTap = { tapped ->
                                    selectedDeviceId = tapped
                                    hideOtherDevices = false
                                },
                                onBackgroundTap = {
                                    selectedDeviceId = null
                                    hideOtherDevices = false
                                }
                            )
                        }

                        Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                FilterChip(
                                    selected = showBuildings,
                                    onClick = { showBuildings = !showBuildings },
                                    label = { Text("Buildings") },
                                    leadingIcon = if (showBuildings) {
                                        { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = showStreets,
                                    onClick = { showStreets = !showStreets },
                                    label = { Text("Streets") },
                                    leadingIcon = if (showStreets) {
                                        { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = showDevices,
                                    onClick = { showDevices = !showDevices },
                                    label = { Text("Devices") },
                                    leadingIcon = if (showDevices) {
                                        { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = showPath,
                                    onClick = { showPath = !showPath },
                                    label = { Text("Path") },
                                    leadingIcon = if (showPath) {
                                        { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    AssistChip(
                                        onClick = { showEstimatorMenu = true },
                                        label = {
                                            Text(
                                                when (replayEstimatorMode) {
                                                    EstimatorMode.BASELINE -> "Mode: Baseline"
                                                    EstimatorMode.EKF -> "Mode: EKF"
                                                    EstimatorMode.PARTICLE -> "Mode: Particle"
                                                }
                                            )
                                        },
                                        leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) }
                                    )

                                    DropdownMenu(
                                        expanded = showEstimatorMenu,
                                        onDismissRequest = { showEstimatorMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Baseline (LS + Kalman)") },
                                            onClick = {
                                                replayEstimatorMode = EstimatorMode.BASELINE
                                                showEstimatorMenu = false
                                            },
                                            leadingIcon = if (replayEstimatorMode == EstimatorMode.BASELINE) {
                                                { Icon(Icons.Default.Check, contentDescription = null) }
                                            } else null
                                        )
                                        DropdownMenuItem(
                                            text = { Text("EKF") },
                                            onClick = {
                                                replayEstimatorMode = EstimatorMode.EKF
                                                showEstimatorMenu = false
                                            },
                                            leadingIcon = if (replayEstimatorMode == EstimatorMode.EKF) {
                                                { Icon(Icons.Default.Check, contentDescription = null) }
                                            } else null
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Particle Filter") },
                                            onClick = {
                                                replayEstimatorMode = EstimatorMode.PARTICLE
                                                showEstimatorMenu = false
                                            },
                                            leadingIcon = if (replayEstimatorMode == EstimatorMode.PARTICLE) {
                                                { Icon(Icons.Default.Check, contentDescription = null) }
                                            } else null
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                FilterChip(
                                    selected = showSingleDetections,
                                    onClick = { showSingleDetections = !showSingleDetections },
                                    label = { Text("Single") },
                                    leadingIcon = if (showSingleDetections) {
                                        { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = showMultipleDetections,
                                    onClick = { showMultipleDetections = !showMultipleDetections },
                                    label = { Text("Multiple") },
                                    leadingIcon = if (showMultipleDetections) {
                                        { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            if (selectedDeviceId != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    FilterChip(
                                        selected = showSelectedRaw,
                                        onClick = { showSelectedRaw = !showSelectedRaw },
                                        label = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Canvas(modifier = Modifier.size(width = 22.dp, height = 10.dp)) {
                                                    drawLine(
                                                        color = Color(0xFFE91E63),
                                                        start = Offset(0f, size.height / 2f),
                                                        end = Offset(size.width, size.height / 2f),
                                                        strokeWidth = 3f,
                                                        pathEffect = PathEffect.dashPathEffect(
                                                            floatArrayOf(8f, 6f),
                                                            0f
                                                        )
                                                    )
                                                }
                                                Text("Raw")
                                            }
                                        },
                                        leadingIcon = if (showSelectedRaw) {
                                            { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                        } else null,
                                        modifier = Modifier.weight(1f)
                                    )
                                    FilterChip(
                                        selected = showSelectedFitted,
                                        onClick = { showSelectedFitted = !showSelectedFitted },
                                        label = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Canvas(modifier = Modifier.size(width = 22.dp, height = 10.dp)) {
                                                    drawLine(
                                                        color = Color(0xFFE91E63),
                                                        start = Offset(0f, size.height / 2f),
                                                        end = Offset(size.width, size.height / 2f),
                                                        strokeWidth = 3f
                                                    )
                                                }
                                                Text("Estimated")
                                            }
                                        },
                                        leadingIcon = if (showSelectedFitted) {
                                            { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                        } else null,
                                        modifier = Modifier.weight(1f)
                                    )
                                    FilterChip(
                                        selected = hideOtherDevices,
                                        onClick = { hideOtherDevices = !hideOtherDevices },
                                        label = { Text("Hide others") },
                                        leadingIcon = if (hideOtherDevices) {
                                            { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                        } else null,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Slider(
                            value = progress,
                            onValueChange = {
                                isPlaying = false
                                progress = it
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    if (progress >= 1f) {
                                        progress = 0f
                                        isPlaying = true
                                    } else {
                                        isPlaying = !isPlaying
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(if (isPlaying) "Pause" else "Play")
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = showRuntime,
                                        onClick = { showRuntime = true },
                                        label = { Text("Runtime") },
                                        leadingIcon = if (showRuntime) {
                                            { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                        } else null
                                    )
                                    FilterChip(
                                        selected = !showRuntime,
                                        onClick = { showRuntime = false },
                                        label = { Text("%") },
                                        leadingIcon = if (!showRuntime) {
                                            { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(16.dp)) }
                                        } else null
                                    )
                                }

                                val label = if (showRuntime && sessionStart != null && sessionEnd != null) {
                                    val durationMs = (sessionEnd - sessionStart).coerceAtLeast(1)
                                    val elapsedMs = (durationMs * progress).toLong().coerceIn(0, durationMs)
                                    "${formatRuntime(elapsedMs)} / ${formatRuntime(durationMs)}"
                                } else {
                                    "${(progress * 100).toInt()}%"
                                }

                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }

                        if (selectedDeviceId != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            AssistChip(
                                onClick = { selectedDeviceId = null },
                                label = { Text("Selected: ${selectedDeviceId!!.take(10)}…") }
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Points: ${pathUpToNow.size}")
                            Text("Detections: ${detectionsUpToNow.size}")
                            Text("Devices: ${deviceLocations.size}")
                        }
                    }
                }
            }
        }
    }
}
