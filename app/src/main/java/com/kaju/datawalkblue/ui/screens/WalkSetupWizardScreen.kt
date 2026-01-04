package com.kaju.datawalkblue.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.kaju.datawalkblue.data.model.BoundingBox
import com.kaju.datawalkblue.data.model.DownloadMode
import com.kaju.datawalkblue.data.model.TilePlan
import com.kaju.datawalkblue.data.model.WalkMapData
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class WizardState(
    val step: Int = 0,
    val currentLat: Double? = null,
    val currentLon: Double? = null,
    val anchorLat: Double? = null,
    val anchorLon: Double? = null,
    val boxCenterLat: Double? = null,
    val boxCenterLon: Double? = null,
    val boundingBox: BoundingBox? = null,
    val boxSizeMeters: Double = 1000.0,
    val tilePlan: TilePlan? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val mapData: WalkMapData? = null,
    val existingMapData: WalkMapData? = null,
    val canReuseExistingData: Boolean = false,
    val reuseExistingData: Boolean = false,
    val reuseTouched: Boolean = false,
    val downloadMode: DownloadMode = DownloadMode.CACHE
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalkSetupWizardScreen(
    currentLat: Double?,
    currentLon: Double?,
    existingMapData: WalkMapData? = null,
    onRequestLocation: () -> Unit,
    onPlanTiles: suspend (BoundingBox) -> TilePlan,
    onDownloadMap: suspend (BoundingBox, DownloadMode) -> Result<WalkMapData>,
    onComplete: (WalkMapData?) -> Unit,
    onCancel: () -> Unit
) {
    var state by remember { mutableStateOf(WizardState()) }
    val scope = rememberCoroutineScope()
    var initialRequestDone by remember { mutableStateOf(false) }

    // Initialize state with existing map data and check if we can reuse it
    LaunchedEffect(existingMapData, currentLat, currentLon, state.boundingBox) {
        val selectedBox = state.boundingBox
        if (existingMapData != null && selectedBox != null) {
            val existingBbox = existingMapData.boundingBox
            val canReuse = existingBbox.contains(selectedBox)

            state = state.copy(
                existingMapData = existingMapData,
                canReuseExistingData = canReuse,
                reuseExistingData = if (state.reuseTouched) (state.reuseExistingData && canReuse) else canReuse
            )
        } else {
            state = state.copy(
                existingMapData = existingMapData,
                canReuseExistingData = false,
                reuseExistingData = false
            )
        }
    }

    LaunchedEffect(state.step, currentLat, currentLon) {
        if (!initialRequestDone && state.step == 0 && (currentLat == null || currentLon == null)) {
            initialRequestDone = true
            onRequestLocation()
        }
    }

    LaunchedEffect(currentLat, currentLon) {
        if (currentLat != null && currentLon != null) {
            state = state.copy(
                currentLat = currentLat,
                currentLon = currentLon,
                boundingBox = state.boundingBox ?: BoundingBox.fromCenter(currentLat, currentLon, state.boxSizeMeters)
            )
        }
    }

    LaunchedEffect(state.step, state.boundingBox, state.downloadMode) {
        if (state.step != 1) return@LaunchedEffect
        val bbox = state.boundingBox ?: return@LaunchedEffect
        if (state.downloadMode == DownloadMode.SKIP) return@LaunchedEffect

        try {
            val plan = onPlanTiles(bbox)
            state = state.copy(tilePlan = plan)
        } catch (_: Exception) {
            state = state.copy(tilePlan = null)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Setup Walk Area") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel")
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
            LinearProgressIndicator(
                progress = { (state.step + 1) / 3f },
                modifier = Modifier.fillMaxWidth()
            )

            AnimatedContent(
                targetState = state.step,
                label = "wizard_step"
            ) { step ->
                when (step) {
                    0 -> Step1LocationScreen(
                        state = state,
                        onRequestLocation = onRequestLocation,
                        onNext = {
                            val lat = state.currentLat
                            val lon = state.currentLon
                            if (lat != null && lon != null) {
                                state = state.copy(
                                    step = 1,
                                    anchorLat = lat,
                                    anchorLon = lon,
                                    boxCenterLat = lat,
                                    boxCenterLon = lon,
                                    boundingBox = BoundingBox.fromCenter(lat, lon, state.boxSizeMeters)
                                )
                            } else {
                                state = state.copy(step = 1)
                            }
                        }
                    )
                    1 -> Step2BoundingBoxScreen(
                        state = state,
                        onBoxSizeChanged = { size ->
                            val anchorLat = state.anchorLat ?: state.currentLat ?: return@Step2BoundingBoxScreen
                            val anchorLon = state.anchorLon ?: state.currentLon ?: return@Step2BoundingBoxScreen
                            val currentCenterLat = state.boxCenterLat ?: anchorLat
                            val currentCenterLon = state.boxCenterLon ?: anchorLon

                            val metersPerDegLat = 111320.0
                            val metersPerDegLon = 111320.0 * cos(Math.toRadians(anchorLat))
                            val half = size / 2.0
                            val maxDeltaLat = half / metersPerDegLat
                            val maxDeltaLon = half / metersPerDegLon

                            val clampedCenterLat = currentCenterLat.coerceIn(anchorLat - maxDeltaLat, anchorLat + maxDeltaLat)
                            val clampedCenterLon = currentCenterLon.coerceIn(anchorLon - maxDeltaLon, anchorLon + maxDeltaLon)
                            state = state.copy(
                                boxSizeMeters = size,
                                boxCenterLat = clampedCenterLat,
                                boxCenterLon = clampedCenterLon,
                                boundingBox = BoundingBox.fromCenter(clampedCenterLat, clampedCenterLon, size)
                            )
                        },
                        onBoxCenterChanged = { newLat, newLon ->
                            val anchorLat = state.anchorLat ?: state.currentLat ?: return@Step2BoundingBoxScreen
                            val anchorLon = state.anchorLon ?: state.currentLon ?: return@Step2BoundingBoxScreen

                            val metersPerDegLat = 111320.0
                            val metersPerDegLon = 111320.0 * cos(Math.toRadians(anchorLat))
                            val half = state.boxSizeMeters / 2.0
                            val maxDeltaLat = half / metersPerDegLat
                            val maxDeltaLon = half / metersPerDegLon

                            val clampedCenterLat = newLat.coerceIn(anchorLat - maxDeltaLat, anchorLat + maxDeltaLat)
                            val clampedCenterLon = newLon.coerceIn(anchorLon - maxDeltaLon, anchorLon + maxDeltaLon)

                            state = state.copy(
                                boxCenterLat = clampedCenterLat,
                                boxCenterLon = clampedCenterLon,
                                boundingBox = BoundingBox.fromCenter(clampedCenterLat, clampedCenterLon, state.boxSizeMeters)
                            )
                        },
                        onReuseChanged = { reuse ->
                            state = state.copy(
                                reuseExistingData = reuse && state.canReuseExistingData,
                                reuseTouched = true
                            )
                        },
                        onDownloadModeChanged = { mode ->
                            state = state.copy(downloadMode = mode)
                        },
                        onNext = {
                            if (state.downloadMode == DownloadMode.SKIP) {
                                state = state.copy(
                                    step = 2,
                                    tilePlan = null,
                                    mapData = null
                                )
                                return@Step2BoundingBoxScreen
                            }

                            state = state.copy(step = 2)
                        },
                        onBack = { state = state.copy(step = 0) }
                    )
                    2 -> Step3DownloadScreen(
                        state = state,
                        onDownload = {
                            if (state.downloadMode == DownloadMode.SKIP) {
                                onComplete(null)
                                return@Step3DownloadScreen
                            }

                            scope.launch {
                                state = state.copy(isLoading = true, error = null)
                                val bbox = state.boundingBox ?: return@launch
                                onDownloadMap(bbox, state.downloadMode).fold(
                                    onSuccess = { mapData ->
                                        state = state.copy(
                                            mapData = mapData,
                                            isLoading = false
                                        )
                                        onComplete(mapData)
                                    },
                                    onFailure = { e ->
                                        state = state.copy(
                                            error = e.message ?: "Download failed",
                                            isLoading = false
                                        )
                                    }
                                )
                            }
                        },
                        onBack = { state = state.copy(step = 1) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Step1LocationScreen(
    state: WizardState,
    onRequestLocation: () -> Unit,
    onNext: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(32.dp))
        
        Icon(
            imageVector = Icons.Default.MyLocation,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        
        Spacer(modifier = Modifier.height(16.dp))
        
        Text(
            text = "Step 1: Get Your Location",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Text(
            text = "We need your current location to set up the walk area.",
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(modifier = Modifier.height(32.dp))

        if (state.currentLat != null && state.currentLon != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Location Found",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${String.format("%.6f", state.currentLat)}, ${String.format("%.6f", state.currentLon)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            OsmTilePreview(
                lat = state.currentLat,
                lon = state.currentLon,
                zoom = 16,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
            
            Spacer(modifier = Modifier.weight(1f))
            
            Button(
                onClick = onNext,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Next")
                Spacer(modifier = Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Waiting for location...",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            OutlinedButton(
                onClick = onRequestLocation,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Request Location")
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun Step2BoundingBoxScreen(
    state: WizardState,
    onBoxSizeChanged: (Double) -> Unit,
    onBoxCenterChanged: (Double, Double) -> Unit,
    onReuseChanged: (Boolean) -> Unit,
    onDownloadModeChanged: (DownloadMode) -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit
) {
    val sizeOptions = listOf(500.0, 750.0, 1000.0, 1250.0)
    
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        
        Text(
            text = "Step 2: Define Walk Area",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Text(
            text = "Select the size of your walk area (max 2km x 2km)",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(modifier = Modifier.height(16.dp))

        val anchorLat = state.anchorLat ?: state.currentLat
        val anchorLon = state.anchorLon ?: state.currentLon
        val boxCenterLat = state.boxCenterLat ?: anchorLat
        val boxCenterLon = state.boxCenterLon ?: anchorLon

        if (anchorLat != null && anchorLon != null) {
            val latestBoxSizeMeters by rememberUpdatedState(state.boxSizeMeters)
            val latestBoxCenterLat by rememberUpdatedState(boxCenterLat)
            val latestBoxCenterLon by rememberUpdatedState(boxCenterLon)
            val latestOnBoxCenterChanged by rememberUpdatedState(onBoxCenterChanged)

            val previewZoom = when {
                state.boxSizeMeters <= 500 -> 16
                state.boxSizeMeters <= 750 -> 15
                state.boxSizeMeters <= 1000 -> 15
                else -> 14
            }

            val latestPreviewZoom by rememberUpdatedState(previewZoom)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            ) {
                OsmTilePreview(
                    lat = anchorLat,
                    lon = anchorLon,
                    zoom = previewZoom,
                    modifier = Modifier.fillMaxSize()
                )

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDrag = { change, dragAmount ->
                                    change.consume()

                                    val zoom = latestPreviewZoom
                                    val metersPerPixel = 156543.03392 * cos(Math.toRadians(anchorLat)) / (1 shl zoom)
                                    val dxMeters = dragAmount.x * metersPerPixel
                                    val dyMeters = dragAmount.y * metersPerPixel

                                    val metersPerDegLat = 111320.0
                                    val metersPerDegLon = 111320.0 * cos(Math.toRadians(anchorLat))

                                    val currentCenterLat = latestBoxCenterLat ?: anchorLat
                                    val currentCenterLon = latestBoxCenterLon ?: anchorLon

                                    val newCenterLat = currentCenterLat - (dyMeters / metersPerDegLat)
                                    val newCenterLon = currentCenterLon + (dxMeters / metersPerDegLon)

                                    latestOnBoxCenterChanged(newCenterLat, newCenterLon)
                                }
                            )
                        }
                ) {
                    val metersPerPixel = 156543.03392 * cos(Math.toRadians(anchorLat)) / (1 shl previewZoom)
                    val boxSizePx = (latestBoxSizeMeters / metersPerPixel).toFloat()

                    val cachedTiles = state.tilePlan?.cachedCoverage.orEmpty()
                    val tiles = state.tilePlan?.tiles.orEmpty()

                    fun bboxToRectPx(bbox: BoundingBox): Pair<Offset, Size>? {
                        val metersPerDegLat = 111320.0
                        val metersPerDegLon = 111320.0 * cos(Math.toRadians(anchorLat))

                        val minLat = minOf(bbox.minLat, bbox.maxLat)
                        val maxLat = maxOf(bbox.minLat, bbox.maxLat)
                        val minLon = minOf(bbox.minLon, bbox.maxLon)
                        val maxLon = maxOf(bbox.minLon, bbox.maxLon)

                        val cxLat = (minLat + maxLat) / 2.0
                        val cxLon = (minLon + maxLon) / 2.0

                        val dLatMeters = (cxLat - anchorLat) * metersPerDegLat
                        val dLonMeters = (cxLon - anchorLon) * metersPerDegLon

                        val shiftX = (dLonMeters / metersPerPixel).toFloat()
                        val shiftY = (-dLatMeters / metersPerPixel).toFloat()

                        val tileWidthMeters = (maxLon - minLon) * metersPerDegLon
                        val tileHeightMeters = (maxLat - minLat) * metersPerDegLat

                        val wPx = (tileWidthMeters / metersPerPixel).toFloat()
                        val hPx = (tileHeightMeters / metersPerPixel).toFloat()

                        if (!wPx.isFinite() || !hPx.isFinite()) return null

                        val cx = size.width / 2f + shiftX
                        val cy = size.height / 2f + shiftY
                        val left = cx - wPx / 2f
                        val top = cy - hPx / 2f

                        return Offset(left, top) to Size(wPx, hPx)
                    }

                    // Cached coverage (stitched context)
                    cachedTiles.forEach { bbox ->
                        bboxToRectPx(bbox)?.let { (topLeft, rectSize) ->
                            drawRect(
                                color = Color(0xFF4CAF50).copy(alpha = 0.12f),
                                topLeft = topLeft,
                                size = rectSize
                            )
                        }
                    }

                    // Tile grid coverage for selected bbox (cached vs missing)
                    tiles.forEach { tile ->
                        bboxToRectPx(tile.boundingBox)?.let { (topLeft, rectSize) ->
                            drawRect(
                                color = if (tile.isCached) Color(0xFF4CAF50).copy(alpha = 0.18f) else Color(0xFFF44336).copy(alpha = 0.14f),
                                topLeft = topLeft,
                                size = rectSize
                            )
                            drawRect(
                                color = if (tile.isCached) Color(0xFF2E7D32).copy(alpha = 0.6f) else Color(0xFFC62828).copy(alpha = 0.6f),
                                topLeft = topLeft,
                                size = rectSize,
                                style = Stroke(width = 1.dp.toPx())
                            )
                        }
                    }

                    val metersPerDegLat = 111320.0
                    val metersPerDegLon = 111320.0 * cos(Math.toRadians(anchorLat))
                    val centerLat = boxCenterLat ?: anchorLat
                    val centerLon = boxCenterLon ?: anchorLon

                    val dLatMeters = (centerLat - anchorLat) * metersPerDegLat
                    val dLonMeters = (centerLon - anchorLon) * metersPerDegLon

                    val shiftX = (dLonMeters / metersPerPixel).toFloat()
                    val shiftY = (-dLatMeters / metersPerPixel).toFloat()

                    val cx = size.width / 2f + shiftX
                    val cy = size.height / 2f + shiftY

                    val left = cx - boxSizePx / 2f
                    val top = cy - boxSizePx / 2f
                    val strokeWidth = 3.dp.toPx()

                    drawRect(
                        color = Color.Red.copy(alpha = 0.3f),
                        topLeft = Offset(left, top),
                        size = Size(boxSizePx, boxSizePx)
                    )
                    drawRect(
                        color = Color.Red,
                        topLeft = Offset(left, top),
                        size = Size(boxSizePx, boxSizePx),
                        style = Stroke(width = strokeWidth)
                    )
                }
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))
        
        Text(
            text = "Area Size",
            style = MaterialTheme.typography.labelLarge
        )
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            sizeOptions.forEach { size ->
                FilterChip(
                    selected = state.boxSizeMeters == size,
                    onClick = { onBoxSizeChanged(size) },
                    label = { 
                        Text(
                            when {
                                size < 1000 -> "${size.toInt()}m"
                                size == 1000.0 -> "1km"
                                size == 1250.0 -> "1.25km"
                                else -> "${size.toInt()}m"
                            }
                        ) 
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Text(
            text = when {
                state.boxSizeMeters < 1000 -> "${state.boxSizeMeters.toInt()}m × ${state.boxSizeMeters.toInt()}m"
                state.boxSizeMeters == 1000.0 -> "1km × 1km"
                state.boxSizeMeters == 1250.0 -> "1.25km × 1.25km"
                else -> "${state.boxSizeMeters.toInt()}m × ${state.boxSizeMeters.toInt()}m"
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        
        Spacer(modifier = Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "Map Download",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = state.downloadMode == DownloadMode.SKIP,
                        onClick = { onDownloadModeChanged(DownloadMode.SKIP) }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Skip download completely", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "No vector map. You can still walk and collect data.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = state.downloadMode == DownloadMode.CACHE,
                        onClick = { onDownloadModeChanged(DownloadMode.CACHE) }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Cache + download missing", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (state.existingMapData != null)
                                "Reuse saved maps and only download missing areas."
                            else
                                "Downloads the selected area (no cache available yet).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = state.downloadMode == DownloadMode.REDOWNLOAD,
                        onClick = { onDownloadModeChanged(DownloadMode.REDOWNLOAD) }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Completely redownload", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Forces a full download of the selected area.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        
        Spacer(modifier = Modifier.weight(1f))
        
        if (state.isLoading) {
            CircularProgressIndicator()
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Back")
                }
                Button(
                    onClick = onNext,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Next")
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                }
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun Step3DownloadScreen(
    state: WizardState,
    onDownload: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(32.dp))
        
        Icon(
            imageVector = when (state.downloadMode) {
                DownloadMode.SKIP -> Icons.Default.CheckCircle
                DownloadMode.CACHE -> Icons.Default.CloudDownload
                DownloadMode.REDOWNLOAD -> Icons.Default.CloudDownload
            },
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        
        Spacer(modifier = Modifier.height(16.dp))
        
        Text(
            text = when (state.downloadMode) {
                DownloadMode.SKIP -> "Step 3: Ready"
                DownloadMode.CACHE -> "Step 3: Download Map Data"
                DownloadMode.REDOWNLOAD -> "Step 3: Download Map Data"
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Text(
            text = when (state.downloadMode) {
                DownloadMode.SKIP -> "Skipping map download. Vector map is optional for this walk."
                DownloadMode.CACHE -> "Reuse saved maps and download only missing parts from OpenStreetMap."
                DownloadMode.REDOWNLOAD -> "Force a full download from OpenStreetMap for your selected area."
            },
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        
        Spacer(modifier = Modifier.height(24.dp))

        val bbox = state.boundingBox
        val centerLat = bbox?.centerLat
        val centerLon = bbox?.centerLon

        if (centerLat != null && centerLon != null) {
            val previewZoom = when {
                state.boxSizeMeters <= 500 -> 16
                state.boxSizeMeters <= 750 -> 15
                state.boxSizeMeters <= 1000 -> 15
                else -> 14
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            ) {
                OsmTilePreview(
                    lat = centerLat,
                    lon = centerLon,
                    zoom = previewZoom,
                    modifier = Modifier.fillMaxSize()
                )

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val metersPerPixel = 156543.03392 * cos(Math.toRadians(centerLat)) / (1 shl previewZoom)

                    val tiles = state.tilePlan?.tiles.orEmpty()
                    val cachedTiles = state.tilePlan?.cachedCoverage.orEmpty()

                    fun bboxToRectPx(b: BoundingBox): Pair<Offset, Size>? {
                        val metersPerDegLat = 111320.0
                        val metersPerDegLon = 111320.0 * cos(Math.toRadians(centerLat))

                        val minLat = minOf(b.minLat, b.maxLat)
                        val maxLat = maxOf(b.minLat, b.maxLat)
                        val minLon = minOf(b.minLon, b.maxLon)
                        val maxLon = maxOf(b.minLon, b.maxLon)

                        val cxLat = (minLat + maxLat) / 2.0
                        val cxLon = (minLon + maxLon) / 2.0

                        val dLatMeters = (cxLat - centerLat) * metersPerDegLat
                        val dLonMeters = (cxLon - centerLon) * metersPerDegLon

                        val shiftX = (dLonMeters / metersPerPixel).toFloat()
                        val shiftY = (-dLatMeters / metersPerPixel).toFloat()

                        val tileWidthMeters = (maxLon - minLon) * metersPerDegLon
                        val tileHeightMeters = (maxLat - minLat) * metersPerDegLat

                        val wPx = (tileWidthMeters / metersPerPixel).toFloat()
                        val hPx = (tileHeightMeters / metersPerPixel).toFloat()

                        if (!wPx.isFinite() || !hPx.isFinite()) return null

                        val cx = size.width / 2f + shiftX
                        val cy = size.height / 2f + shiftY
                        val left = cx - wPx / 2f
                        val top = cy - hPx / 2f
                        return Offset(left, top) to Size(wPx, hPx)
                    }

                    cachedTiles.forEach { b ->
                        bboxToRectPx(b)?.let { (topLeft, rectSize) ->
                            drawRect(
                                color = Color(0xFF4CAF50).copy(alpha = 0.12f),
                                topLeft = topLeft,
                                size = rectSize
                            )
                        }
                    }

                    tiles.forEach { tile ->
                        bboxToRectPx(tile.boundingBox)?.let { (topLeft, rectSize) ->
                            drawRect(
                                color = if (tile.isCached) Color(0xFF4CAF50).copy(alpha = 0.18f) else Color(0xFFF44336).copy(alpha = 0.14f),
                                topLeft = topLeft,
                                size = rectSize
                            )
                            drawRect(
                                color = if (tile.isCached) Color(0xFF2E7D32).copy(alpha = 0.6f) else Color(0xFFC62828).copy(alpha = 0.6f),
                                topLeft = topLeft,
                                size = rectSize,
                                style = Stroke(width = 1.dp.toPx())
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
        
        Card(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Area Size", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        when {
                            state.boxSizeMeters < 1000 -> "${state.boxSizeMeters.toInt()}m × ${state.boxSizeMeters.toInt()}m"
                            state.boxSizeMeters == 1000.0 -> "1km × 1km"
                            state.boxSizeMeters == 1500.0 -> "1.5km × 1.5km"
                            else -> "2km × 2km"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Tiles to download", style = MaterialTheme.typography.bodyMedium)
                    val plan = state.tilePlan
                    if (plan != null) {
                        Text(
                            "${plan.missingTiles} / ${plan.totalTiles}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        Text(
                            "Unknown",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                val plan = state.tilePlan
                if (plan != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Cached tiles", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${plan.cachedTiles}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Missing tiles", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${plan.missingTiles}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val missingAreaSqMeters = plan.tiles
                        .asSequence()
                        .filter { !it.isCached }
                        .map { kotlin.math.abs(it.boundingBox.widthMeters * it.boundingBox.heightMeters) }
                        .sum()
                    val missingAreaKm2 = missingAreaSqMeters / 1_000_000.0
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Missing area", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "~${(missingAreaKm2 * 100).roundToInt() / 100.0} km²",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
        
        if (state.error != null) {
            Spacer(modifier = Modifier.height(16.dp))
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = state.error,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
        
        Spacer(modifier = Modifier.weight(1f))
        
        if (state.isLoading) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = when (state.downloadMode) {
                        DownloadMode.SKIP -> "Preparing..."
                        DownloadMode.CACHE -> "Downloading missing map data..."
                        DownloadMode.REDOWNLOAD -> "Downloading map data..."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Back")
                }
                Button(
                    onClick = onDownload,
                    modifier = Modifier.weight(1f)
                ) {
                    when (state.downloadMode) {
                        DownloadMode.SKIP -> {
                            Icon(Icons.Default.Check, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Start Walk")
                        }
                        DownloadMode.CACHE -> {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Download Missing")
                        }
                        DownloadMode.REDOWNLOAD -> {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Redownload")
                        }
                    }
                }
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun OsmTilePreview(
    lat: Double,
    lon: Double,
    zoom: Int,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val x = lonToTileXDouble(lon, zoom)
    val y = latToTileYDouble(lat, zoom)
    val baseTileX = floor(x).toInt()
    val baseTileY = floor(y).toInt()
    val fracX = x - floor(x)
    val fracY = y - floor(y)
    val tileCount = 1 shl zoom

    BoxWithConstraints(modifier = modifier) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val tileSizePx = min(maxWidthPx, maxHeightPx) / 2f
        val tileSizeDp = with(density) { tileSizePx.toDp() }

        val locXInGrid = tileSizePx * (1f + fracX.toFloat())
        val locYInGrid = tileSizePx * (1f + fracY.toFloat())
        val gridOffsetX = (maxWidthPx / 2f - locXInGrid).roundToInt()
        val gridOffsetY = (maxHeightPx / 2f - locYInGrid).roundToInt()

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .offset { androidx.compose.ui.unit.IntOffset(gridOffsetX, gridOffsetY) }
            ) {
                Column {
                    for (dy in -1..1) {
                        Row {
                            for (dx in -1..1) {
                                val rawX = baseTileX + dx
                                val wrappedX = ((rawX % tileCount) + tileCount) % tileCount
                                val clampedY = (baseTileY + dy).coerceIn(0, tileCount - 1)
                                val tileUrl = "https://tile.openstreetmap.org/$zoom/$wrappedX/$clampedY.png"

                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(tileUrl)
                                        .crossfade(true)
                                        .setHeader("User-Agent", "DataWalk/1.0 (Android)")
                                        .build(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(tileSizeDp)
                                )
                            }
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(12.dp)
                    .background(Color.Red, CircleShape)
                    .border(2.dp, Color.White, CircleShape)
            )
        }
    }
}

private fun lonToTileXDouble(lon: Double, zoom: Int): Double {
    return (lon + 180.0) / 360.0 * (1 shl zoom)
}

private fun latToTileYDouble(lat: Double, zoom: Int): Double {
    val latRad = Math.toRadians(lat)
    return (1.0 - kotlin.math.ln(kotlin.math.tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / Math.PI) / 2.0 * (1 shl zoom)
}
