package com.kaju.datawalkblue.data.model

import com.google.gson.annotations.SerializedName

data class BoundingBox(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double
) {
    val centerLat: Double get() = (minLat + maxLat) / 2
    val centerLon: Double get() = (minLon + maxLon) / 2
 
     fun contains(lat: Double, lon: Double): Boolean {
         val minLatN = minLat.coerceAtMost(maxLat)
         val maxLatN = minLat.coerceAtLeast(maxLat)
         val minLonN = minLon.coerceAtMost(maxLon)
         val maxLonN = minLon.coerceAtLeast(maxLon)
         return lat in minLatN..maxLatN && lon in minLonN..maxLonN
     }

     fun contains(other: BoundingBox): Boolean {
         val minLatA = minLat.coerceAtMost(maxLat)
         val maxLatA = minLat.coerceAtLeast(maxLat)
         val minLonA = minLon.coerceAtMost(maxLon)
         val maxLonA = minLon.coerceAtLeast(maxLon)

         val minLatB = other.minLat.coerceAtMost(other.maxLat)
         val maxLatB = other.minLat.coerceAtLeast(other.maxLat)
         val minLonB = other.minLon.coerceAtMost(other.maxLon)
         val maxLonB = other.minLon.coerceAtLeast(other.maxLon)

         return minLatB >= minLatA && maxLatB <= maxLatA && minLonB >= minLonA && maxLonB <= maxLonA
     }
 
     fun intersects(other: BoundingBox): Boolean {
         val minLatA = minLat.coerceAtMost(maxLat)
         val maxLatA = minLat.coerceAtLeast(maxLat)
         val minLonA = minLon.coerceAtMost(maxLon)
         val maxLonA = minLon.coerceAtLeast(maxLon)
 
         val minLatB = other.minLat.coerceAtMost(other.maxLat)
         val maxLatB = other.minLat.coerceAtLeast(other.maxLat)
         val minLonB = other.minLon.coerceAtMost(other.maxLon)
         val maxLonB = other.minLon.coerceAtLeast(other.maxLon)
 
         val overlapsLat = maxLatA >= minLatB && maxLatB >= minLatA
         val overlapsLon = maxLonA >= minLonB && maxLonB >= minLonA
         return overlapsLat && overlapsLon
     }
    
    val widthMeters: Double get() {
        val avgLat = Math.toRadians(centerLat)
        val lonDiff = maxLon - minLon
        return lonDiff * 111320 * kotlin.math.cos(avgLat)
    }
    
    val heightMeters: Double get() {
        val latDiff = maxLat - minLat
        return latDiff * 110574
    }
    
    companion object {
        fun fromCenter(lat: Double, lon: Double, sizeMeters: Double): BoundingBox {
            val latOffset = (sizeMeters / 2) / 110574
            val lonOffset = (sizeMeters / 2) / (111320 * kotlin.math.cos(Math.toRadians(lat)))
            return BoundingBox(
                minLat = lat - latOffset,
                minLon = lon - lonOffset,
                maxLat = lat + latOffset,
                maxLon = lon + lonOffset
            )
        }
    }
}

data class OverpassResponse(
    @SerializedName("elements") val elements: List<OverpassElement>
)

data class OverpassElement(
    @SerializedName("type") val type: String,
    @SerializedName("id") val id: Long,
    @SerializedName("lat") val lat: Double? = null,
    @SerializedName("lon") val lon: Double? = null,
    @SerializedName("nodes") val nodes: List<Long>? = null,
    @SerializedName("geometry") val geometry: List<OverpassGeometry>? = null,
    @SerializedName("tags") val tags: Map<String, String>? = null
)

data class OverpassGeometry(
    @SerializedName("lat") val lat: Double,
    @SerializedName("lon") val lon: Double
)

data class MapFeature(
    val id: Long,
    val type: FeatureType,
    val name: String?,
    val coordinates: List<Coordinate>
)

data class Coordinate(
    val lat: Double,
    val lon: Double
)

enum class FeatureType {
    BUILDING,
    STREET,
    PATH
}

enum class DownloadMode {
    SKIP,
    CACHE,
    REDOWNLOAD
}

data class WalkMapData(
    val boundingBox: BoundingBox,
    val buildings: List<MapFeature>,
    val streets: List<MapFeature>,
    val downloadedAt: Long = System.currentTimeMillis()
) {
    val totalFeatures: Int get() = buildings.size + streets.size
    val estimatedSizeKb: Int get() = (buildings.sumOf { it.coordinates.size } + streets.sumOf { it.coordinates.size }) * 16 / 1024
}

data class MapCacheInfo(
    val hasCurrentMap: Boolean,
    val currentMapBytes: Long,
    val cachedTileCount: Int,
    val cachedTileBytes: Long,
    val cachedWalkExportCount: Int,
    val cachedWalkExportBytes: Long
) {
    val totalBytes: Long get() = currentMapBytes + cachedTileBytes + cachedWalkExportBytes
}

data class TileCoverage(
    val boundingBox: BoundingBox,
    val isCached: Boolean
)

data class TilePlan(
    val selectedBoundingBox: BoundingBox,
    val previewBoundingBox: BoundingBox,
    val tiles: List<TileCoverage>,
    val cachedCoverage: List<BoundingBox>
) {
    val totalTiles: Int get() = tiles.size
    val cachedTiles: Int get() = tiles.count { it.isCached }
    val missingTiles: Int get() = tiles.count { !it.isCached }
}

data class DeviceLocation(
    val hashedId: String,
    val lat: Double,
    val lon: Double,
    val detectionCount: Int,
    val lastSeen: Long,
    val isInBuilding: Boolean = false,
    val isBeyondMaxDistance: Boolean = false,
    val rawEstimatedDistance: Double? = null,
    val isUwbSupported: Boolean = false,
    val uwbDistance: Float? = null,
    val uwbAzimuth: Float? = null,
    val uwbElevation: Float? = null,
    val positionSource: PositionSource = PositionSource.RSSI_ONLY,
    val estimatorMode: com.kaju.datawalkblue.util.EstimatorMode? = null,
    val confidence: Double? = null,
    val rmsErrorMeters: Double? = null
)

enum class PositionSource {
    RSSI_ONLY,
    UWB_ONLY,
    UWB_RSSI_FUSED
}
