package com.kaju.datawalkblue.data.api

import android.util.Log
import com.google.gson.Gson
import com.kaju.datawalkblue.data.model.BoundingBox
import com.kaju.datawalkblue.data.model.Coordinate
import com.kaju.datawalkblue.data.model.FeatureType
import com.kaju.datawalkblue.data.model.MapFeature
import com.kaju.datawalkblue.data.model.OverpassResponse
import com.kaju.datawalkblue.data.model.WalkMapData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class OverpassApi {
    
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
    
    private val gson = Gson()
    
    companion object {
        private const val TAG = "OverpassApi"
        private const val OVERPASS_URL = "https://overpass-api.de/api/interpreter"
    }

    private data class OverpassHttpResult(
        val code: Int,
        val body: String?,
        val retryAfterSeconds: Long? = null
    )

    class RateLimitedException(
        val retryAfterSeconds: Long? = null,
        message: String
    ) : Exception(message)

    private fun splitBoundingBox(boundingBox: BoundingBox): Pair<BoundingBox, BoundingBox> {
        val dLat = abs(boundingBox.maxLat - boundingBox.minLat)
        val dLon = abs(boundingBox.maxLon - boundingBox.minLon)
        return if (dLat >= dLon) {
            val midLat = (boundingBox.minLat + boundingBox.maxLat) / 2.0
            val a = BoundingBox(
                minLat = boundingBox.minLat,
                minLon = boundingBox.minLon,
                maxLat = midLat,
                maxLon = boundingBox.maxLon
            )
            val b = BoundingBox(
                minLat = midLat,
                minLon = boundingBox.minLon,
                maxLat = boundingBox.maxLat,
                maxLon = boundingBox.maxLon
            )
            a to b
        } else {
            val midLon = (boundingBox.minLon + boundingBox.maxLon) / 2.0
            val a = BoundingBox(
                minLat = boundingBox.minLat,
                minLon = boundingBox.minLon,
                maxLat = boundingBox.maxLat,
                maxLon = midLon
            )
            val b = BoundingBox(
                minLat = boundingBox.minLat,
                minLon = midLon,
                maxLat = boundingBox.maxLat,
                maxLon = boundingBox.maxLon
            )
            a to b
        }
    }

    private fun executeQuery(query: String): OverpassHttpResult {
        val requestBody = "data=$query".toRequestBody("application/x-www-form-urlencoded".toMediaType())
        val request = Request.Builder()
            .url(OVERPASS_URL)
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string()
            val retryAfterHeader = response.header("Retry-After")?.trim()
            val retryAfterSeconds = retryAfterHeader?.toLongOrNull()
            return OverpassHttpResult(code = response.code, body = body, retryAfterSeconds = retryAfterSeconds)
        }
    }

    private fun parseCountTotal(responseBody: String): Int {
        val match = Regex("\"total\"\\s*:\\s*\\\"?(\\d+)\\\"?").find(responseBody)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
    
    suspend fun fetchMapData(boundingBox: BoundingBox): Result<WalkMapData> = withContext(Dispatchers.IO) {
        try {
            fetchMapDataWithSplit(boundingBox, splitDepth = 0)
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching map data", e)
            Result.failure(e)
        }
    }

    private fun fetchMapDataWithSplit(boundingBox: BoundingBox, splitDepth: Int): Result<WalkMapData> {
        val bbox = "${boundingBox.minLat},${boundingBox.minLon},${boundingBox.maxLat},${boundingBox.maxLon}"

        val query = """
[out:json][timeout:60];
(
  way["building"]($bbox);
  way["highway"~"^(primary|secondary|tertiary|residential|unclassified|pedestrian|footway|path|service)$"]($bbox);
);
out body geom;
""".trimIndent()

        Log.d(TAG, "Fetching map data for bbox: $bbox")

        val httpResult = executeQuery(query)
        if (httpResult.code == 429) {
            val retryAfter = httpResult.retryAfterSeconds
            val hint = if (retryAfter != null && retryAfter > 0) {
                "Please wait ~${retryAfter}s and try again."
            } else {
                "Please wait a bit and try again (rate limited)."
            }
            return Result.failure(
                RateLimitedException(
                    retryAfterSeconds = retryAfter,
                    message = "Overpass API rate limit hit (HTTP 429). $hint"
                )
            )
        }
        if (httpResult.code == 504) {
            if (splitDepth >= 2) {
                return Result.failure(Exception("Bounding box contains too much data. Please reduce the area and try again."))
            }
            val (a, b) = splitBoundingBox(boundingBox)
            val ra = fetchMapDataWithSplit(a, splitDepth + 1)
            val rb = fetchMapDataWithSplit(b, splitDepth + 1)
            return ra.fold(
                onSuccess = { ma ->
                    rb.map { mb ->
                        val buildings = (ma.buildings + mb.buildings).distinctBy { it.id }
                        val streets = (ma.streets + mb.streets).distinctBy { it.id }
                        WalkMapData(
                            boundingBox = boundingBox,
                            buildings = buildings,
                            streets = streets
                        )
                    }
                },
                onFailure = { e -> Result.failure(e) }
            )
        }

        if (httpResult.code !in 200..299) {
            return Result.failure(Exception("API request failed: ${httpResult.code}"))
        }

        val responseBody = httpResult.body ?: return Result.failure(Exception("Empty response"))
        val overpassResponse = gson.fromJson(responseBody, OverpassResponse::class.java)

        val buildings = mutableListOf<MapFeature>()
        val streets = mutableListOf<MapFeature>()

        for (element in overpassResponse.elements) {
            if (element.type != "way" || element.geometry == null) continue

            val coordinates = element.geometry.map { Coordinate(it.lat, it.lon) }
            val tags = element.tags ?: emptyMap()
            val name = tags["name"]

            val feature = MapFeature(
                id = element.id,
                type = if (tags.containsKey("building")) FeatureType.BUILDING else FeatureType.STREET,
                name = name,
                coordinates = coordinates
            )

            if (tags.containsKey("building")) {
                buildings.add(feature)
            } else if (tags.containsKey("highway")) {
                streets.add(feature)
            }
        }

        Log.d(TAG, "Fetched ${buildings.size} buildings and ${streets.size} streets")
        return Result.success(
            WalkMapData(
                boundingBox = boundingBox,
                buildings = buildings,
                streets = streets
            )
        )
    }
    
    data class DataEstimation(
        val totalFeatures: Int,
        val buildings: Int,
        val streets: Int,
        val estimatedSizeKb: Int
    )

    suspend fun estimateDataSize(boundingBox: BoundingBox): Result<DataEstimation> = withContext(Dispatchers.IO) {
        try {
            estimateDataSizeWithSplit(boundingBox, splitDepth = 0)
        } catch (e: Exception) {
            Log.e(TAG, "Error estimating data size", e)
            Result.failure(e)
        }
    }

    private fun estimateDataSizeWithSplit(boundingBox: BoundingBox, splitDepth: Int): Result<DataEstimation> {
        val bbox = "${boundingBox.minLat},${boundingBox.minLon},${boundingBox.maxLat},${boundingBox.maxLon}"

        val query = """
[out:json][timeout:30];
(
  way["building"]($bbox);
  way["highway"~"^(primary|secondary|tertiary|residential|unclassified|pedestrian|footway|path|service)$"]($bbox);
);
out count;
""".trimIndent()

        val buildingQuery = """
[out:json][timeout:30];
way["building"]($bbox);
out count;
""".trimIndent()

        val totalResult = executeQuery(query)
        if (totalResult.code == 429) {
            val retryAfter = totalResult.retryAfterSeconds
            val hint = if (retryAfter != null && retryAfter > 0) {
                "Please wait ~${retryAfter}s and try again."
            } else {
                "Please wait a bit and try again (rate limited)."
            }
            return Result.failure(
                RateLimitedException(
                    retryAfterSeconds = retryAfter,
                    message = "Overpass API rate limit hit (HTTP 429). $hint"
                )
            )
        }
        if (totalResult.code == 504) {
            if (splitDepth >= 2) {
                return Result.failure(Exception("Bounding box contains too much data. Please reduce the area and try again."))
            }
            val (a, b) = splitBoundingBox(boundingBox)
            val ra = estimateDataSizeWithSplit(a, splitDepth + 1)
            val rb = estimateDataSizeWithSplit(b, splitDepth + 1)
            return ra.fold(
                onSuccess = { ea ->
                    rb.map { eb ->
                        val total = ea.totalFeatures + eb.totalFeatures
                        val buildings = ea.buildings + eb.buildings
                        val streets = maxOf(0, total - buildings)
                        DataEstimation(
                            totalFeatures = total,
                            buildings = buildings,
                            streets = streets,
                            estimatedSizeKb = total * 2
                        )
                    }
                },
                onFailure = { e -> Result.failure(e) }
            )
        }

        if (totalResult.code !in 200..299) {
            return Result.failure(Exception("API request failed: ${totalResult.code}"))
        }

        val totalBody = totalResult.body ?: return Result.failure(Exception("Empty response"))
        val buildingResult = executeQuery(buildingQuery)
        if (buildingResult.code == 429) {
            val retryAfter = buildingResult.retryAfterSeconds
            val hint = if (retryAfter != null && retryAfter > 0) {
                "Please wait ~${retryAfter}s and try again."
            } else {
                "Please wait a bit and try again (rate limited)."
            }
            return Result.failure(
                RateLimitedException(
                    retryAfterSeconds = retryAfter,
                    message = "Overpass API rate limit hit (HTTP 429). $hint"
                )
            )
        }
        if (buildingResult.code !in 200..299) {
            return Result.failure(Exception("Building count request failed: ${buildingResult.code}"))
        }

        val buildingBody = buildingResult.body ?: return Result.failure(Exception("Empty building response"))

        val totalFeatures = parseCountTotal(totalBody)
        val buildings = parseCountTotal(buildingBody)
        val streets = maxOf(0, totalFeatures - buildings)
        val estimatedSizeKb = totalFeatures * 2

        return Result.success(
            DataEstimation(
                totalFeatures = totalFeatures,
                buildings = buildings,
                streets = streets,
                estimatedSizeKb = estimatedSizeKb
            )
        )
    }
}
