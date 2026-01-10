package com.kaju.datawalkblue.data.repository

import android.content.Context
import com.google.gson.Gson
import com.kaju.datawalkblue.data.api.OverpassApi
import com.kaju.datawalkblue.data.api.OverpassApi.DataEstimation
import com.kaju.datawalkblue.data.api.OverpassApi.RateLimitedException
import com.kaju.datawalkblue.data.model.BoundingBox
import com.kaju.datawalkblue.data.model.DownloadMode
import com.kaju.datawalkblue.data.model.MapFeature
import com.kaju.datawalkblue.data.model.MapCacheInfo
import com.kaju.datawalkblue.data.model.TileCoverage
import com.kaju.datawalkblue.data.model.TilePlan
import com.kaju.datawalkblue.data.model.WalkMapData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos

class MapRepository(private val context: Context) {
    
    private val overpassApi = OverpassApi()
    private val gson = Gson()
    
    private val mapsDir: File
        get() = File(context.filesDir, "maps").also { it.mkdirs() }
    
    var currentMapData: WalkMapData? = null
        private set
    
    suspend fun downloadMap(boundingBox: BoundingBox): Result<WalkMapData> {
        return downloadMap(boundingBox, DownloadMode.CACHE)
    }

    suspend fun downloadMap(boundingBox: BoundingBox, mode: DownloadMode): Result<WalkMapData> {
        val result = when (mode) {
            DownloadMode.CACHE -> downloadMapWithCache(boundingBox)
            DownloadMode.REDOWNLOAD -> downloadMapTiled(boundingBox, useCache = false)
            DownloadMode.SKIP -> Result.failure(IllegalArgumentException("SKIP mode must be handled by caller"))
        }

        result.onSuccess { mapData ->
            currentMapData = mapData
            saveMapToFile(mapData, "current_map.json")
        }

        return result
    }
    
    suspend fun estimateDownloadSize(boundingBox: BoundingBox): Result<DataEstimation> {
        return estimateDownloadSizeTiled(boundingBox)
    }

    private suspend fun estimateDownloadSizeTiled(boundingBox: BoundingBox): Result<DataEstimation> = withContext(Dispatchers.IO) {
        val steps = chooseGridSteps(boundingBox)
        val grid = splitIntoGrid(boundingBox, steps = steps)

        var totalFeatures = 0
        var buildings = 0
        var streets = 0

        for (cell in grid) {
            val res = overpassApi.estimateDataSize(cell)
            val est = res.getOrElse { e -> return@withContext Result.failure(e) }
            totalFeatures += est.totalFeatures
            buildings += est.buildings
            streets += est.streets
        }

        Result.success(
            DataEstimation(
                totalFeatures = totalFeatures,
                buildings = buildings,
                streets = streets,
                estimatedSizeKb = totalFeatures * 2
            )
        )
    }
    
    suspend fun loadSavedMap(): WalkMapData? = withContext(Dispatchers.IO) {
        try {
            val file = File(mapsDir, "current_map.json")
            if (file.exists()) {
                val json = file.readText()
                val mapData = gson.fromJson(json, WalkMapData::class.java)
                currentMapData = mapData
                mapData
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun downloadMapWithCache(boundingBox: BoundingBox): Result<WalkMapData> = withContext(Dispatchers.IO) {
        val selectedResult = downloadMapTiled(boundingBox, useCache = true)
        val selectedMap = selectedResult.getOrElse { e -> return@withContext Result.failure(e) }

        val plan = planTiles(boundingBox)
        val previewBbox = plan.previewBoundingBox

        val cachedForPreview = loadAllCachedMaps().filter { it.boundingBox.intersects(previewBbox) }

        val pieces = mutableListOf<WalkMapData>()
        pieces.add(clipToBoundingBox(selectedMap, previewBbox))
        cachedForPreview.forEach { cached ->
            pieces.add(clipToBoundingBox(cached, previewBbox))
        }

        val buildings = pieces.flatMap { it.buildings }.distinctBy { it.id }
        val streets = pieces.flatMap { it.streets }.distinctBy { it.id }

        Result.success(
            WalkMapData(
                boundingBox = previewBbox,
                buildings = buildings,
                streets = streets
            )
        )
    }

    private fun chooseGridSteps(boundingBox: BoundingBox): Int {
        val minLat = minOf(boundingBox.minLat, boundingBox.maxLat)
        val maxLat = maxOf(boundingBox.minLat, boundingBox.maxLat)
        val minLon = minOf(boundingBox.minLon, boundingBox.maxLon)
        val maxLon = maxOf(boundingBox.minLon, boundingBox.maxLon)

        val centerLat = (minLat + maxLat) / 2.0
        val metersPerDegLat = 110574.0
        val metersPerDegLon = 111320.0 * cos(Math.toRadians(centerLat))

        val widthMeters = (maxLon - minLon) * metersPerDegLon
        val heightMeters = (maxLat - minLat) * metersPerDegLat

        val maxSide = maxOf(widthMeters, heightMeters)
        val targetTileMeters = 500.0

        val steps = ceil(maxSide / targetTileMeters)
            .toInt()
            .coerceIn(1, 8)

        return steps
    }

    private fun tileKey(boundingBox: BoundingBox): String {
        val minLat = minOf(boundingBox.minLat, boundingBox.maxLat)
        val maxLat = maxOf(boundingBox.minLat, boundingBox.maxLat)
        val minLon = minOf(boundingBox.minLon, boundingBox.maxLon)
        val maxLon = maxOf(boundingBox.minLon, boundingBox.maxLon)

        fun f(v: Double): String = String.format(Locale.US, "%.6f", v)
        return "${f(minLat)}_${f(minLon)}_${f(maxLat)}_${f(maxLon)}"
    }

    private fun tileFileName(boundingBox: BoundingBox): String = "tile_${tileKey(boundingBox)}.json"

    private fun expandBoundingBoxMeters(boundingBox: BoundingBox, expansionMeters: Double): BoundingBox {
        val centerLat = (minOf(boundingBox.minLat, boundingBox.maxLat) + maxOf(boundingBox.minLat, boundingBox.maxLat)) / 2.0
        val metersPerDegLat = 110574.0
        val metersPerDegLon = 111320.0 * cos(Math.toRadians(centerLat))

        val dLat = (expansionMeters / metersPerDegLat)
        val dLon = (expansionMeters / metersPerDegLon)

        val minLat = minOf(boundingBox.minLat, boundingBox.maxLat) - dLat
        val maxLat = maxOf(boundingBox.minLat, boundingBox.maxLat) + dLat
        val minLon = minOf(boundingBox.minLon, boundingBox.maxLon) - dLon
        val maxLon = maxOf(boundingBox.minLon, boundingBox.maxLon) + dLon

        return BoundingBox(minLat = minLat, minLon = minLon, maxLat = maxLat, maxLon = maxLon)
    }

    suspend fun planTiles(selected: BoundingBox): TilePlan = withContext(Dispatchers.IO) {
        val expansionMeters = 250.0
        val preview = expandBoundingBoxMeters(selected, expansionMeters = expansionMeters)

        val steps = chooseGridSteps(selected)
        val grid = splitIntoGrid(selected, steps = steps)

        val cachedMaps = loadAllCachedMaps().filter { it.boundingBox.intersects(preview) }

        val cachedCoverage = ArrayList<BoundingBox>()
        for (m in cachedMaps) {
            cachedCoverage.add(m.boundingBox)
        }

        val tiles = grid.map { cell ->
            val tileFile = File(mapsDir, tileFileName(cell))
            val isCachedByFile = tileFile.exists()
            val isCachedByOther = cachedMaps.any { it.boundingBox.contains(cell) && hasAnyGeometryInBoundingBox(it, cell) }
            TileCoverage(
                boundingBox = cell,
                isCached = isCachedByFile || isCachedByOther
            )
        }

        TilePlan(
            selectedBoundingBox = selected,
            previewBoundingBox = preview,
            tiles = tiles,
            cachedCoverage = cachedCoverage
        )
    }

    private fun hasAnyGeometryInBoundingBox(mapData: WalkMapData, boundingBox: BoundingBox): Boolean {
        if (!mapData.boundingBox.intersects(boundingBox)) return false
        if (mapData.buildings.isEmpty() && mapData.streets.isEmpty()) return false
        return mapData.buildings.any { featureIntersectsBoundingBox(it, boundingBox) } ||
            mapData.streets.any { featureIntersectsBoundingBox(it, boundingBox) }
    }

    private suspend fun downloadMapTiled(boundingBox: BoundingBox, useCache: Boolean): Result<WalkMapData> = withContext(Dispatchers.IO) {
        val steps = chooseGridSteps(boundingBox)
        val grid = splitIntoGrid(boundingBox, steps = steps)

        val cachedMaps = if (useCache) {
            loadAllCachedMaps().filter { it.boundingBox.intersects(boundingBox) }
        } else {
            emptyList()
        }

        val pieces = mutableListOf<WalkMapData>()
        val errors = mutableListOf<Throwable>()
        var rateLimited: RateLimitedException? = null

        // Keep requests gentle to reduce 429s.
        val perTileDelayMs = 700L

        for (cell in grid) {
            if (useCache) {
                val tileFile = File(mapsDir, tileFileName(cell))
                if (tileFile.exists()) {
                    try {
                        val json = tileFile.readText()
                        val mapData = gson.fromJson(json, WalkMapData::class.java)
                        if (mapData != null) {
                            pieces.add(clipToBoundingBox(mapData, cell))
                            continue
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            val cached = cachedMaps.firstOrNull { it.boundingBox.contains(cell) && hasAnyGeometryInBoundingBox(it, cell) }
            if (cached != null) {
                pieces.add(clipToBoundingBox(cached, cell))
                continue
            }

            if (perTileDelayMs > 0) delay(perTileDelayMs)

            val downloaded = overpassApi.fetchMapData(cell)
            downloaded.fold(
                onSuccess = { piece ->
                    saveMapToFile(piece, tileFileName(cell))
                    pieces.add(piece)
                },
                onFailure = { e ->
                    val rl = e as? RateLimitedException
                    if (rl != null) {
                        rateLimited = rl
                        // Stop immediately so we don't hammer the API further.
                        return@withContext Result.failure(
                            RateLimitedException(
                                retryAfterSeconds = rl.retryAfterSeconds,
                                message = buildString {
                                    append(rl.message ?: "Overpass API rate limit hit (HTTP 429).")
                                    append(" Downloaded/satisfied ${pieces.size} / ${grid.size} tiles so far; progress is saved.")
                                }
                            )
                        )
                    }
                    errors.add(e)
                    // Continue: a single tile failure shouldn't invalidate already-downloaded tiles.
                }
            )
        }

        if (pieces.isEmpty() && errors.isNotEmpty()) {
            return@withContext Result.failure(errors.first())
        }

        val buildings = pieces.flatMap { it.buildings }.distinctBy { it.id }
        val streets = pieces.flatMap { it.streets }.distinctBy { it.id }

        Result.success(
            WalkMapData(
                boundingBox = boundingBox,
                buildings = buildings,
                streets = streets
            )
        )
    }

    private fun splitIntoGrid(boundingBox: BoundingBox, steps: Int): List<BoundingBox> {
        val minLat = minOf(boundingBox.minLat, boundingBox.maxLat)
        val maxLat = maxOf(boundingBox.minLat, boundingBox.maxLat)
        val minLon = minOf(boundingBox.minLon, boundingBox.maxLon)
        val maxLon = maxOf(boundingBox.minLon, boundingBox.maxLon)

        val latStep = (maxLat - minLat) / steps.toDouble()
        val lonStep = (maxLon - minLon) / steps.toDouble()

        val cells = ArrayList<BoundingBox>(steps * steps)
        for (i in 0 until steps) {
            for (j in 0 until steps) {
                val cellMinLat = minLat + i * latStep
                val cellMaxLat = if (i == steps - 1) maxLat else (minLat + (i + 1) * latStep)
                val cellMinLon = minLon + j * lonStep
                val cellMaxLon = if (j == steps - 1) maxLon else (minLon + (j + 1) * lonStep)
                cells.add(
                    BoundingBox(
                        minLat = cellMinLat,
                        minLon = cellMinLon,
                        maxLat = cellMaxLat,
                        maxLon = cellMaxLon
                    )
                )
            }
        }
        return cells
    }

    private fun clipToBoundingBox(mapData: WalkMapData, boundingBox: BoundingBox): WalkMapData {
        val buildings = mapData.buildings.filter { featureIntersectsBoundingBox(it, boundingBox) }
        val streets = mapData.streets.filter { featureIntersectsBoundingBox(it, boundingBox) }
        return WalkMapData(
            boundingBox = boundingBox,
            buildings = buildings,
            streets = streets,
            downloadedAt = mapData.downloadedAt
        )
    }

    private fun featureIntersectsBoundingBox(feature: MapFeature, boundingBox: BoundingBox): Boolean {
        return feature.coordinates.any { boundingBox.contains(it.lat, it.lon) }
    }

    private suspend fun loadAllCachedMaps(): List<WalkMapData> {
        val maps = mutableListOf<WalkMapData>()

        loadSavedMap()?.let { maps.add(it) }

        val tileFiles = getCachedTileFiles()
        for (file in tileFiles) {
            try {
                val json = file.readText()
                val mapData = gson.fromJson(json, WalkMapData::class.java)
                if (mapData != null) maps.add(mapData)
            } catch (_: Exception) {
            }
        }

        val walkFiles = getSavedWalks()
        for (file in walkFiles) {
            try {
                val json = file.readText()
                val mapData = gson.fromJson(json, WalkMapData::class.java)
                if (mapData != null) maps.add(mapData)
            } catch (_: Exception) {
            }
        }

        return maps
    }
    
    private suspend fun saveMapToFile(mapData: WalkMapData, filename: String) = withContext(Dispatchers.IO) {
        try {
            val file = File(mapsDir, filename)
            val json = gson.toJson(mapData)
            file.writeText(json)
        } catch (e: Exception) {
            // Ignore save errors
        }
    }
    
    suspend fun saveWalkExport(mapData: WalkMapData, walkId: Long) = withContext(Dispatchers.IO) {
        saveMapToFile(mapData, "walk_${walkId}.json")
    }

    suspend fun loadWalkExport(walkId: Long): WalkMapData? = withContext(Dispatchers.IO) {
        try {
            val file = File(mapsDir, "walk_${walkId}.json")
            if (!file.exists()) return@withContext null
            val json = file.readText()
            gson.fromJson(json, WalkMapData::class.java)
        } catch (e: Exception) {
            null
        }
    }

    suspend fun deleteWalkExport(walkId: Long) = withContext(Dispatchers.IO) {
        try {
            File(mapsDir, "walk_${walkId}.json").delete()
        } catch (_: Exception) {
        }
    }
    
    fun getSavedWalks(): List<File> {
        return mapsDir.listFiles { file -> 
            file.name.startsWith("walk_") && file.name.endsWith(".json") 
        }?.toList() ?: emptyList()
    }

    fun getCachedTileFiles(): List<File> {
        return mapsDir.listFiles { file ->
            file.name.startsWith("tile_") && file.name.endsWith(".json")
        }?.toList() ?: emptyList()
    }

    suspend fun getCachedTileBoundingBoxes(): List<BoundingBox> = withContext(Dispatchers.IO) {
        val boxes = mutableListOf<BoundingBox>()
        for (file in getCachedTileFiles()) {
            try {
                val json = file.readText()
                val mapData = gson.fromJson(json, WalkMapData::class.java)
                if (mapData != null) boxes.add(mapData.boundingBox)
            } catch (_: Exception) {
            }
        }
        boxes
    }

    suspend fun getMapCacheInfo(): MapCacheInfo = withContext(Dispatchers.IO) {
        val currentFile = File(mapsDir, "current_map.json")
        val currentBytes = if (currentFile.exists()) currentFile.length() else 0L

        val tileFiles = getCachedTileFiles()
        val tileBytes = tileFiles.sumOf { it.length() }

        val walkFiles = getSavedWalks()
        val walkBytes = walkFiles.sumOf { it.length() }

        MapCacheInfo(
            hasCurrentMap = currentFile.exists() || currentMapData != null,
            currentMapBytes = currentBytes,
            cachedTileCount = tileFiles.size,
            cachedTileBytes = tileBytes,
            cachedWalkExportCount = walkFiles.size,
            cachedWalkExportBytes = walkBytes
        )
    }
    
    fun clearCurrentMap() {
        currentMapData = null
        try {
            File(mapsDir, "current_map.json").delete()
        } catch (_: Exception) {
        }
    }
}
