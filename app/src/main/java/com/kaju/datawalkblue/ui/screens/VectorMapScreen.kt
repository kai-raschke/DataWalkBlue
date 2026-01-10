package com.kaju.datawalkblue.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.data.model.DeviceLocation
import com.kaju.datawalkblue.data.model.FeatureType
import com.kaju.datawalkblue.data.model.WalkMapData
import com.kaju.datawalkblue.ui.util.applyZoomPanGesture
import com.kaju.datawalkblue.util.CollisionDetector
import com.kaju.datawalkblue.util.EstimatorMode
import com.kaju.datawalkblue.util.GeoUtils
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VectorMapScreen(
    mapData: WalkMapData?,
    currentLocation: LocationEntity?,
    deviceLocations: List<DeviceLocation>,
    locationHistory: List<LocationEntity>,
    estimatorMode: EstimatorMode = EstimatorMode.BASELINE,
    onEstimatorModeChanged: (EstimatorMode) -> Unit = {},
    compassBearing: Float = 0f,
    onNavigateBack: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var viewportCenter by remember { mutableStateOf(Offset.Zero) }
    val minScale = 0.25f
    val maxScale = 50f
    var showBuildings by remember { mutableStateOf(true) }
    var showStreets by remember { mutableStateOf(true) }
    var showDevices by remember { mutableStateOf(true) }
    var showPath by remember { mutableStateOf(true) }
    var keepScreenOn by remember { mutableStateOf(false) }
    var showEstimatorMenu by remember { mutableStateOf(false) }
    var selectedDeviceId by remember { mutableStateOf<String?>(null) }

    val view = LocalView.current
    DisposableEffect(keepScreenOn) {
        val previous = view.keepScreenOn
        view.keepScreenOn = keepScreenOn
        onDispose {
            view.keepScreenOn = previous
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Live Map") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        scale = 1f
                        offsetX = 0f
                        offsetY = 0f
                    }) {
                        Icon(Icons.Default.CenterFocusStrong, contentDescription = "Reset View")
                    }

                    Box {
                        IconButton(onClick = { showEstimatorMenu = true }) {
                            Icon(Icons.Default.Tune, contentDescription = "Estimation mode")
                        }

                        DropdownMenu(
                            expanded = showEstimatorMenu,
                            onDismissRequest = { showEstimatorMenu = false }
                        ) {
                            EstimatorModeMenuItem(
                                title = "Baseline (LS + Kalman)",
                                selected = estimatorMode == EstimatorMode.BASELINE,
                                onClick = {
                                    onEstimatorModeChanged(EstimatorMode.BASELINE)
                                    showEstimatorMenu = false
                                }
                            )
                            EstimatorModeMenuItem(
                                title = "EKF",
                                selected = estimatorMode == EstimatorMode.EKF,
                                onClick = {
                                    onEstimatorModeChanged(EstimatorMode.EKF)
                                    showEstimatorMenu = false
                                }
                            )
                            EstimatorModeMenuItem(
                                title = "Particle Filter",
                                selected = estimatorMode == EstimatorMode.PARTICLE,
                                onClick = {
                                    onEstimatorModeChanged(EstimatorMode.PARTICLE)
                                    showEstimatorMenu = false
                                }
                            )
                        }
                    }

                    IconButton(onClick = { keepScreenOn = !keepScreenOn }) {
                        Icon(
                            imageVector = if (keepScreenOn) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = "Keep screen on"
                        )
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
            if (mapData == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocationOff,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "No map data available",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Start a new walk to download map data",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                ) {
                    // Map canvas (background layer)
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
                            mapData = mapData,
                            currentLocation = currentLocation,
                            deviceLocations = deviceLocations,
                            locationHistory = locationHistory,
                            scale = scale,
                            offsetX = offsetX,
                            offsetY = offsetY,
                            showBuildings = showBuildings,
                            showStreets = showStreets,
                            showDevices = showDevices,
                            showPath = showPath,
                            compassBearing = compassBearing,
                            selectedDeviceId = selectedDeviceId,
                            onDeviceTap = { selectedDeviceId = it },
                            onBackgroundTap = { selectedDeviceId = null }
                        )

                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                        ) {
                            FloatingActionButton(
                                onClick = { scale = (scale * 1.5f).coerceAtMost(maxScale) },
                                modifier = Modifier.size(40.dp),
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Zoom In")
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            FloatingActionButton(
                                onClick = { scale = (scale / 1.5f).coerceAtLeast(minScale) },
                                modifier = Modifier.size(40.dp),
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Zoom Out")
                            }
                        }

                        MapLegend(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                        )

                        Card(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp)
                            ) {
                                Text(
                                    text = "${mapData.buildings.size} buildings",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Text(
                                    text = "${mapData.streets.size} streets",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Text(
                                    text = "${deviceLocations.size} devices",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                selectedDeviceId?.let { id ->
                                    val device = deviceLocations.firstOrNull { it.hashedId == id }
                                    val loc = currentLocation
                                    if (device != null && loc != null) {
                                        val bearingToDevice = GeoUtils.bearingDegrees(
                                            loc.latitude, loc.longitude,
                                            device.lat, device.lon
                                        )
                                        val distMeters = GeoUtils.distanceMeters(
                                            loc.latitude, loc.longitude,
                                            device.lat, device.lon
                                        )

                                        Spacer(modifier = Modifier.height(6.dp))
                                        HorizontalDivider()
                                        Spacer(modifier = Modifier.height(6.dp))

                                        Text(
                                            text = "Selected: ${id.take(10)}…",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        Text(
                                            text = String.format("Bearing: %.0f°  Distance: %.1fm", bearingToDevice, distMeters),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        device.confidence?.let { c ->
                                            Text(
                                                text = String.format("Confidence: %.0f%%", (c * 100.0)),
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    
                    // Filter chips (overlay layer)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .align(Alignment.TopCenter),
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
                }
            }
        }
    }
}

@Composable
private fun EstimatorModeMenuItem(
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(title) },
        onClick = onClick,
        leadingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null) }
        } else null
    )
}

@Composable
fun VectorMapCanvas(
    mapData: WalkMapData,
    currentLocation: LocationEntity?,
    deviceLocations: List<DeviceLocation>,
    locationHistory: List<LocationEntity>,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    showBuildings: Boolean,
    showStreets: Boolean,
    showDevices: Boolean,
    showPath: Boolean,
    compassBearing: Float = 0f,
    selectedDeviceId: String? = null,
    highlightPath: List<CollisionDetector.Point>? = null,
    highlightPathSecondary: List<CollisionDetector.Point>? = null,
    onDeviceTap: ((String) -> Unit)? = null,
    onBackgroundTap: (() -> Unit)? = null
) {
    val buildingColor = Color(0xFFD4D4D4)
    val buildingStrokeColor = Color(0xFF888888)
    val streetColor = Color(0xFFFFFFFF)
    val streetStrokeColor = Color(0xFF666666)
    val pathColor = Color(0xFF4CAF50)
    val currentLocationColor = Color.Red
    val singleDeviceColor = Color.Black
    val multiDeviceColor = Color.Blue
    val farDeviceColor = Color.Black

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(mapData, deviceLocations, scale, offsetX, offsetY, showDevices) {
                if (onDeviceTap == null && onBackgroundTap == null) return@pointerInput

                detectTapGestures { tapOffset ->
                    if (!showDevices || deviceLocations.isEmpty()) {
                        onBackgroundTap?.invoke()
                        return@detectTapGestures
                    }

                    val baseBbox = mapData.boundingBox
                    val minLat = minOf(baseBbox.minLat, baseBbox.maxLat)
                    val maxLat = maxOf(baseBbox.minLat, baseBbox.maxLat)
                    val minLon = minOf(baseBbox.minLon, baseBbox.maxLon)
                    val maxLon = maxOf(baseBbox.minLon, baseBbox.maxLon)

                    val centerLat = currentLocation?.latitude ?: ((minLat + maxLat) / 2.0)
                    val centerLon = currentLocation?.longitude ?: ((minLon + maxLon) / 2.0)
                    val metersPerDegLat = 110574.0
                    val metersPerDegLon = 111320.0 * kotlin.math.cos(Math.toRadians(centerLat))

                    val widthMeters = (maxLon - minLon) * metersPerDegLon
                    val heightMeters = (maxLat - minLat) * metersPerDegLat

                    val padding = 20f
                    val availableWidth = size.width - padding * 2
                    val availableHeight = size.height - padding * 2

                    val pixelsPerMeter = minOf(
                        availableWidth / widthMeters.coerceAtLeast(1.0),
                        availableHeight / heightMeters.coerceAtLeast(1.0)
                    ).toFloat()

                    fun toScreenX(lon: Double): Float {
                        val metersFromCenter = (lon - centerLon) * metersPerDegLon
                        val baseX = size.width / 2f + (metersFromCenter * pixelsPerMeter).toFloat()
                        return (baseX - size.width / 2f) * scale + size.width / 2f + offsetX
                    }

                    fun toScreenY(lat: Double): Float {
                        val metersFromCenter = (lat - centerLat) * metersPerDegLat
                        val baseY = size.height / 2f - (metersFromCenter * pixelsPerMeter).toFloat()
                        return (baseY - size.height / 2f) * scale + size.height / 2f + offsetY
                    }

                    val threshold = 20f
                    val tapped = deviceLocations.minByOrNull { device ->
                        val dx = toScreenX(device.lon) - tapOffset.x
                        val dy = toScreenY(device.lat) - tapOffset.y
                        (dx * dx + dy * dy)
                    }

                    val tappedDistSq = tapped?.let { device ->
                        val dx = toScreenX(device.lon) - tapOffset.x
                        val dy = toScreenY(device.lat) - tapOffset.y
                        (dx * dx + dy * dy)
                    } ?: Float.POSITIVE_INFINITY

                    if (tapped != null && tappedDistSq <= (threshold * threshold)) {
                        onDeviceTap?.invoke(tapped.hashedId)
                    } else {
                        onBackgroundTap?.invoke()
                    }
                }
            }
    ) {
        val baseBbox = mapData.boundingBox
        val minLat = minOf(baseBbox.minLat, baseBbox.maxLat)
        val maxLat = maxOf(baseBbox.minLat, baseBbox.maxLat)
        val minLon = minOf(baseBbox.minLon, baseBbox.maxLon)
        val maxLon = maxOf(baseBbox.minLon, baseBbox.maxLon)

        val centerLat = currentLocation?.latitude ?: ((minLat + maxLat) / 2.0)
        val centerLon = currentLocation?.longitude ?: ((minLon + maxLon) / 2.0)
        val metersPerDegLat = 110574.0
        val metersPerDegLon = 111320.0 * kotlin.math.cos(Math.toRadians(centerLat))

        val widthMeters = (maxLon - minLon) * metersPerDegLon
        val heightMeters = (maxLat - minLat) * metersPerDegLat

        val padding = 20f
        val availableWidth = size.width - padding * 2
        val availableHeight = size.height - padding * 2

        val pixelsPerMeter = minOf(
            availableWidth / widthMeters.coerceAtLeast(1.0),
            availableHeight / heightMeters.coerceAtLeast(1.0)
        ).toFloat()

        fun toScreenX(lon: Double): Float {
            val metersFromCenter = (lon - centerLon) * metersPerDegLon
            val baseX = size.width / 2f + (metersFromCenter * pixelsPerMeter).toFloat()
            return (baseX - size.width / 2f) * scale + size.width / 2f + offsetX
        }

        fun toScreenY(lat: Double): Float {
            val metersFromCenter = (lat - centerLat) * metersPerDegLat
            val baseY = size.height / 2f - (metersFromCenter * pixelsPerMeter).toFloat()
            return (baseY - size.height / 2f) * scale + size.height / 2f + offsetY
        }

        if (showStreets) {
            mapData.streets.forEach { street ->
                if (street.coordinates.size < 2) return@forEach
                
                val path = Path()
                street.coordinates.forEachIndexed { index, coord ->
                    val x = toScreenX(coord.lon)
                    val y = toScreenY(coord.lat)
                    if (index == 0) {
                        path.moveTo(x, y)
                    } else {
                        path.lineTo(x, y)
                    }
                }
                
                drawPath(path, streetColor, style = Stroke(width = 6f))
                drawPath(path, streetStrokeColor, style = Stroke(width = 2f))
            }
        }

        if (showBuildings) {
            mapData.buildings.forEach { building ->
                if (building.coordinates.size < 3) return@forEach
                
                val path = Path()
                building.coordinates.forEachIndexed { index, coord ->
                    val x = toScreenX(coord.lon)
                    val y = toScreenY(coord.lat)
                    if (index == 0) {
                        path.moveTo(x, y)
                    } else {
                        path.lineTo(x, y)
                    }
                }
                path.close()
                
                drawPath(path, buildingColor, style = Fill)
                drawPath(path, buildingStrokeColor, style = Stroke(width = 1f))
            }
        }

        if (showDevices) {
            deviceLocations.forEach { device ->
                val x = toScreenX(device.lon)
                val y = toScreenY(device.lat)

                if (device.isBeyondMaxDistance) {
                    val radius = 8f
                    drawCircle(
                        color = farDeviceColor.copy(alpha = 0.10f),
                        radius = radius + 4f,
                        center = Offset(x, y)
                    )
                    if (selectedDeviceId != null && device.hashedId == selectedDeviceId) {
                        drawCircle(
                            color = Color(0xFFE91E63).copy(alpha = 0.7f),
                            radius = radius + 8f,
                            center = Offset(x, y),
                            style = Stroke(width = 3f)
                        )
                    }
                    drawCircle(
                        color = farDeviceColor.copy(alpha = 0.35f),
                        radius = radius,
                        center = Offset(x, y),
                        style = Stroke(
                            width = 2f,
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(8f, 6f),
                                0f
                            )
                        )
                    )
                    if (device.isUwbSupported) {
                        drawCircle(
                            color = Color.Red,
                            radius = 3f,
                            center = Offset(x, y)
                        )
                    }
                } else {
                    val color = if (device.detectionCount > 1) multiDeviceColor else singleDeviceColor
                    val radius = if (device.detectionCount > 1) 8f else 6f

                    drawCircle(
                        color = color.copy(alpha = 0.3f),
                        radius = radius + 4f,
                        center = Offset(x, y)
                    )
                    if (selectedDeviceId != null && device.hashedId == selectedDeviceId) {
                        drawCircle(
                            color = Color(0xFFE91E63).copy(alpha = 0.7f),
                            radius = radius + 8f,
                            center = Offset(x, y),
                            style = Stroke(width = 3f)
                        )
                    }
                    drawCircle(
                        color = color,
                        radius = radius,
                        center = Offset(x, y)
                    )
                    if (device.isUwbSupported) {
                        drawCircle(
                            color = Color.Red,
                            radius = 3f,
                            center = Offset(x, y)
                        )
                    }
                }
            }
        }

        if (showPath && locationHistory.isNotEmpty()) {
            val walkPath = Path()
            locationHistory.forEachIndexed { index, loc ->
                val x = toScreenX(loc.longitude)
                val y = toScreenY(loc.latitude)
                if (index == 0) {
                    walkPath.moveTo(x, y)
                } else {
                    walkPath.lineTo(x, y)
                }
            }
            drawPath(walkPath, pathColor, style = Stroke(width = 3f))
        }

        if (highlightPathSecondary != null && highlightPathSecondary.size >= 2) {
            val highlightSecondary = Path()
            highlightPathSecondary.forEachIndexed { index, p ->
                val x = toScreenX(p.lon)
                val y = toScreenY(p.lat)
                if (index == 0) {
                    highlightSecondary.moveTo(x, y)
                } else {
                    highlightSecondary.lineTo(x, y)
                }
            }
            drawPath(
                highlightSecondary,
                Color(0xFFE91E63).copy(alpha = 0.9f),
                style = Stroke(
                    width = 3.5f,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(10f, 8f),
                        0f
                    )
                )
            )
        }

        if (highlightPath != null && highlightPath.size >= 2) {
            val highlight = Path()
            highlightPath.forEachIndexed { index, p ->
                val x = toScreenX(p.lon)
                val y = toScreenY(p.lat)
                if (index == 0) {
                    highlight.moveTo(x, y)
                } else {
                    highlight.lineTo(x, y)
                }
            }
            drawPath(highlight, Color(0xFFE91E63), style = Stroke(width = 4f))
        }

        currentLocation?.let { loc ->
            val x = toScreenX(loc.longitude)
            val y = toScreenY(loc.latitude)
            
            drawCircle(
                color = currentLocationColor.copy(alpha = 0.3f),
                radius = 20f,
                center = Offset(x, y)
            )
            drawCircle(
                color = currentLocationColor,
                radius = 10f,
                center = Offset(x, y)
            )
            drawCircle(
                color = Color.White,
                radius = 5f,
                center = Offset(x, y)
            )

            // Phone heading arrow
            val arrowLength = 35f
            val rad = Math.toRadians(compassBearing.toDouble() - 90.0)
            val endX = x + arrowLength * cos(rad).toFloat()
            val endY = y + arrowLength * sin(rad).toFloat()
            drawLine(
                color = Color.Red,
                start = Offset(x, y),
                end = Offset(endX, endY),
                strokeWidth = 3f
            )
        }

        // Bearing-to-device visualization for selected device
        if (selectedDeviceId != null && currentLocation != null) {
            val selected = deviceLocations.firstOrNull { it.hashedId == selectedDeviceId }
            if (selected != null) {
                val sx = toScreenX(selected.lon)
                val sy = toScreenY(selected.lat)
                val ux = toScreenX(currentLocation.longitude)
                val uy = toScreenY(currentLocation.latitude)

                val alpha = selected.confidence?.coerceIn(0.15, 1.0)?.toFloat() ?: 0.6f
                drawLine(
                    color = Color(0xFFE91E63).copy(alpha = alpha),
                    start = Offset(ux, uy),
                    end = Offset(sx, sy),
                    strokeWidth = 3.5f
                )

                // small arrow head
                val dx = sx - ux
                val dy = sy - uy
                val len = kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toFloat().coerceAtLeast(1f)
                val ndx = dx / len
                val ndy = dy / len
                val head = 10f
                val leftX = sx - ndx * head - ndy * head * 0.6f
                val leftY = sy - ndy * head + ndx * head * 0.6f
                val rightX = sx - ndx * head + ndy * head * 0.6f
                val rightY = sy - ndy * head - ndx * head * 0.6f
                drawLine(
                    color = Color(0xFFE91E63).copy(alpha = alpha),
                    start = Offset(sx, sy),
                    end = Offset(leftX, leftY),
                    strokeWidth = 3f
                )
                drawLine(
                    color = Color(0xFFE91E63).copy(alpha = alpha),
                    start = Offset(sx, sy),
                    end = Offset(rightX, rightY),
                    strokeWidth = 3f
                )
            }
        }
    }
}

@Composable
private fun MapLegend(modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Legend",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            LegendItem(color = Color.Red, label = "Your location")
            LegendItem(color = Color.Black, label = "Device (once)")
            LegendItem(color = Color.Blue, label = "Device (multiple)")
            LegendItem(color = Color.Black, label = ">100m (uncertain)", dashed = true)
            LegendItem(color = Color(0xFF4CAF50), label = "Walk path")
            UwbLegendItem(label = "UWB enabled (alpha)")
        }
    }
}

@Composable
private fun UwbLegendItem(label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Canvas(modifier = Modifier.size(10.dp)) {
            drawCircle(
                color = Color.Black,
                radius = size.minDimension / 2
            )
            drawCircle(
                color = Color.Red,
                radius = size.minDimension / 4
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun LegendItem(color: Color, label: String, dashed: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (dashed) {
            Canvas(modifier = Modifier.size(10.dp)) {
                drawCircle(
                    color = color.copy(alpha = 0.20f),
                    radius = size.minDimension / 2
                )
                drawCircle(
                    color = color.copy(alpha = 0.55f),
                    radius = size.minDimension / 2,
                    style = Stroke(
                        width = 1.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
                    )
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(color, CircleShape)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall
        )
    }
}
