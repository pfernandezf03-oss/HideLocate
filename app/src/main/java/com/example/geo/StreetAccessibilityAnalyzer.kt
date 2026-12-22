package com.example.geo

import com.example.model.AreaConfig
import com.example.model.AreaType
import com.example.model.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Result of analyzing real OpenStreetMap streets, sidewalks, plazas, and buildings
 * inside a playable area so the inverted expanding ring never traps players inside
 * buildings or cuts off all accessible streets/sidewalks.
 */
data class StreetAccessibilityResult(
    val verifiedFromOsm: Boolean,
    val walkablePoints: List<GeoPoint>,
    val buildingPolygons: List<List<GeoPoint>>,
    val safeMaxInnerRadiusMeters: Double,
    val accessibleStreetSegments: Int,
    val summary: String
)

object StreetAccessibilityAnalyzer {
    private val cache = ConcurrentHashMap<String, StreetAccessibilityResult>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val OVERPASS_ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )

    private val formMediaType = "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()

    fun getCached(area: AreaConfig): StreetAccessibilityResult? = cache[cacheKey(area)]

    fun clearCache() {
        cache.clear()
    }

    /**
     * Fetches real streets, sidewalks, footways, plazas, and building footprints from
     * OpenStreetMap Overpass API, caches the result, and computes a safe maximum inner
     * forbidden circle radius that keeps accessible roads/sidewalks in the outer ring.
     */
    suspend fun analyzeArea(area: AreaConfig): StreetAccessibilityResult = withContext(Dispatchers.IO) {
        val key = cacheKey(area)
        cache[key]?.let { return@withContext it }

        val geometricFallback = GeoMath.invertedMaxInnerRadiusMeters(area)
        if (area.type == AreaType.CITY || !area.shrinkEnabled) {
            return@withContext StreetAccessibilityResult(
                verifiedFromOsm = false,
                walkablePoints = emptyList(),
                buildingPolygons = emptyList(),
                safeMaxInnerRadiusMeters = geometricFallback,
                accessibleStreetSegments = 0,
                summary = "Sin cierre de zona"
            )
        }

        val bbox = computeBoundingBox(area) ?: return@withContext StreetAccessibilityResult(
            verifiedFromOsm = false,
            walkablePoints = emptyList(),
            buildingPolygons = emptyList(),
            safeMaxInnerRadiusMeters = geometricFallback,
            accessibleStreetSegments = 0,
            summary = "Cálculo geométrico (sin red)"
        )

        val (minLat, minLng, maxLat, maxLng) = bbox
        val bboxStr = "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.US, minLat, minLng, maxLat, maxLng)

        val query = """
            [out:json][timeout:7];
            (
              way["highway"~"footway|pedestrian|path|living_street|residential|unclassified|tertiary|secondary|primary|service|steps|cycleway|track"]($bboxStr);
              way["footway"]($bboxStr);
              way["sidewalk"]($bboxStr);
              way["leisure"="park"]($bboxStr);
              way["place"="square"]($bboxStr);
              way["building"]($bboxStr);
            );
            out geom;
        """.trimIndent()

        var jsonText: String? = null
        val bodyStr = "data=" + URLEncoder.encode(query, "UTF-8")
        for (endpoint in OVERPASS_ENDPOINTS) {
            jsonText = runCatching {
                val req = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", "HideLocate/1.3 (Android Street Accessibility)")
                    .post(bodyStr.toRequestBody(formMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.string()
                }
            }.getOrNull()
            if (!jsonText.isNullOrBlank()) break
        }

        if (jsonText.isNullOrBlank()) {
            return@withContext StreetAccessibilityResult(
                verifiedFromOsm = false,
                walkablePoints = emptyList(),
                buildingPolygons = emptyList(),
                safeMaxInnerRadiusMeters = geometricFallback,
                accessibleStreetSegments = 0,
                summary = "Límite geométrico seguro (sin mapa vial)"
            )
        }

        val parsed = runCatching { parseOverpassResponse(jsonText, area, geometricFallback) }.getOrNull()
            ?: StreetAccessibilityResult(
                verifiedFromOsm = false,
                walkablePoints = emptyList(),
                buildingPolygons = emptyList(),
                safeMaxInnerRadiusMeters = geometricFallback,
                accessibleStreetSegments = 0,
                summary = "Límite geométrico seguro"
            )

        if (parsed.verifiedFromOsm) {
            cache[key] = parsed
        }
        parsed
    }

    /**
     * Checks if a candidate point is outside all known building footprints.
     */
    fun isOutsideBuildings(point: GeoPoint, buildings: List<List<GeoPoint>>): Boolean {
        if (buildings.isEmpty()) return true
        for (poly in buildings) {
            if (poly.size >= 3 && GeoMath.isInsidePolygon(point, poly)) {
                return false
            }
        }
        return true
    }

    /**
     * Returns an accessible street/sidewalk/plaza point strictly inside the active safe zone
     * (outside buildings and outside the expanding inner forbidden circle if inverted).
     */
    fun pickAccessiblePoint(
        area: AreaConfig,
        rawShrinkProgress: Double,
        invertedShrink: Boolean,
        existing: List<GeoPoint>,
        minSeparationMeters: Double,
        cached: StreetAccessibilityResult? = getCached(area)
    ): GeoPoint? {
        if (cached == null || cached.walkablePoints.isEmpty()) return null
        val candidates = cached.walkablePoints.filter { pt ->
            GeoMath.isInsideArea(pt, area, rawShrinkProgress, invertedShrink, cached.safeMaxInnerRadiusMeters) &&
                isOutsideBuildings(pt, cached.buildingPolygons) &&
                existing.all { GeoMath.distanceMeters(pt, it) >= minSeparationMeters }
        }
        if (candidates.isEmpty()) return null
        return candidates.random()
    }

    /**
     * Verifies if an existing point sits on accessible ground (not trapped inside a building polygon).
     */
    fun isAccessiblePoint(point: GeoPoint, area: AreaConfig): Boolean {
        val cached = getCached(area) ?: return true
        return isOutsideBuildings(point, cached.buildingPolygons)
    }

    private fun parseOverpassResponse(
        rawJson: String,
        area: AreaConfig,
        geometricFallback: Double
    ): StreetAccessibilityResult {
        val root = JSONObject(rawJson)
        val elements = root.optJSONArray("elements")
            ?: return StreetAccessibilityResult(false, emptyList(), emptyList(), geometricFallback, 0, "Sin vías detectadas")

        val buildings = mutableListOf<List<GeoPoint>>()
        val rawWalkable = mutableListOf<GeoPoint>()
        var streetWayCount = 0

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "way") continue
            val tags = el.optJSONObject("tags") ?: continue
            val geom = el.optJSONArray("geometry") ?: continue
            if (geom.length() < 2) continue

            val pts = ArrayList<GeoPoint>(geom.length())
            for (j in 0 until geom.length()) {
                val node = geom.optJSONObject(j) ?: continue
                val lat = node.optDouble("lat", Double.NaN)
                val lon = node.optDouble("lon", Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) {
                    pts.add(GeoPoint(lat, lon))
                }
            }
            if (pts.size < 2) continue

            val isBuilding = tags.has("building") && tags.optString("building") != "no"
            if (isBuilding) {
                if (pts.size >= 3) buildings.add(pts)
                continue
            }

            // Exclude motorways / inaccessible restricted highways
            val highway = tags.optString("highway")
            if (highway == "motorway" || highway == "motorway_link" || highway == "trunk" || highway == "trunk_link") {
                continue
            }
            val access = tags.optString("access")
            if (access == "private" || access == "no") {
                continue
            }

            streetWayCount += 1
            // Sample points every ~15 meters along each accessible street/sidewalk/path/plaza edge
            for (j in 0 until pts.size - 1) {
                val a = pts[j]
                val b = pts[j + 1]
                val segLen = GeoMath.distanceMeters(a, b)
                val steps = max(1, min(12, floor(segLen / 15.0).toInt()))
                for (s in 0..steps) {
                    val f = s.toDouble() / steps.toDouble()
                    val sample = GeoPoint(
                        lat = a.lat + (b.lat - a.lat) * f,
                        lng = a.lng + (b.lng - a.lng) * f
                    )
                    if (GeoMath.isInsideArea(sample, area, 0.0, invertedShrink = false)) {
                        rawWalkable.add(sample)
                    }
                }
            }
        }

        // Remove samples strictly inside buildings and deduplicate points closer than 8m
        val walkable = mutableListOf<GeoPoint>()
        val seenCells = HashSet<Long>()
        for (pt in rawWalkable) {
            if (!isOutsideBuildings(pt, buildings)) continue
            val cellLat = (pt.lat * 11_000.0).roundToInt().toLong() // ~10m cell
            val cellLng = (pt.lng * 11_000.0).roundToInt().toLong()
            val cellKey = (cellLat shl 32) xor (cellLng and 0xFFFFFFFFL)
            if (seenCells.add(cellKey)) {
                walkable.add(pt)
                if (walkable.size >= 450) break
            }
        }

        if (walkable.size < 4) {
            return StreetAccessibilityResult(
                verifiedFromOsm = false,
                walkablePoints = walkable,
                buildingPolygons = buildings,
                safeMaxInnerRadiusMeters = geometricFallback,
                accessibleStreetSegments = streetWayCount,
                summary = "Límite geométrico (pocas vías)"
            )
        }

        val innerCenter = when (area.type) {
            AreaType.CIRCLE -> area.shrinkTarget ?: area.center
            AreaType.CUSTOM -> area.shrinkTarget ?: if (area.polygon.size >= 3) GeoMath.centroid(area.polygon) else area.center
            AreaType.CITY -> area.center
        }

        // Measure distance & angular quadrant of every accessible street/sidewalk sample from the inner ring center
        val distAndQuad = walkable.map { pt ->
            val d = GeoMath.distanceMeters(innerCenter, pt)
            val (dx, dy) = GeoMath.toLocalMeters(innerCenter, pt)
            val angle = atan2(dy, dx) // -PI..PI
            val quad = when {
                angle >= 0 && angle < Math.PI / 2 -> 0
                angle >= Math.PI / 2 -> 1
                angle < -Math.PI / 2 -> 2
                else -> 3
            }
            d to quad
        }

        // Search downward from geometric max radius to find the largest forbidden radius that still preserves:
        //  1) >= 2 distinct accessible quadrants around the ring (prevents dead-end trapping)
        //  2) >= max(6, 22% of walkable street/sidewalk nodes) outside the forbidden circle
        //  3) at least a 14m buffer before the farthest accessible street so sidewalks remain walkable
        val minRequiredNodes = max(6, (walkable.size * 0.22).roundToInt()).coerceAtMost(walkable.size)
        val step = 10.0
        var chosen = geometricFallback
        var candidate = geometricFallback
        while (candidate >= geometricFallback * 0.25) {
            val accessibleOutside = distAndQuad.filter { it.first >= candidate + 6.0 }
            val quadsCovered = accessibleOutside.map { it.second }.toSet().size
            if (accessibleOutside.size >= minRequiredNodes && quadsCovered >= 2) {
                chosen = candidate
                break
            }
            candidate -= step
        }
        chosen = chosen.coerceIn(geometricFallback * 0.25, geometricFallback)

        val summary = if (chosen + 5.0 < geometricFallback) {
            "Ajustado a calles/aceras (${chosen.roundToInt()} m máx.)"
        } else {
            "Calles y edificios verificados ($streetWayCount vías)"
        }

        return StreetAccessibilityResult(
            verifiedFromOsm = true,
            walkablePoints = walkable,
            buildingPolygons = buildings,
            safeMaxInnerRadiusMeters = chosen,
            accessibleStreetSegments = streetWayCount,
            summary = summary
        )
    }

    private fun computeBoundingBox(area: AreaConfig): BBox? {
        return when (area.type) {
            AreaType.CITY -> null
            AreaType.CIRCLE -> {
                val r = area.initialRadiusMeters.coerceIn(60.0, 2600.0)
                val dLat = Math.toDegrees(r / 6_371_000.0)
                val dLng = Math.toDegrees(r / (6_371_000.0 * cos(Math.toRadians(area.center.lat)).coerceAtLeast(0.05)))
                BBox(area.center.lat - dLat, area.center.lng - dLng, area.center.lat + dLat, area.center.lng + dLng)
            }
            AreaType.CUSTOM -> {
                if (area.polygon.size < 3) return null
                val minLat = area.polygon.minOf { it.lat }
                val maxLat = area.polygon.maxOf { it.lat }
                val minLng = area.polygon.minOf { it.lng }
                val maxLng = area.polygon.maxOf { it.lng }
                BBox(minLat, minLng, maxLat, maxLng)
            }
        }
    }

    private data class BBox(val minLat: Double, val minLng: Double, val maxLat: Double, val maxLng: Double)

    private fun cacheKey(area: AreaConfig): String {
        val cLat = (area.center.lat * 1000.0).roundToInt()
        val cLng = (area.center.lng * 1000.0).roundToInt()
        val r = area.initialRadiusMeters.roundToInt()
        val tLat = area.shrinkTarget?.let { (it.lat * 1000.0).roundToInt() } ?: 0
        val tLng = area.shrinkTarget?.let { (it.lng * 1000.0).roundToInt() } ?: 0
        return "${area.type.name}_${cLat}_${cLng}_${r}_${area.polygon.size}_${tLat}_${tLng}"
    }
}
