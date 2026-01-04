package com.kaju.datawalkblue.util

import com.kaju.datawalkblue.data.model.MapFeature
import com.kaju.datawalkblue.data.model.WalkMapData
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class BuildingSpatialIndex(mapData: WalkMapData, cellSizeDegrees: Double = DEFAULT_CELL_SIZE_DEGREES) {

    data class PolygonEntry(
        val id: Long,
        val minLat: Double,
        val minLon: Double,
        val maxLat: Double,
        val maxLon: Double,
        val polygon: List<CollisionDetector.Point>
    )

    private val bbox = mapData.boundingBox
    private val cellSize = cellSizeDegrees

    private val cols: Int
    private val rows: Int

    private val grid: HashMap<Long, MutableList<PolygonEntry>> = HashMap()

    init {
        cols = max(1, floor((bbox.maxLon - bbox.minLon) / cellSize).toInt() + 1)
        rows = max(1, floor((bbox.maxLat - bbox.minLat) / cellSize).toInt() + 1)

        mapData.buildings.forEach { building ->
            val entry = toEntry(building) ?: return@forEach
            insert(entry)
        }
    }

    fun candidates(lat: Double, lon: Double): List<PolygonEntry> {
        val col = lonToCol(lon)
        val row = latToRow(lat)
        val key = key(row, col)
        return grid[key] ?: emptyList()
    }

    private fun toEntry(feature: MapFeature): PolygonEntry? {
        if (feature.coordinates.size < 3) return null

        var minLat = Double.POSITIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY

        val polygon = feature.coordinates.map {
            minLat = min(minLat, it.lat)
            minLon = min(minLon, it.lon)
            maxLat = max(maxLat, it.lat)
            maxLon = max(maxLon, it.lon)
            CollisionDetector.Point(it.lat, it.lon)
        }

        return PolygonEntry(
            id = feature.id,
            minLat = minLat,
            minLon = minLon,
            maxLat = maxLat,
            maxLon = maxLon,
            polygon = polygon
        )
    }

    private fun insert(entry: PolygonEntry) {
        val minCol = lonToCol(entry.minLon)
        val maxCol = lonToCol(entry.maxLon)
        val minRow = latToRow(entry.minLat)
        val maxRow = latToRow(entry.maxLat)

        for (r in minRow..maxRow) {
            for (c in minCol..maxCol) {
                val k = key(r, c)
                val list = grid.getOrPut(k) { mutableListOf() }
                list.add(entry)
            }
        }
    }

    private fun lonToCol(lon: Double): Int {
        val normalized = ((lon - bbox.minLon) / cellSize)
        return normalized.toInt().coerceIn(0, cols - 1)
    }

    private fun latToRow(lat: Double): Int {
        val normalized = ((lat - bbox.minLat) / cellSize)
        return normalized.toInt().coerceIn(0, rows - 1)
    }

    private fun key(row: Int, col: Int): Long {
        return (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFF)
    }

    private companion object {
        private const val DEFAULT_CELL_SIZE_DEGREES = 0.0008
    }
}
