package com.kaju.datawalkblue.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.ui.viewmodel.CalibrationViewModel
import com.kaju.datawalkblue.ui.util.applyZoomPanGesture
import com.kaju.datawalkblue.util.EstimatorMode
import com.kaju.datawalkblue.util.estimation.DeviceEstimate

@Composable
fun CalibrationMapView(
    phone: CalibrationViewModel.PhoneLocation?,
    baseline: DeviceEstimate?,
    ekf: DeviceEstimate?,
    particle: DeviceEstimate?,
    selectedMode: EstimatorMode,
    compassBearing: Float = 0f,
    lockView: Boolean = true,
    viewRadiusMeters: Double = 3.0,
    modifier: Modifier = Modifier
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var viewportCenter by remember { mutableStateOf(Offset.Zero) }
    val minScale = 0.25f
    val maxScale = 50f

    Box(
        modifier = modifier
            .height(260.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .onSizeChanged { viewportCenter = Offset(it.width / 2f, it.height / 2f) }
            .then(
                if (!lockView) {
                    Modifier.pointerInput(Unit) {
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
                } else {
                    Modifier
                }
            )
            .padding(8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val p = phone ?: return@Canvas

            // Local meter projection around phone position.
            val originLat = p.lat
            val originLon = p.lon
            val metersPerDegLat = 110574.0
            val metersPerDegLon = 111320.0 * kotlin.math.cos(Math.toRadians(originLat))

            fun toLocalMeters(lat: Double, lon: Double): Pair<Double, Double> {
                val x = (lon - originLon) * metersPerDegLon
                val y = (lat - originLat) * metersPerDegLat
                return x to y
            }

            val center = Offset(size.width / 2f, size.height / 2f)

            val effectiveScale: Float
            val effectiveOffsetX: Float
            val effectiveOffsetY: Float
            if (lockView) {
                // lock the view to a fixed radius around the phone; prevent drifting perception during calibration
                val radiusPx = (minOf(size.width, size.height) / 2f) * 0.90f
                effectiveScale = (radiusPx / viewRadiusMeters.coerceAtLeast(0.5).toFloat()).coerceIn(1f, 250f)
                effectiveOffsetX = 0f
                effectiveOffsetY = 0f
            } else {
                effectiveScale = scale
                effectiveOffsetX = offsetX
                effectiveOffsetY = offsetY
            }

            fun toScreen(xMeters: Double, yMeters: Double): Offset {
                // yMeters: north-positive; screen y is down-positive.
                val x = center.x + (xMeters.toFloat() * effectiveScale) + effectiveOffsetX
                val y = center.y - (yMeters.toFloat() * effectiveScale) + effectiveOffsetY
                return Offset(x, y)
            }

            // draw simple grid every 5m
            val gridStep = 5f * effectiveScale
            val gridColor = Color.Black.copy(alpha = 0.05f)
            var gx = center.x + (effectiveOffsetX % gridStep) - gridStep * 20
            while (gx < size.width + gridStep * 20) {
                drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), 1f)
                gx += gridStep
            }
            var gy = center.y + (effectiveOffsetY % gridStep) - gridStep * 20
            while (gy < size.height + gridStep * 20) {
                drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), 1f)
                gy += gridStep
            }

            // calibration view radius guide
            if (lockView) {
                drawCircle(
                    color = Color.Black.copy(alpha = 0.10f),
                    radius = viewRadiusMeters.toFloat() * effectiveScale,
                    center = center,
                    style = Stroke(width = 1.5f)
                )
            }

            // phone marker
            drawCircle(Color.Red.copy(alpha = 0.25f), radius = 18f, center = center)
            drawCircle(Color.Red, radius = 8f, center = center)

            // phone heading arrow (optional)
            val headingLen = 28f
            val rad = Math.toRadians(compassBearing.toDouble() - 90.0)
            val end = Offset(
                x = center.x + headingLen * kotlin.math.cos(rad).toFloat(),
                y = center.y + headingLen * kotlin.math.sin(rad).toFloat()
            )
            drawLine(Color.Red, center, end, strokeWidth = 3f)

            fun drawEstimate(mode: EstimatorMode, est: DeviceEstimate?, color: Color) {
                if (est == null) return
                val (x, y) = toLocalMeters(est.point.lat, est.point.lon)
                val pos = toScreen(x, y)
                val isSelected = mode == selectedMode
                val alpha = (est.confidence.coerceIn(0.15, 1.0)).toFloat()

                // line from phone to estimate
                drawLine(
                    color = color.copy(alpha = alpha * 0.6f),
                    start = center,
                    end = pos,
                    strokeWidth = if (isSelected) 3.5f else 2f,
                    pathEffect = if (isSelected) null else PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )

                // confidence circle
                val confRadius = (20f + 40f * alpha) * if (isSelected) 1.0f else 0.7f
                drawCircle(
                    color = color.copy(alpha = 0.12f),
                    radius = confRadius,
                    center = pos
                )

                // marker
                drawCircle(
                    color = color.copy(alpha = alpha),
                    radius = if (isSelected) 9f else 6f,
                    center = pos
                )
            }

            drawEstimate(EstimatorMode.BASELINE, baseline, Color(0xFF1565C0)) // blue
            drawEstimate(EstimatorMode.EKF, ekf, Color(0xFF2E7D32)) // green
            drawEstimate(EstimatorMode.PARTICLE, particle, Color(0xFFE91E63)) // pink
        }
    }
}

