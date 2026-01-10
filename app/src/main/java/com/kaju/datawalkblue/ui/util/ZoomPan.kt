package com.kaju.datawalkblue.ui.util

import androidx.compose.ui.geometry.Offset

/**
 * Applies a combined pinch-zoom + pan gesture to a (scale, offset) transform where:
 *
 *   screen = (base - viewportCenter) * scale + viewportCenter + offset
 *
 * with [offset] stored in screen pixels.
 *
 * The update keeps the gesture [centroid] visually stable while zooming.
 */
fun applyZoomPanGesture(
    oldScale: Float,
    oldOffset: Offset,
    centroid: Offset,
    pan: Offset,
    zoom: Float,
    minScale: Float,
    maxScale: Float,
    viewportCenter: Offset
): Pair<Float, Offset> {
    val clampedScale = (oldScale * zoom).coerceIn(minScale, maxScale)
    val scaleRatio = if (oldScale > 1e-9f) (clampedScale / oldScale) else 1f

    // For screen = (base - viewportCenter)*scale + viewportCenter + offset:
    // Keep the base point under centroid stable while scaling by adjusting offset.
    // newOffset = oldOffset*ratio + (centroid-viewportCenter)*(1-ratio) + pan
    val newOffset =
        (oldOffset * scaleRatio) +
            ((centroid - viewportCenter) * (1f - scaleRatio)) +
            pan

    return clampedScale to newOffset
}

