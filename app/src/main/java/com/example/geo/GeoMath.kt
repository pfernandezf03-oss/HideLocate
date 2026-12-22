package com.example.geo

import com.example.model.AreaConfig
import com.example.model.AreaType
import com.example.model.GeoPoint
import com.example.model.ShrinkMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val sinLat = sin(dLat / 2.0)
        val sinLng = sin(dLng / 2.0)
        val h = sinLat * sinLat +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sinLng * sinLng
        return 2.0 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
    }

    /** Returns local offset in meters (east = +x, north = +y) relative to origin. */
    fun toLocalMeters(origin: GeoPoint, point: GeoPoint): Pair<Double, Double> {
        val latRad = Math.toRadians(origin.lat)
        val dx = Math.toRadians(point.lng - origin.lng) * EARTH_RADIUS_M * cos(latRad)
        val dy = Math.toRadians(point.lat - origin.lat) * EARTH_RADIUS_M
        return dx to dy
    }

    /** Converts local meter offsets (east = +x, north = +y) back to GeoPoint. */
    fun fromLocalMeters(origin: GeoPoint, dx: Double, dy: Double): GeoPoint {
        val latRad = Math.toRadians(origin.lat)
        val dLat = Math.toDegrees(dy / EARTH_RADIUS_M)
        val dLng = Math.toDegrees(dx / (EARTH_RADIUS_M * cos(latRad).coerceAtLeast(0.01)))
        return GeoPoint(
            lat = (origin.lat + dLat).coerceIn(-85.0, 85.0),
            lng = ((origin.lng + dLng + 540.0) % 360.0) - 180.0
        )
    }

    fun centroid(points: List<GeoPoint>): GeoPoint {
        if (points.isEmpty()) return GeoPoint(40.4168, -3.7038)
        val avgLat = points.map { it.lat }.average()
        val avgLng = points.map { it.lng }.average()
        return GeoPoint(avgLat, avgLng)
    }

    fun effectiveShrinkProgress(area: AreaConfig, rawProgress: Double): Double {
        if (!area.shrinkEnabled || area.type == AreaType.CITY) return 0.0
        val clamped = rawProgress.coerceIn(0.0, 1.0)
        return when (area.shrinkMode) {
            ShrinkMode.CONTINUOUS -> clamped
            ShrinkMode.STEPPED -> {
                val steps = 6.0
                floor(clamped * steps) / steps
            }
        }
    }

    fun currentCircleRadiusMeters(area: AreaConfig, rawProgress: Double): Double {
        if (!area.shrinkEnabled) return area.initialRadiusMeters
        val p = effectiveShrinkProgress(area, rawProgress)
        val target = min(area.finalRadiusMeters, area.initialRadiusMeters)
        return area.initialRadiusMeters + (target - area.initialRadiusMeters) * p
    }

    fun currentPolygon(area: AreaConfig, rawProgress: Double): List<GeoPoint> {
        if (area.polygon.size < 3) return area.polygon
        if (!area.shrinkEnabled) return area.polygon
        val p = effectiveShrinkProgress(area, rawProgress)
        if (p <= 0.0) return area.polygon
        val target = area.shrinkTarget ?: centroid(area.polygon)
        val scale = 1.0 + (area.customFinalScale.coerceIn(0.15, 1.0) - 1.0) * p
        return area.polygon.map { v ->
            GeoPoint(
                lat = target.lat + (v.lat - target.lat) * scale,
                lng = target.lng + (v.lng - target.lng) * scale
            )
        }
    }

    fun finalPolygon(area: AreaConfig): List<GeoPoint> {
        if (area.polygon.size < 3 || !area.shrinkEnabled) return area.polygon
        val target = area.shrinkTarget ?: centroid(area.polygon)
        val scale = area.customFinalScale.coerceIn(0.15, 1.0)
        return area.polygon.map { v ->
            GeoPoint(
                lat = target.lat + (v.lat - target.lat) * scale,
                lng = target.lng + (v.lng - target.lng) * scale
            )
        }
    }

    /** Ray-casting point-in-polygon check in local meter coordinates. */
    fun isInsidePolygon(point: GeoPoint, polygon: List<GeoPoint>): Boolean {
        if (polygon.size < 3) return true
        val origin = centroid(polygon)
        val (px, py) = toLocalMeters(origin, point)
        val local = polygon.map { toLocalMeters(origin, it) }
        var inside = false
        var j = local.lastIndex
        for (i in local.indices) {
            val (xi, yi) = local[i]
            val (xj, yj) = local[j]
            val intersects = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-9) 1e-9 else it }) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    /** Returns the max radius of the forbidden expanding inner ring so an outer playable strip always remains. */
    fun invertedMaxInnerRadiusMeters(area: AreaConfig): Double {
        if (!area.shrinkEnabled || area.type == AreaType.CITY) return 0.0
        return when (area.type) {
            AreaType.CITY -> 0.0
            AreaType.CIRCLE -> {
                val stripWidth = (area.initialRadiusMeters * 0.25).coerceIn(22.0, 120.0)
                (area.initialRadiusMeters - stripWidth).coerceAtLeast(area.initialRadiusMeters * 0.45)
            }
            AreaType.CUSTOM -> {
                if (area.polygon.size < 3) {
                    val stripWidth = (area.initialRadiusMeters * 0.25).coerceIn(22.0, 120.0)
                    return (area.initialRadiusMeters - stripWidth).coerceAtLeast(area.initialRadiusMeters * 0.45)
                }
                val center = area.shrinkTarget ?: centroid(area.polygon)
                val minEdge = distanceToPolygonEdges(center, area.polygon)
                val stripWidth = (minEdge * 0.28).coerceIn(18.0, 85.0)
                (minEdge - stripWidth).coerceAtLeast(minEdge * 0.35)
            }
        }
    }

    /** Returns (center, currentRadiusMeters) of the expanding inner forbidden circle when inverted shrink is active. */
    fun invertedInnerCircle(
        area: AreaConfig,
        rawProgress: Double,
        maxInnerOverrideMeters: Double? = null
    ): Pair<GeoPoint, Double>? {
        if (!area.shrinkEnabled || area.type == AreaType.CITY) return null
        val center = when (area.type) {
            AreaType.CIRCLE -> area.shrinkTarget ?: area.center
            AreaType.CUSTOM -> area.shrinkTarget ?: if (area.polygon.size >= 3) centroid(area.polygon) else area.center
            AreaType.CITY -> return null
        }
        val p = effectiveShrinkProgress(area, rawProgress)
        val geomMax = invertedMaxInnerRadiusMeters(area)
        val effectiveMax = maxInnerOverrideMeters?.coerceIn(geomMax * 0.2, geomMax) ?: geomMax
        val radius = effectiveMax * p
        return center to radius
    }

    fun isInsideInnerForbiddenRing(
        point: GeoPoint,
        area: AreaConfig,
        rawShrinkProgress: Double,
        invertedShrink: Boolean,
        maxInnerOverrideMeters: Double? = null
    ): Boolean {
        if (!invertedShrink) return false
        val (center, innerRadius) = invertedInnerCircle(area, rawShrinkProgress, maxInnerOverrideMeters) ?: return false
        if (innerRadius <= 0.5) return false
        return distanceMeters(center, point) < innerRadius
    }

    fun isInsideArea(
        point: GeoPoint,
        area: AreaConfig,
        rawShrinkProgress: Double,
        invertedShrink: Boolean = false,
        maxInnerOverrideMeters: Double? = null
    ): Boolean {
        if (area.type == AreaType.CITY) return true
        val outerProgress = if (invertedShrink) 0.0 else rawShrinkProgress
        val insideOuter = when (area.type) {
            AreaType.CITY -> true
            AreaType.CIRCLE -> {
                val radius = currentCircleRadiusMeters(area, outerProgress)
                distanceMeters(area.center, point) <= radius
            }
            AreaType.CUSTOM -> {
                val poly = currentPolygon(area, outerProgress)
                if (poly.size < 3) true else isInsidePolygon(point, poly)
            }
        }
        if (!insideOuter) return false
        return !isInsideInnerForbiddenRing(point, area, rawShrinkProgress, invertedShrink, maxInnerOverrideMeters)
    }

    fun distanceToAreaBoundaryMeters(
        point: GeoPoint,
        area: AreaConfig,
        rawShrinkProgress: Double,
        invertedShrink: Boolean = false,
        maxInnerOverrideMeters: Double? = null
    ): Double {
        if (area.type == AreaType.CITY) return distanceMeters(area.center, point)
        val outerProgress = if (invertedShrink) 0.0 else rawShrinkProgress
        val outerDist = when (area.type) {
            AreaType.CITY -> distanceMeters(area.center, point)
            AreaType.CIRCLE -> {
                val radius = currentCircleRadiusMeters(area, outerProgress)
                max(0.0, distanceMeters(area.center, point) - radius)
            }
            AreaType.CUSTOM -> {
                val poly = currentPolygon(area, outerProgress)
                if (poly.size < 3 || isInsidePolygon(point, poly)) 0.0
                else distanceToPolygonEdges(point, poly)
            }
        }
        if (outerDist > 0.0) return outerDist
        if (invertedShrink) {
            val (center, innerRadius) = invertedInnerCircle(area, rawShrinkProgress, maxInnerOverrideMeters) ?: return 0.0
            if (innerRadius > 0.5) {
                val d = distanceMeters(center, point)
                if (d < innerRadius) return innerRadius - d
            }
        }
        return 0.0
    }

    private fun distanceToPolygonEdges(point: GeoPoint, poly: List<GeoPoint>): Double {
        if (poly.size < 2) return 0.0
        val origin = centroid(poly)
        val p = toLocalMeters(origin, point)
        val local = poly.map { toLocalMeters(origin, it) }
        var best = Double.MAX_VALUE
        for (i in local.indices) {
            val a = local[i]
            val b = local[(i + 1) % local.size]
            best = min(best, pointToSegmentDist(p.first, p.second, a.first, a.second, b.first, b.second))
        }
        return best
    }

    private fun pointToSegmentDist(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return hypot(px - projX, py - projY)
    }

    fun formatDistance(meters: Double): String {
        return if (meters >= 1000.0) {
            String.format("%.2f km", meters / 1000.0)
        } else {
            "${meters.toInt()} m"
        }
    }

    fun formatClock(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format("%02d:%02d", mins, secs)
        }
    }

    fun formatMinutes(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(0)
        val hours = safe / 60
        val mins = safe % 60
        return when {
            hours == 0 -> "$mins min"
            mins == 0 -> "$hours h"
            else -> "$hours h $mins min"
        }
    }

    fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        val dLng = Math.toRadians(to.lng - from.lng)
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun bearingCardinal(from: GeoPoint, to: GeoPoint): String {
        val deg = bearingDegrees(from, to)
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        val idx = ((deg + 22.5) / 45.0).toInt() % 8
        return dirs[idx]
    }

    /** Generates a random point inside the currently active safe zone (respecting normal or inverted ring shrink). */
    fun randomPointInsideArea(
        area: AreaConfig,
        rawShrinkProgress: Double,
        marginFactor: Double = 0.90,
        random: kotlin.random.Random = kotlin.random.Random,
        invertedShrink: Boolean = false
    ): GeoPoint {
        val outerProgress = if (invertedShrink) 0.0 else rawShrinkProgress
        val inner = if (invertedShrink) invertedInnerCircle(area, rawShrinkProgress) else null
        return when (area.type) {
            AreaType.CITY -> {
                val radius = area.initialRadiusMeters.coerceIn(100.0, 2000.0) * marginFactor
                val angle = random.nextDouble() * 2.0 * Math.PI
                val dist = sqrt(random.nextDouble()) * radius
                fromLocalMeters(area.center, cos(angle) * dist, sin(angle) * dist)
            }
            AreaType.CIRCLE -> {
                val outerR = (currentCircleRadiusMeters(area, outerProgress) * marginFactor).coerceAtLeast(8.0)
                val innerR = inner?.second ?: 0.0
                if (invertedShrink && inner != null && innerR > 0.5) {
                    val safeInner = (innerR + 6.0).coerceAtMost(outerR - 4.0).coerceAtLeast(0.0)
                    repeat(100) {
                        val angle = random.nextDouble() * 2.0 * Math.PI
                        val r = sqrt(random.nextDouble()) * outerR
                        val cand = fromLocalMeters(area.center, cos(angle) * r, sin(angle) * r)
                        if (distanceMeters(inner.first, cand) >= safeInner) return cand
                    }
                    val angle = random.nextDouble() * 2.0 * Math.PI
                    val ringR = ((safeInner + outerR) / 2.0).coerceIn(safeInner, outerR)
                    return fromLocalMeters(area.center, cos(angle) * ringR, sin(angle) * ringR)
                }
                val angle = random.nextDouble() * 2.0 * Math.PI
                val dist = sqrt(random.nextDouble()) * outerR
                fromLocalMeters(area.center, cos(angle) * dist, sin(angle) * dist)
            }
            AreaType.CUSTOM -> {
                val poly = currentPolygon(area, outerProgress)
                if (poly.size < 3) {
                    val radius = (area.initialRadiusMeters * marginFactor).coerceAtLeast(15.0)
                    val angle = random.nextDouble() * 2.0 * Math.PI
                    val dist = sqrt(random.nextDouble()) * radius
                    return fromLocalMeters(area.center, cos(angle) * dist, sin(angle) * dist)
                }
                val origin = centroid(poly)
                val local = poly.map { toLocalMeters(origin, it) }
                val minX = local.minOf { it.first }
                val maxX = local.maxOf { it.first }
                val minY = local.minOf { it.second }
                val maxY = local.maxOf { it.second }
                repeat(160) {
                    val px = minX + random.nextDouble() * (maxX - minX)
                    val py = minY + random.nextDouble() * (maxY - minY)
                    val candidate = fromLocalMeters(origin, px, py)
                    if (isInsidePolygon(candidate, poly) &&
                        !isInsideInnerForbiddenRing(candidate, area, rawShrinkProgress, invertedShrink)
                    ) {
                        return candidate
                    }
                }
                // Fallback toward polygon vertex near outer edge
                val safeVertex = poly.firstOrNull { !isInsideInnerForbiddenRing(it, area, rawShrinkProgress, invertedShrink) }
                safeVertex ?: origin
            }
        }
    }

    /** Approximate characteristic radius in meters of the active safe zone. */
    fun approximateActiveRadiusMeters(area: AreaConfig, rawShrinkProgress: Double): Double {
        return when (area.type) {
            AreaType.CITY -> area.initialRadiusMeters.coerceIn(100.0, 1500.0)
            AreaType.CIRCLE -> currentCircleRadiusMeters(area, rawShrinkProgress).coerceAtLeast(15.0)
            AreaType.CUSTOM -> {
                val poly = currentPolygon(area, rawShrinkProgress)
                if (poly.size < 3) return area.initialRadiusMeters.coerceAtLeast(20.0)
                val origin = centroid(poly)
                poly.map { hypot(toLocalMeters(origin, it).first, toLocalMeters(origin, it).second) }.average().coerceAtLeast(20.0)
            }
        }
    }

    /**
     * Generates [count] random decoy points inside the active safe zone while enforcing an
     * adaptive minimum separation between copies (and away from [excludePoint] when feasible)
     * so decoys never stack or overlap.
     */
    fun generateSeparatedDecoyPoints(
        area: AreaConfig,
        rawShrinkProgress: Double,
        count: Int = 10,
        excludePoint: GeoPoint? = null,
        random: kotlin.random.Random = kotlin.random.Random,
        invertedShrink: Boolean = false
    ): List<GeoPoint> {
        val outerProg = if (invertedShrink) 0.0 else rawShrinkProgress
        val zoneRadius = approximateActiveRadiusMeters(area, outerProg)
        val initialMinSep = (zoneRadius * 0.42).coerceIn(18.0, 120.0)
        val minSepFloors = listOf(initialMinSep, initialMinSep * 0.75, initialMinSep * 0.52, initialMinSep * 0.34, 8.0, 3.0)
        val chosen = mutableListOf<GeoPoint>()

        for (minSep in minSepFloors) {
            if (chosen.size >= count) break
            var attempts = 0
            while (chosen.size < count && attempts < 220) {
                attempts++
                val candidate = randomPointInsideArea(area, rawShrinkProgress, marginFactor = 0.92, random = random, invertedShrink = invertedShrink)
                val farFromOthers = chosen.all { distanceMeters(it, candidate) >= minSep }
                val farFromReal = excludePoint == null || distanceMeters(excludePoint, candidate) >= minSep * 0.65
                if (farFromOthers && farFromReal) {
                    chosen.add(candidate)
                }
            }
        }

        // Last-resort guarantee so exactly `count` points are always emitted
        while (chosen.size < count) {
            chosen.add(randomPointInsideArea(area, rawShrinkProgress, marginFactor = 0.94, random = random, invertedShrink = invertedShrink))
        }
        return chosen
    }

    /** Generates rare, widely spaced coin positions strictly inside the playable safe zone (or outer ring if inverted). */
    fun generateSpacedCoinPoint(
        area: AreaConfig,
        rawShrinkProgress: Double,
        invertedShrink: Boolean,
        existingCoins: List<GeoPoint>,
        minSpacingMeters: Double? = null,
        random: kotlin.random.Random = kotlin.random.Random
    ): GeoPoint {
        val outerProg = if (invertedShrink) 0.0 else rawShrinkProgress
        val radius = approximateActiveRadiusMeters(area, outerProg)
        val desiredSep = (minSpacingMeters ?: (radius * 0.38).coerceIn(40.0, 180.0))
        val sepFloors = listOf(desiredSep, desiredSep * 0.65, 22.0, 8.0)
        for (sep in sepFloors) {
            repeat(90) {
                val cand = randomPointInsideArea(area, rawShrinkProgress, marginFactor = 0.88, random = random, invertedShrink = invertedShrink)
                if (existingCoins.all { distanceMeters(it, cand) >= sep }) {
                    return cand
                }
            }
        }
        return randomPointInsideArea(area, rawShrinkProgress, marginFactor = 0.88, random = random, invertedShrink = invertedShrink)
    }

    /** Web Mercator pixel meters per pixel at a given latitude and zoom. */
    fun metersPerPixel(lat: Double, zoom: Int): Double {
        return 156543.03392 * cos(Math.toRadians(lat)) / (1 shl zoom.coerceIn(1, 20))
    }

    fun latLngToTileXY(lat: Double, lng: Double, zoom: Int): Pair<Double, Double> {
        val n = (1 shl zoom).toDouble()
        val x = (lng + 180.0) / 360.0 * n
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = (1.0 - ln(kotlin.math.tan(latRad) + 1.0 / cos(latRad)) / Math.PI) / 2.0 * n
        return x to y
    }

    fun tileXYToLatLng(tileX: Double, tileY: Double, zoom: Int): GeoPoint {
        val n = (1 shl zoom).toDouble()
        val lng = tileX / n * 360.0 - 180.0
        val latRad = atan2(kotlin.math.sinh(Math.PI * (1.0 - 2.0 * tileY / n)), 1.0)
        val lat = Math.toDegrees(latRad)
        return GeoPoint(lat.coerceIn(-85.0511, 85.0511), ((lng + 540.0) % 360.0) - 180.0)
    }
}
