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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.data.entity.DeviceDetectionEntity
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.data.model.DeviceLocation
import com.kaju.datawalkblue.data.model.WalkMapData
import com.kaju.datawalkblue.ui.viewmodel.MainViewModel
import com.kaju.datawalkblue.util.BuildingSpatialIndex
import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.GeoUtils
import com.kaju.datawalkblue.util.PolygonUtils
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

        return LocationEntity(
            timestamp = t,
            sessionId = prev.sessionId,
            latitude = lat,
            longitude = lon,
            accuracy = accuracy,
            altitude = null,
            speed = null,
            bearing = null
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

    val deviceLocations = remember(detectionsUpToNow, locationById) {
        detectionsUpToNow
            .groupBy { it.hashedDeviceId }
            .mapNotNull { (hashedId, dets) ->
                val latest = dets.maxByOrNull { it.timestamp } ?: return@mapNotNull null
                val loc = locationById[latest.locationId] ?: return@mapNotNull null

                val observations = dets
                    .asSequence()
                    .sortedByDescending { it.timestamp }
                    .take(10)
                    .mapNotNull { det ->
                        val l = locationById[det.locationId] ?: return@mapNotNull null
                        if (!det.estimatedDistance.isFinite() || det.estimatedDistance <= 0.0) return@mapNotNull null
                        val weight = if (det.isBeyondMaxDistance) 0.2 else 1.0
                        GeoUtils.RangeObservation(
                            lat = l.latitude,
                            lon = l.longitude,
                            distanceMeters = det.estimatedDistance,
                            weight = weight
                        )
                    }
                    .toList()

                val fitted = GeoUtils.estimatePositionFromRanges(observations)
                val point = fitted ?: GeoUtils.offsetByMeters(
                    lat = loc.latitude,
                    lon = loc.longitude,
                    distanceMeters = latest.estimatedDistance,
                    bearingDegrees = loc.bearing?.toDouble() ?: 0.0
                )

                val snapped = snapToBuildings(point)

                DeviceLocation(
                    hashedId = hashedId,
                    lat = snapped.first.lat,
                    lon = snapped.first.lon,
                    detectionCount = dets.size,
                    lastSeen = latest.timestamp,
                    isInBuilding = snapped.second || latest.hasCollision,
                    isBeyondMaxDistance = latest.isBeyondMaxDistance,
                    rawEstimatedDistance = latest.rawEstimatedDistance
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

    val selectedFittedPath = remember(selectedDeviceId, detections, locationById, currentTime) {
        val selected = selectedDeviceId ?: return@remember null
        val t = currentTime ?: return@remember null

        val selectedDets = detections
            .asSequence()
            .filter { it.hashedDeviceId == selected && it.timestamp <= t }
            .sortedBy { it.timestamp }
            .toList()

        if (selectedDets.isEmpty()) return@remember null

        val windowSize = 10
        val fittedPoints = ArrayList<CollisionDetector.Point>(selectedDets.size)

        for (i in selectedDets.indices) {
            val windowStart = (i - (windowSize - 1)).coerceAtLeast(0)
            val window = selectedDets.subList(windowStart, i + 1)

            val observations = window.mapNotNull { det ->
                val l = locationById[det.locationId] ?: return@mapNotNull null
                if (!det.estimatedDistance.isFinite() || det.estimatedDistance <= 0.0) return@mapNotNull null
                val weight = if (det.isBeyondMaxDistance) 0.2 else 1.0
                GeoUtils.RangeObservation(
                    lat = l.latitude,
                    lon = l.longitude,
                    distanceMeters = det.estimatedDistance,
                    weight = weight
                )
            }

            val loc = locationById[window.last().locationId]

            val fitted = GeoUtils.estimatePositionFromRanges(observations)
            val point = fitted ?: run {
                val baseLoc = loc ?: return@run null
                GeoUtils.offsetByMeters(
                    lat = baseLoc.latitude,
                    lon = baseLoc.longitude,
                    distanceMeters = window.last().estimatedDistance,
                    bearingDegrees = baseLoc.bearing?.toDouble() ?: 0.0
                )
            }

            if (point != null) {
                fittedPoints.add(snapToBuildings(point).first)
            }
        }

        if (fittedPoints.size < 2) null else fittedPoints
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

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFFF5F5DC))
                                .pointerInput(Unit) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        scale = (scale * zoom).coerceIn(0.5f, 10f)
                                        offsetX += pan.x
                                        offsetY += pan.y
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
                                                Text("Fitted")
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
