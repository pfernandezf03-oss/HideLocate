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

    fun isInsideArea(point: GeoPoint, area: AreaConfig, rawShrinkProgress: Double): Boolean {
        return when (area.type) {
            AreaType.CITY -> true
            AreaType.CIRCLE -> {
                val radius = currentCircleRadiusMeters(area, rawShrinkProgress)
                distanceMeters(area.center, point) <= radius
            }
            AreaType.CUSTOM -> {
                val poly = currentPolygon(area, rawShrinkProgress)
                if (poly.size < 3) true else isInsidePolygon(point, poly)
            }
        }
    }

    fun distanceToAreaBoundaryMeters(point: GeoPoint, area: AreaConfig, rawShrinkProgress: Double): Double {
        return when (area.type) {
            AreaType.CITY -> distanceMeters(area.center, point)
            AreaType.CIRCLE -> {
                val radius = currentCircleRadiusMeters(area, rawShrinkProgress)
                max(0.0, distanceMeters(area.center, point) - radius)
            }
            AreaType.CUSTOM -> {
                val poly = currentPolygon(area, rawShrinkProgress)
                if (poly.size < 3 || isInsidePolygon(point, poly)) return 0.0
                val origin = centroid(poly)
                val p = toLocalMeters(origin, point)
                val local = poly.map { toLocalMeters(origin, it) }
                var best = Double.MAX_VALUE
                for (i in local.indices) {
                    val a = local[i]
                    val b = local[(i + 1) % local.size]
                    best = min(best, pointToSegmentDist(p.first, p.second, a.first, a.second, b.first, b.second))
                }
                best
            }
        }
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

    fun bearingCardinal(from: GeoPoint, to: GeoPoint): String {
        val dLng = Math.toRadians(to.lng - from.lng)
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        val deg = (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        val idx = ((deg + 22.5) / 45.0).toInt() % 8
        return dirs[idx]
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
