package com.kaju.datawalkblue.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.ui.util.applyZoomPanGesture
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    locations: List<LocationEntity>,
    currentLocation: LocationEntity?,
    onNavigateBack: () -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var viewportCenter by remember { mutableStateOf(Offset.Zero) }
    val minScale = 0.25f
    val maxScale = 50f

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Walk Map") },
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
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (locations.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Map,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "No location data yet",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Start a walk to see your path",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            } else {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${locations.size}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Points",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        
                        currentLocation?.let {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = String.format("%.4f°", it.latitude),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Latitude",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = String.format("%.4f°", it.longitude),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Longitude",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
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
                    PathCanvas(
                        locations = locations,
                        currentLocation = currentLocation,
                        scale = scale,
                        offsetX = offsetX,
                        offsetY = offsetY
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

                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LegendItem(color = Color(0xFF4CAF50), label = "Path")
                        LegendItem(color = Color(0xFF2196F3), label = "Current")
                        LegendItem(color = Color(0xFFF44336), label = "Start")
                    }
                }
            }
        }
    }
}

@Composable
private fun PathCanvas(
    locations: List<LocationEntity>,
    currentLocation: LocationEntity?,
    scale: Float,
    offsetX: Float,
    offsetY: Float
) {
    val pathColor = Color(0xFF4CAF50)
    val currentColor = Color(0xFF2196F3)
    val startColor = Color(0xFFF44336)

    Canvas(modifier = Modifier.fillMaxSize()) {
        if (locations.isEmpty()) return@Canvas

        val minLat = locations.minOf { it.latitude }
        val maxLat = locations.maxOf { it.latitude }
        val minLon = locations.minOf { it.longitude }
        val maxLon = locations.maxOf { it.longitude }

        val latRange = (maxLat - minLat).coerceAtLeast(0.0001)
        val lonRange = (maxLon - minLon).coerceAtLeast(0.0001)

        val padding = 50f
        val availableWidth = size.width - padding * 2
        val availableHeight = size.height - padding * 2
        val cx = size.width / 2f
        val cy = size.height / 2f

        fun toScreenX(lon: Double): Float {
            val normalized = ((lon - minLon) / lonRange).toFloat()
            val base = padding + normalized * availableWidth
            return (base - cx) * scale + cx + offsetX
        }

        fun toScreenY(lat: Double): Float {
            val normalized = ((maxLat - lat) / latRange).toFloat()
            val base = padding + normalized * availableHeight
            return (base - cy) * scale + cy + offsetY
        }

        val path = Path()
        locations.forEachIndexed { index, location ->
            val x = toScreenX(location.longitude)
            val y = toScreenY(location.latitude)
            
            if (index == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
        }

        drawPath(
            path = path,
            color = pathColor,
            style = Stroke(width = 3f)
        )

        locations.forEachIndexed { index, location ->
            val x = toScreenX(location.longitude)
            val y = toScreenY(location.latitude)
            
            val color = when (index) {
                0 -> startColor
                locations.lastIndex -> currentColor
                else -> pathColor.copy(alpha = 0.5f)
            }
            val radius = when (index) {
                0, locations.lastIndex -> 8f
                else -> 3f
            }
            
            drawCircle(
                color = color,
                radius = radius,
                center = Offset(x, y)
            )
        }

        currentLocation?.let { loc ->
            val x = toScreenX(loc.longitude)
            val y = toScreenY(loc.latitude)

            drawCircle(
                color = currentColor.copy(alpha = 0.3f),
                radius = 20f,
                center = Offset(x, y)
            )
            drawCircle(
                color = currentColor,
                radius = 10f,
                center = Offset(x, y)
            )

            loc.bearing?.let { bearing ->
                val arrowLength = 25f
                val rad = Math.toRadians(bearing.toDouble() - 90)
                val endX = x + arrowLength * cos(rad).toFloat()
                val endY = y + arrowLength * sin(rad).toFloat()
                
                drawLine(
                    color = currentColor,
                    start = Offset(x, y),
                    end = Offset(endX, endY),
                    strokeWidth = 3f
                )
            }
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                MaterialTheme.shapes.small
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Canvas(modifier = Modifier.size(12.dp)) {
            drawCircle(color = color)
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall
        )
    }
}
