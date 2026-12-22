package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geo.GeoMath
import com.example.geo.OsmTileCache
import com.example.geo.TileResult
import com.example.model.AreaConfig
import com.example.model.AreaType
import com.example.model.DecoyBurst
import com.example.model.GeoPoint
import com.example.model.MapCoin
import com.example.model.PlayerRole
import com.example.model.PlayerState
import com.example.ui.theme.AppPalette
import com.example.ui.theme.HideLocatePalette
import com.example.ui.theme.HunterCoral
import com.example.ui.theme.IceText
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MutedSlateText
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RadarGreen
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.SlateSurface
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MIN_MAP_ZOOM = 11f
private const val MAX_MAP_ZOOM = 19f
private const val MIN_TILE_ZOOM = 11
private const val MAX_TILE_ZOOM = 19

@Composable
fun TacticalMapRadar(
    area: AreaConfig,
    shrinkProgress: Double,
    players: List<PlayerState>,
    myPlayerId: String,
    myRole: PlayerRole,
    myLocation: GeoPoint?,
    revealActive: Boolean,
    isAdminOrLobby: Boolean,
    tileCache: OsmTileCache,
    modifier: Modifier = Modifier,
    initialZoom: Int = 16,
    showControls: Boolean = true,
    onMapTap: ((GeoPoint) -> Unit)? = null,
    showVertexNumbers: Boolean = false,
    hunterSeparationEnabled: Boolean = false,
    maxHunterSeparationMeters: Double = 50.0,
    stealthZoneActive: Boolean = false,
    stealthZoneCenter: GeoPoint? = null,
    stealthZoneRadiusMeters: Double = 35.0,
    decoyBursts: List<DecoyBurst> = emptyList(),
    invertedShrinkActive: Boolean = false,
    invertedMaxInnerOverrideMeters: Double? = null,
    coins: List<MapCoin> = emptyList(),
    radarBlackoutActive: Boolean = false,
    bottomOverlayPadding: Dp = 0.dp,
    topOverlayPadding: Dp = 0.dp
) {
    val palette = AppPalette.current
    val animatedShrink by animateFloatAsState(
        targetValue = shrinkProgress.toFloat().coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 480),
        label = "animated_shrink"
    )
    val smoothShrink = animatedShrink.toDouble()
    var zoomLevel by remember { mutableFloatStateOf(initialZoom.toFloat().coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)) }
    val tileZoom = zoomLevel.roundToInt().coerceIn(MIN_TILE_ZOOM, MAX_TILE_ZOOM)
    val tileScale = 2.0.pow((zoomLevel - tileZoom).toDouble())
    val tilePx = 256.0 * tileScale
    var viewCenter by remember(area.center.lat, area.center.lng) {
        mutableStateOf(area.center)
    }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    val coroutineScope = rememberCoroutineScope()
    var zoomAnimJob by remember { mutableStateOf<Job?>(null) }
    val currentZoomLevel by rememberUpdatedState(zoomLevel)
    val currentCenter by rememberUpdatedState(viewCenter)
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val currentCanvasSize by rememberUpdatedState(canvasSize)
    val loadedTiles = remember { mutableStateMapOf<String, TileResult>() }
    val textMeasurer = rememberTextMeasurer()
    val textLayoutCache = remember {
        object : LinkedHashMap<String, TextLayoutResult>(48, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextLayoutResult>?): Boolean {
                return size > 64
            }
        }
    }
    val dashEffectLong = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 10f)) }
    val dashEffectShort = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) }
    val dashEffectSubtle = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 10f)) }

    val nowMs = System.currentTimeMillis()
    val hasActiveInstantDecoy = remember(decoyBursts, nowMs / 1000L) {
        decoyBursts.any { it.showNow && it.activeUntilMs > nowMs }
    }
    // Only animate when radar reveal, stealth circle, active decoy pulse, coins, or meeting zone pulse is actively needed
    val shouldAnimatePulse = (revealActive && !radarBlackoutActive) ||
        stealthZoneActive ||
        hasActiveInstantDecoy ||
        coins.isNotEmpty() ||
        (area.meetingZoneEnabled && area.meetingPoint != null)
    val sweepAngle: Float
    val pulse: Float
    if (shouldAnimatePulse) {
        val infinite = rememberInfiniteTransition(label = "radar_sweep")
        sweepAngle = if (revealActive) {
            val anim by infinite.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
                label = "sweep_angle"
            )
            anim
        } else 0f
        val pulseAnim by infinite.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
            label = "pulse"
        )
        pulse = pulseAnim
    } else {
        sweepAngle = 0f
        pulse = 0.65f
    }

    // Preload visible topographic tiles concurrently in background (degrades gracefully to offline grid)
    val centerTile = remember(viewCenter, tileZoom) {
        GeoMath.latLngToTileXY(viewCenter.lat, viewCenter.lng, tileZoom)
    }
    val tileFetchKeyX = floor(centerTile.first * 2.0).toInt()
    val tileFetchKeyY = floor(centerTile.second * 2.0).toInt()
    LaunchedEffect(tileZoom, tileFetchKeyX, tileFetchKeyY, canvasSize) {
        if (canvasSize.width <= 1) return@LaunchedEffect
        val curTilePx = tilePx.toFloat().coerceAtLeast(64f)
        val halfW = canvasSize.width / 2f
        val halfH = canvasSize.height / 2f
        val minTx = floor(centerTile.first - halfW / curTilePx).toInt()
        val maxTx = ceil(centerTile.first + halfW / curTilePx).toInt()
        val minTy = floor(centerTile.second - halfH / curTilePx).toInt()
        val maxTy = ceil(centerTile.second + halfH / curTilePx).toInt()

        // Keep in-composable tile snapshot bounded for long 5h matches while keeping parent tiles warm
        if (loadedTiles.size > 112) {
            val keepKeys = buildSet {
                for (ty in (minTy - 1)..(maxTy + 1)) {
                    for (tx in (minTx - 1)..(maxTx + 1)) {
                        add("$tileZoom/$tx/$ty")
                        if (tileZoom > MIN_TILE_ZOOM) {
                            add("${tileZoom - 1}/${tx / 2}/${ty / 2}")
                        }
                    }
                }
            }
            val staleKeys = loadedTiles.keys.filter { it !in keepKeys }
            staleKeys.forEach { loadedTiles.remove(it) }
        }

        val missing = mutableListOf<Pair<Int, Int>>()
        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                val key = "$tileZoom/$tx/$ty"
                if (!loadedTiles.containsKey(key)) {
                    val cached = tileCache.getMemoryCached(tileZoom, tx, ty)
                    if (cached != null) {
                        loadedTiles[key] = cached
                    } else {
                        missing.add(tx to ty)
                    }
                }
            }
        }
        if (missing.isNotEmpty()) {
            coroutineScope {
                missing.forEach { (tx, ty) ->
                    val key = "$tileZoom/$tx/$ty"
                    launch {
                        val bmp = tileCache.loadTile(tileZoom, tx, ty)
                        if (bmp != null) loadedTiles[key] = bmp
                    }
                }
            }
        }
    }

    fun applyZoomAndPan(
        centroid: Offset,
        pan: Offset,
        zoomFactor: Float,
        size: IntSize = currentCanvasSize
    ) {
        val oldZoom = currentZoomLevel
        val oldTileZoom = oldZoom.roundToInt().coerceIn(MIN_TILE_ZOOM, MAX_TILE_ZOOM)
        val oldTilePx = 256.0 * 2.0.pow((oldZoom - oldTileZoom).toDouble())
        val cx = size.width / 2.0
        val cy = size.height / 2.0
        val oldCenterTile = GeoMath.latLngToTileXY(currentCenter.lat, currentCenter.lng, oldTileZoom)
        val anchorPt = GeoMath.tileXYToLatLng(
            oldCenterTile.first + (centroid.x - cx) / oldTilePx,
            oldCenterTile.second + (centroid.y - cy) / oldTilePx,
            oldTileZoom
        )

        val zoomDelta = if (zoomFactor > 0f && zoomFactor.isFinite()) {
            (ln(zoomFactor.toDouble()) / ln(2.0)).toFloat()
        } else 0f
        val newZoom = (oldZoom + zoomDelta).coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
        val newTileZoom = newZoom.roundToInt().coerceIn(MIN_TILE_ZOOM, MAX_TILE_ZOOM)
        val newTilePx = 256.0 * 2.0.pow((newZoom - newTileZoom).toDouble())
        val anchorNewTile = GeoMath.latLngToTileXY(anchorPt.lat, anchorPt.lng, newTileZoom)
        viewCenter = GeoMath.tileXYToLatLng(
            anchorNewTile.first - (centroid.x + pan.x - cx) / newTilePx,
            anchorNewTile.second - (centroid.y + pan.y - cy) / newTilePx,
            newTileZoom
        )
        zoomLevel = newZoom
    }

    fun animateZoomTo(targetZoom: Float, anchor: Offset? = null) {
        val size = currentCanvasSize
        if (size.width <= 1 || size.height <= 1) {
            zoomLevel = targetZoom.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
            return
        }
        zoomAnimJob?.cancel()
        val clampedTarget = targetZoom.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
        val startZoom = currentZoomLevel
        val startCenter = currentCenter
        val cx = size.width / 2.0
        val cy = size.height / 2.0
        val anchorPx = anchor ?: Offset(cx.toFloat(), cy.toFloat())
        val startTileZoom = startZoom.roundToInt().coerceIn(MIN_TILE_ZOOM, MAX_TILE_ZOOM)
        val startTilePx = 256.0 * 2.0.pow((startZoom - startTileZoom).toDouble())
        val startCenterTile = GeoMath.latLngToTileXY(startCenter.lat, startCenter.lng, startTileZoom)
        val anchorPt = GeoMath.tileXYToLatLng(
            startCenterTile.first + (anchorPx.x - cx) / startTilePx,
            startCenterTile.second + (anchorPx.y - cy) / startTilePx,
            startTileZoom
        )
        zoomAnimJob = coroutineScope.launch {
            animate(
                initialValue = startZoom,
                targetValue = clampedTarget,
                animationSpec = tween(durationMillis = 220)
            ) { value, _ ->
                val z = value.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
                val tz = z.roundToInt().coerceIn(MIN_TILE_ZOOM, MAX_TILE_ZOOM)
                val tPx = 256.0 * 2.0.pow((z - tz).toDouble())
                val anchorTile = GeoMath.latLngToTileXY(anchorPt.lat, anchorPt.lng, tz)
                viewCenter = GeoMath.tileXYToLatLng(
                    anchorTile.first - (anchorPx.x - cx) / tPx,
                    anchorTile.second - (anchorPx.y - cy) / tPx,
                    tz
                )
                zoomLevel = z
            }
        }
    }

    fun project(pt: GeoPoint): Offset {
        val (tx, ty) = GeoMath.latLngToTileXY(pt.lat, pt.lng, tileZoom)
        val cx = canvasSize.width / 2f
        val cy = canvasSize.height / 2f
        val dx = ((tx - centerTile.first) * tilePx).toFloat()
        val dy = ((ty - centerTile.second) * tilePx).toFloat()
        return Offset(cx + dx, cy + dy)
    }

    fun unprojectAtCurrentState(offset: Offset): GeoPoint {
        val z = currentZoomLevel
        val tz = z.roundToInt().coerceIn(MIN_TILE_ZOOM, MAX_TILE_ZOOM)
        val tPx = 256.0 * 2.0.pow((z - tz).toDouble())
        val size = currentCanvasSize
        val cTile = GeoMath.latLngToTileXY(currentCenter.lat, currentCenter.lng, tz)
        val tx = cTile.first + (offset.x - size.width / 2.0) / tPx
        val ty = cTile.second + (offset.y - size.height / 2.0) / tPx
        return GeoMath.tileXYToLatLng(tx, ty, tz)
    }

    Box(
        modifier = modifier
            .background(palette.bg)
            .onSizeChanged { canvasSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = if (onMapTap == null) {
                            { offset ->
                                val nextZoom = (floor(currentZoomLevel) + 1f).coerceAtMost(MAX_MAP_ZOOM)
                                animateZoomTo(nextZoom, anchor = offset)
                            }
                        } else null,
                        onTap = { offset ->
                            currentOnMapTap?.invoke(unprojectAtCurrentState(offset))
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures(panZoomLock = false) { centroid, pan, zoomFactor, _ ->
                        if (zoomFactor != 1f || pan != Offset.Zero) {
                            zoomAnimJob?.cancel()
                            applyZoomAndPan(centroid = centroid, pan = pan, zoomFactor = zoomFactor)
                        }
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f

            // 1. Offline adaptive backdrop
            drawRect(color = palette.bg)

            // 2. Topographic relief map tiles (OpenTopoMap with OSM fallback) scaled smoothly during pinch zoom
            var drewAnyTile = false
            val curTilePx = tilePx
            val minTx = floor(centerTile.first - cx / curTilePx).toInt()
            val maxTx = ceil(centerTile.first + cx / curTilePx).toInt()
            val minTy = floor(centerTile.second - cy / curTilePx).toInt()
            val maxTy = ceil(centerTile.second + cy / curTilePx).toInt()
            val tileAlpha = if (palette.isDark) 0.76f else 0.96f
            for (ty in minTy..maxTy) {
                for (tx in minTx..maxTx) {
                    val left = floor(cx + (tx - centerTile.first) * curTilePx).toInt()
                    val top = floor(cy + (ty - centerTile.second) * curTilePx).toInt()
                    val right = ceil(cx + (tx + 1 - centerTile.first) * curTilePx).toInt()
                    val bottom = ceil(cy + (ty + 1 - centerTile.second) * curTilePx).toInt()
                    val dstW = (right - left).coerceAtLeast(1)
                    val dstH = (bottom - top).coerceAtLeast(1)
                    val tileRes = loadedTiles["$tileZoom/$tx/$ty"]
                    if (tileRes != null) {
                        drewAnyTile = true
                        drawImage(
                            image = tileRes.imageBitmap,
                            dstOffset = IntOffset(left, top),
                            dstSize = IntSize(dstW, dstH),
                            alpha = tileAlpha
                        )
                    } else if (tileZoom > MIN_TILE_ZOOM && tx >= 0 && ty >= 0) {
                        val parentRes = loadedTiles["${tileZoom - 1}/${tx / 2}/${ty / 2}"]
                        if (parentRes != null) {
                            drewAnyTile = true
                            val srcW = (parentRes.imageBitmap.width / 2).coerceAtLeast(1)
                            val srcH = (parentRes.imageBitmap.height / 2).coerceAtLeast(1)
                            val srcX = (tx % 2) * srcW
                            val srcY = (ty % 2) * srcH
                            drawImage(
                                image = parentRes.imageBitmap,
                                srcOffset = IntOffset(srcX, srcY),
                                srcSize = IntSize(srcW, srcH),
                                dstOffset = IntOffset(left, top),
                                dstSize = IntSize(dstW, dstH),
                                alpha = tileAlpha
                            )
                        }
                    }
                }
            }

            // Subtle vignette so contour lines and overlays stay sharp in both Light and Dark themes
            drawRect(
                color = if (drewAnyTile) {
                    if (palette.isDark) Color(0x400B1218) else Color(0x14FFFFFF)
                } else palette.bg
            )

            // 3. Tactical radar rings & topographic contour grid
            drawTacticalGrid(w, h, drewAnyTile, palette)

            // 4. Area overlays (CITY, CIRCLE, CUSTOM polygon)
            val mpp = (GeoMath.metersPerPixel(viewCenter.lat, tileZoom) / tileScale).toFloat().coerceAtLeast(0.05f)
            when (area.type) {
                AreaType.CITY -> {
                    val centerPx = project(area.center)
                    drawCircle(
                        color = SkyCyan.copy(alpha = 0.08f),
                        radius = (500f / mpp).coerceIn(40f, 380f),
                        center = centerPx
                    )
                    drawCircle(
                        color = SkyCyan.copy(alpha = 0.45f),
                        radius = (500f / mpp).coerceIn(40f, 380f),
                        center = centerPx,
                        style = Stroke(width = 2.dp.toPx(), pathEffect = dashEffectLong)
                    )
                }

                AreaType.CIRCLE -> {
                    val centerPx = project(area.center)
                    val initialR = (area.initialRadiusMeters / mpp).toFloat()
                    if (invertedShrinkActive && area.shrinkEnabled) {
                        // Fixed outer boundary; inner forbidden circle expands from center toward edges
                        drawCircle(
                            color = RadarGreen.copy(alpha = 0.08f),
                            radius = initialR,
                            center = centerPx
                        )
                        drawCircle(
                            color = RadarGreen,
                            radius = initialR,
                            center = centerPx,
                            style = Stroke(width = 2.6.dp.toPx())
                        )
                        val geomMaxInner = GeoMath.invertedMaxInnerRadiusMeters(area)
                        val effectiveMaxInner = invertedMaxInnerOverrideMeters?.coerceIn(geomMaxInner * 0.2, geomMaxInner) ?: geomMaxInner
                        val maxInnerR = (effectiveMaxInner / mpp).toFloat()
                        drawCircle(
                            color = SignalAmber.copy(alpha = 0.75f),
                            radius = maxInnerR,
                            center = centerPx,
                            style = Stroke(width = 1.8.dp.toPx(), pathEffect = dashEffectLong)
                        )
                        val inner = GeoMath.invertedInnerCircle(area, smoothShrink, invertedMaxInnerOverrideMeters)
                        if (inner != null && inner.second > 0.5) {
                            val ip = project(inner.first)
                            val ir = (inner.second / mpp).toFloat()
                            drawCircle(
                                color = HunterCoral.copy(alpha = 0.24f),
                                radius = ir,
                                center = ip
                            )
                            drawCircle(
                                color = HunterCoral,
                                radius = ir,
                                center = ip,
                                style = Stroke(width = 2.6.dp.toPx())
                            )
                            val zLabel = textLayoutCache.getOrPut("zona_prohibida") {
                                textMeasurer.measure(
                                    text = "ZONA PROHIBIDA",
                                    style = TextStyle(
                                        color = HunterCoral,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 9.sp
                                    )
                                )
                            }
                            drawRoundRect(
                                color = ObsidianBg.copy(alpha = 0.88f),
                                topLeft = Offset(ip.x - zLabel.size.width / 2f - 6f, ip.y - zLabel.size.height / 2f - 3f),
                                size = androidx.compose.ui.geometry.Size(zLabel.size.width + 12f, zLabel.size.height + 6f),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
                            )
                            drawText(
                                zLabel,
                                topLeft = Offset(ip.x - zLabel.size.width / 2f, ip.y - zLabel.size.height / 2f)
                            )
                        }
                    } else {
                        val currentR = (GeoMath.currentCircleRadiusMeters(area, smoothShrink) / mpp).toFloat()
                        val finalR = (area.finalRadiusMeters.coerceAtMost(area.initialRadiusMeters) / mpp).toFloat()

                        // Outer initial boundary reference
                        if (area.shrinkEnabled && shrinkProgress > 0.01) {
                            drawCircle(
                                color = MutedSlateText.copy(alpha = 0.35f),
                                radius = initialR,
                                center = centerPx,
                                style = Stroke(width = 1.5.dp.toPx(), pathEffect = dashEffectSubtle)
                            )
                        }
                        // Current safe zone
                        drawCircle(
                            color = RadarGreen.copy(alpha = 0.11f),
                            radius = currentR,
                            center = centerPx
                        )
                        drawCircle(
                            color = RadarGreen,
                            radius = currentR,
                            center = centerPx,
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                        // Final shrink target ring
                        if (area.shrinkEnabled) {
                            drawCircle(
                                color = SignalAmber.copy(alpha = 0.85f),
                                radius = finalR,
                                center = centerPx,
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    pathEffect = dashEffectLong
                                )
                            )
                        }
                    }
                }

                AreaType.CUSTOM -> {
                    val basePoly = area.polygon
                    val curPoly = if (invertedShrinkActive) basePoly else GeoMath.currentPolygon(area, smoothShrink)
                    val finPoly = GeoMath.finalPolygon(area)

                    if (!invertedShrinkActive && basePoly.size >= 3 && area.shrinkEnabled && shrinkProgress > 0.01) {
                        drawPolygon(
                            points = basePoly.map { project(it) },
                            fill = Color.Transparent,
                            stroke = MutedSlateText.copy(alpha = 0.35f),
                            strokeWidth = 1.5.dp.toPx(),
                            dashed = true
                        )
                    }
                    if (curPoly.size >= 3) {
                        drawPolygon(
                            points = curPoly.map { project(it) },
                            fill = RadarGreen.copy(alpha = if (invertedShrinkActive) 0.08f else 0.14f),
                            stroke = RadarGreen,
                            strokeWidth = 2.5.dp.toPx(),
                            dashed = false
                        )
                    } else if (curPoly.size == 2) {
                        drawLine(
                            color = RadarGreen,
                            start = project(curPoly[0]),
                            end = project(curPoly[1]),
                            strokeWidth = 2.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                    if (invertedShrinkActive && area.shrinkEnabled && basePoly.size >= 3) {
                        val inner = GeoMath.invertedInnerCircle(area, smoothShrink, invertedMaxInnerOverrideMeters)
                        val geomMaxInner = GeoMath.invertedMaxInnerRadiusMeters(area)
                        val effectiveMaxInner = invertedMaxInnerOverrideMeters?.coerceIn(geomMaxInner * 0.2, geomMaxInner) ?: geomMaxInner
                        val maxInnerR = (effectiveMaxInner / mpp).toFloat()
                        val anchorPx = project(inner?.first ?: area.shrinkTarget ?: GeoMath.centroid(basePoly))
                        drawCircle(
                            color = SignalAmber.copy(alpha = 0.75f),
                            radius = maxInnerR,
                            center = anchorPx,
                            style = Stroke(width = 1.8.dp.toPx(), pathEffect = dashEffectLong)
                        )
                        if (inner != null && inner.second > 0.5) {
                            val ir = (inner.second / mpp).toFloat()
                            drawCircle(
                                color = HunterCoral.copy(alpha = 0.24f),
                                radius = ir,
                                center = anchorPx
                            )
                            drawCircle(
                                color = HunterCoral,
                                radius = ir,
                                center = anchorPx,
                                style = Stroke(width = 2.6.dp.toPx())
                            )
                            val zLabel = textLayoutCache.getOrPut("zona_prohibida") {
                                textMeasurer.measure(
                                    text = "ZONA PROHIBIDA",
                                    style = TextStyle(
                                        color = HunterCoral,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 9.sp
                                    )
                                )
                            }
                            drawRoundRect(
                                color = ObsidianBg.copy(alpha = 0.88f),
                                topLeft = Offset(anchorPx.x - zLabel.size.width / 2f - 6f, anchorPx.y - zLabel.size.height / 2f - 3f),
                                size = androidx.compose.ui.geometry.Size(zLabel.size.width + 12f, zLabel.size.height + 6f),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
                            )
                            drawText(
                                zLabel,
                                topLeft = Offset(anchorPx.x - zLabel.size.width / 2f, anchorPx.y - zLabel.size.height / 2f)
                            )
                        }
                    } else if (area.shrinkEnabled && finPoly.size >= 3) {
                        drawPolygon(
                            points = finPoly.map { project(it) },
                            fill = Color.Transparent,
                            stroke = SignalAmber.copy(alpha = 0.9f),
                            strokeWidth = 2.dp.toPx(),
                            dashed = true
                        )
                    }
                    // Shrink target marker if admin placed one
                    area.shrinkTarget?.let { tgt ->
                        val p = project(tgt)
                        drawCircle(color = SignalAmber.copy(alpha = 0.25f), radius = 14.dp.toPx(), center = p)
                        drawCircle(color = SignalAmber, radius = 6.dp.toPx(), center = p)
                        drawCircle(color = ObsidianBg, radius = 2.5.dp.toPx(), center = p)
                    }
                    // Editable vertex handles
                    if (showVertexNumbers) {
                        basePoly.forEachIndexed { idx, vertex ->
                            val vp = project(vertex)
                            drawCircle(color = ObsidianBg, radius = 11.dp.toPx(), center = vp)
                            drawCircle(color = RadarGreen, radius = 9.dp.toPx(), center = vp)
                            val labelKey = "v_${idx + 1}"
                            val label = textLayoutCache.getOrPut(labelKey) {
                                textMeasurer.measure(
                                    text = "${idx + 1}",
                                    style = TextStyle(
                                        color = ObsidianBg,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                            drawText(
                                textLayoutResult = label,
                                topLeft = Offset(vp.x - label.size.width / 2f, vp.y - label.size.height / 2f)
                            )
                        }
                    }
                }
            }

            // 4.5 Meeting Zone ("Zona de reunión") marker
            if (area.meetingZoneEnabled && area.meetingPoint != null) {
                val mp = project(area.meetingPoint)
                val mr = (area.meetingRadiusMeters / mpp).toFloat().coerceAtLeast(14.dp.toPx())
                drawCircle(
                    color = SkyCyan.copy(alpha = 0.14f + 0.08f * pulse),
                    radius = mr,
                    center = mp
                )
                drawCircle(
                    color = SkyCyan,
                    radius = mr,
                    center = mp,
                    style = Stroke(width = 2.2.dp.toPx(), pathEffect = dashEffectShort)
                )
                drawCircle(color = ObsidianBg, radius = 9.dp.toPx(), center = mp)
                drawCircle(color = SkyCyan, radius = 5.5.dp.toPx(), center = mp)
                val meetingText = area.meetingLabel.ifBlank { "REUNIÓN" }.uppercase().take(18)
                val mLabel = textLayoutCache.getOrPut("m_$meetingText") {
                    textMeasurer.measure(
                        text = meetingText,
                        style = TextStyle(
                            color = SkyCyan,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp
                        )
                    )
                }
                val lw = mLabel.size.width + 12f
                val lh = mLabel.size.height + 6f
                drawRoundRect(
                    color = ObsidianBg.copy(alpha = 0.9f),
                    topLeft = Offset(mp.x - lw / 2f, mp.y - mr - lh - 4f),
                    size = androidx.compose.ui.geometry.Size(lw, lh),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                )
                drawText(
                    mLabel,
                    topLeft = Offset(mp.x - mLabel.size.width / 2f, mp.y - mr - lh - 1f)
                )
            }

            // 4.6 Stealth Circle ("Círculo de Sigilo" - active only in 1-of-3 matches during 1 random radar)
            if (stealthZoneActive && stealthZoneCenter != null) {
                val stealthColor = Color(0xFF9C7CFF)
                val sp = project(stealthZoneCenter)
                val sr = (stealthZoneRadiusMeters / mpp).toFloat().coerceAtLeast(18.dp.toPx())
                drawCircle(
                    color = stealthColor.copy(alpha = 0.16f + 0.10f * pulse),
                    radius = sr,
                    center = sp
                )
                drawCircle(
                    color = stealthColor.copy(alpha = 0.55f + 0.35f * pulse),
                    radius = sr,
                    center = sp,
                    style = Stroke(width = 2.6.dp.toPx(), pathEffect = dashEffectShort)
                )
                drawCircle(
                    color = stealthColor.copy(alpha = 0.35f),
                    radius = sr * 0.72f,
                    center = sp,
                    style = Stroke(width = 1.2.dp.toPx(), pathEffect = dashEffectSubtle)
                )
                val sLabel = textLayoutCache.getOrPut("stealth_sigilo") {
                    textMeasurer.measure(
                        text = "SIGILO",
                        style = TextStyle(
                            color = stealthColor,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp
                        )
                    )
                }
                val sw = sLabel.size.width + 14f
                val sh = sLabel.size.height + 6f
                drawRoundRect(
                    color = ObsidianBg.copy(alpha = 0.92f),
                    topLeft = Offset(sp.x - sw / 2f, sp.y - sr - sh - 4f),
                    size = androidx.compose.ui.geometry.Size(sw, sh),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                )
                drawText(
                    sLabel,
                    topLeft = Offset(sp.x - sLabel.size.width / 2f, sp.y - sr - sh - 1f)
                )
            }

            // 4.7 Map coins (rare golden tactical coins visible to everyone in the room)
            if (coins.isNotEmpty()) {
                val coinGold = Color(0xFFFFCA28)
                val coinRim = Color(0xFFFFF59D)
                coins.forEach { coin ->
                    val cp = project(coin.location)
                    drawCircle(
                        color = coinGold.copy(alpha = 0.16f + 0.14f * pulse),
                        radius = 18.dp.toPx() * (0.8f + 0.25f * pulse),
                        center = cp
                    )
                    drawCircle(
                        color = ObsidianBg,
                        radius = 10.5.dp.toPx(),
                        center = cp
                    )
                    drawCircle(
                        color = coinGold,
                        radius = 8.5.dp.toPx(),
                        center = cp
                    )
                    drawCircle(
                        color = coinRim,
                        radius = 6.dp.toPx(),
                        center = cp,
                        style = Stroke(width = 1.4.dp.toPx())
                    )
                    val cLabel = textLayoutCache.getOrPut("coin_lbl_${coin.value}") {
                        textMeasurer.measure(
                            text = if (coin.value > 1) "${coin.value}" else "¢",
                            style = TextStyle(
                                color = Color(0xFF2B1E00),
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Black,
                                fontSize = 9.sp
                            )
                        )
                    }
                    drawText(
                        cLabel,
                        topLeft = Offset(cp.x - cLabel.size.width / 2f, cp.y - cLabel.size.height / 2f)
                    )
                }
            }

            // 5. Animated radar sweep during 30s reveal window!
            if (revealActive && !radarBlackoutActive) {
                val sweepRadius = minOf(w, h) * 0.62f
                val originPx = project(myLocation ?: area.center)
                rotate(degrees = sweepAngle, pivot = originPx) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.82f to Color.Transparent,
                            0.97f to HunterCoral.copy(alpha = 0.35f),
                            1.0f to HunterCoral.copy(alpha = 0.85f),
                            center = originPx
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = true,
                        topLeft = Offset(originPx.x - sweepRadius, originPx.y - sweepRadius),
                        size = androidx.compose.ui.geometry.Size(sweepRadius * 2, sweepRadius * 2)
                    )
                }
            }

            // 5.5 Hunter separation tether lines (when enabled & visible to hunters or lobby)
            if (hunterSeparationEnabled && (myRole == PlayerRole.HUNTER || isAdminOrLobby)) {
                val locatedHunters = players.filter { it.role == PlayerRole.HUNTER && (it.location != null || it.id == myPlayerId) }
                for (i in locatedHunters.indices) {
                    val a = locatedHunters[i]
                    val aPt = if (a.id == myPlayerId) myLocation ?: a.location else a.location
                    if (aPt == null) continue
                    for (j in i + 1 until locatedHunters.size) {
                        val b = locatedHunters[j]
                        val bPt = if (b.id == myPlayerId) myLocation ?: b.location else b.location
                        if (bPt == null) continue
                        val dist = GeoMath.distanceMeters(aPt, bPt)
                        val exceeded = dist > maxHunterSeparationMeters
                        val pA = project(aPt)
                        val pB = project(bPt)
                        drawLine(
                            color = if (exceeded) HunterCoral else SkyCyan.copy(alpha = 0.75f),
                            start = pA,
                            end = pB,
                            strokeWidth = if (exceeded) 3.dp.toPx() else 2.dp.toPx(),
                            pathEffect = dashEffectShort
                        )
                        val mid = Offset((pA.x + pB.x) / 2f, (pA.y + pB.y) / 2f)
                        val distText = GeoMath.formatDistance(dist)
                        val label = textLayoutCache.getOrPut("d_${distText}_$exceeded") {
                            textMeasurer.measure(
                                text = distText,
                                style = TextStyle(
                                    color = if (exceeded) HunterCoral else SkyCyan,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                )
                            )
                        }
                        drawRoundRect(
                            color = ObsidianBg.copy(alpha = 0.85f),
                            topLeft = Offset(mid.x - label.size.width / 2f - 5f, mid.y - label.size.height / 2f - 2f),
                            size = androidx.compose.ui.geometry.Size(label.size.width + 10f, label.size.height + 4f),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
                        )
                        drawText(
                            label,
                            topLeft = Offset(mid.x - label.size.width / 2f, mid.y - label.size.height / 2f)
                        )
                    }
                }
            }

            // 6. Player & Multi-Clone GPS markers
            val viewerIsHunterInLiveMatch = myRole == PlayerRole.HUNTER && !isAdminOrLobby
            val activeDecoyList = decoyBursts.filter { burst ->
                (revealActive && burst.armed) || (burst.showNow && burst.activeUntilMs > nowMs)
            }

            // Collect hider-like entries for hunters so real hiders and clones share identical style & scrambled draw order
            if (viewerIsHunterInLiveMatch) {
                val nonHiderPlayers = players.filter { it.role != PlayerRole.HIDER || it.id == myPlayerId || it.found }
                nonHiderPlayers.forEach { player ->
                    val isSelf = player.id == myPlayerId
                    val pt = if (isSelf) myLocation ?: player.location else player.location
                    if (pt == null || player.locationHidden) return@forEach

                    val px = project(pt)
                    val markerColor = when {
                        player.found -> MutedSlateText
                        isSelf -> SkyCyan
                        player.role == PlayerRole.HUNTER -> HunterCoral
                        else -> RadarGreen
                    }
                    val accPx = (player.accuracyMeters / mpp).coerceIn(10f, 38f)
                    drawCircle(color = markerColor.copy(alpha = 0.14f), radius = accPx, center = px)
                    drawCircle(color = ObsidianBg, radius = 9.dp.toPx(), center = px)
                    drawCircle(color = markerColor, radius = 6.5.dp.toPx(), center = px)

                    val tagText = if (isSelf) "${player.name} (tú)" else player.name
                    val measured = textLayoutCache.getOrPut("p_$tagText") {
                        textMeasurer.measure(
                            text = tagText,
                            style = TextStyle(
                                color = IceText,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.sp
                            )
                        )
                    }
                    val tagW = measured.size.width + 12f
                    val tagH = measured.size.height + 6f
                    drawRoundRect(
                        color = SlateSurface.copy(alpha = 0.88f),
                        topLeft = Offset(px.x - tagW / 2f, px.y - 28.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(tagW, tagH),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                    )
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(px.x - measured.size.width / 2f, px.y - 28.dp.toPx() + 3f)
                    )
                }

                // Active real hiders (unless shielded by active Stealth Circle) + all active decoy clones
                val hiderDots = mutableListOf<Triple<GeoPoint, String, Float>>()
                players.forEach { player ->
                    if (player.role != PlayerRole.HIDER || player.id == myPlayerId || player.found) return@forEach
                    val pt = player.location ?: return@forEach
                    val shieldedByStealth = stealthZoneActive && player.inStealthZone
                    if (!revealActive || player.locationHidden || shieldedByStealth) return@forEach
                    hiderDots.add(Triple(pt, player.name, player.accuracyMeters))
                }
                activeDecoyList.forEach { burst ->
                    val burstNowVisible = revealActive || (burst.showNow && burst.activeUntilMs > nowMs)
                    if (!burstNowVisible) return@forEach
                    burst.points.forEach { decoyPt ->
                        hiderDots.add(Triple(decoyPt, burst.ownerName, 10f))
                    }
                }
                // Sort deterministically by rounded coordinate hash so draw order never leaks which dot is real
                hiderDots.sortBy { (pt, _, _) ->
                    val a = (pt.lat * 10000.0).roundToInt()
                    val b = (pt.lng * 10000.0).roundToInt()
                    (a * 73856093) xor (b * 19349663)
                }
                hiderDots.forEach { (pt, name, accuracyMeters) ->
                    val px = project(pt)
                    val accPx = (accuracyMeters / mpp).coerceIn(10f, 38f)
                    drawCircle(
                        color = RadarGreen.copy(alpha = 0.25f * pulse),
                        radius = accPx,
                        center = px
                    )
                    drawCircle(
                        color = HunterCoral.copy(alpha = pulse),
                        radius = 16.dp.toPx() * (0.7f + 0.5f * pulse),
                        center = px,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(color = ObsidianBg, radius = 9.dp.toPx(), center = px)
                    drawCircle(color = RadarGreen, radius = 6.5.dp.toPx(), center = px)

                    val measured = textLayoutCache.getOrPut("p_$name") {
                        textMeasurer.measure(
                            text = name,
                            style = TextStyle(
                                color = IceText,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.sp
                            )
                        )
                    }
                    val tagW = measured.size.width + 12f
                    val tagH = measured.size.height + 6f
                    drawRoundRect(
                        color = SlateSurface.copy(alpha = 0.88f),
                        topLeft = Offset(px.x - tagW / 2f, px.y - 28.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(tagW, tagH),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                    )
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(px.x - measured.size.width / 2f, px.y - 28.dp.toPx() + 3f)
                    )
                }
            } else {
                // Hiders / lobby / finished view: show decoys distinctly as dashed translucent clone markers
                decoyBursts.forEach { burst ->
                    val showForAlly = burst.armed || (burst.showNow && burst.activeUntilMs > nowMs)
                    if (!showForAlly) return@forEach
                    burst.points.forEach { decoyPt ->
                        val px = project(decoyPt)
                        drawCircle(
                            color = RadarGreen.copy(alpha = 0.14f),
                            radius = 12.dp.toPx(),
                            center = px
                        )
                        drawCircle(
                            color = RadarGreen.copy(alpha = 0.72f),
                            radius = 9.dp.toPx(),
                            center = px,
                            style = Stroke(width = 1.6.dp.toPx(), pathEffect = dashEffectSubtle)
                        )
                        drawCircle(color = RadarGreen.copy(alpha = 0.48f), radius = 4.dp.toPx(), center = px)
                        val cloneLabel = textLayoutCache.getOrPut("clone_tag") {
                            textMeasurer.measure(
                                text = "Clon",
                                style = TextStyle(
                                    color = RadarGreen.copy(alpha = 0.9f),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 8.sp
                                )
                            )
                        }
                        drawText(
                            cloneLabel,
                            topLeft = Offset(px.x - cloneLabel.size.width / 2f, px.y - 21.dp.toPx())
                        )
                    }
                }

                players.forEach { player ->
                    val isSelf = player.id == myPlayerId
                    val pt = if (isSelf) myLocation ?: player.location else player.location
                    if (pt == null) return@forEach

                    val canSee = isSelf ||
                        isAdminOrLobby ||
                        player.role == PlayerRole.HUNTER ||
                        player.found ||
                        revealActive ||
                        myRole == PlayerRole.HIDER

                    if (!canSee || player.locationHidden) return@forEach

                    val px = project(pt)
                    val markerColor = when {
                        player.found -> MutedSlateText
                        isSelf -> SkyCyan
                        player.role == PlayerRole.HUNTER -> HunterCoral
                        else -> RadarGreen
                    }

                    // Accuracy halo
                    val accPx = (player.accuracyMeters / mpp).coerceIn(10f, 38f)
                    drawCircle(
                        color = markerColor.copy(alpha = if (revealActive && player.role == PlayerRole.HIDER && !player.found) 0.25f * pulse else 0.14f),
                        radius = accPx,
                        center = px
                    )
                    if (revealActive && player.role == PlayerRole.HIDER && !player.found) {
                        val ringColor = if (stealthZoneActive && player.inStealthZone) Color(0xFF9C7CFF) else HunterCoral
                        drawCircle(
                            color = ringColor.copy(alpha = pulse),
                            radius = 16.dp.toPx() * (0.7f + 0.5f * pulse),
                            center = px,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                    drawCircle(color = ObsidianBg, radius = 9.dp.toPx(), center = px)
                    drawCircle(color = markerColor, radius = 6.5.dp.toPx(), center = px)

                    // Player name tag (cached layout for smooth 60fps)
                    val tagText = if (isSelf) "${player.name} (tú)" else player.name
                    val themeKey = if (palette.isDark) "d" else "l"
                    val measured = textLayoutCache.getOrPut("p_${themeKey}_$tagText") {
                        textMeasurer.measure(
                            text = tagText,
                            style = TextStyle(
                                color = palette.text,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.sp
                            )
                        )
                    }
                    val tagW = measured.size.width + 12f
                    val tagH = measured.size.height + 6f
                    drawRoundRect(
                        color = palette.surface.copy(alpha = 0.92f),
                        topLeft = Offset(px.x - tagW / 2f, px.y - 28.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(tagW, tagH),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                    )
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(px.x - measured.size.width / 2f, px.y - 28.dp.toPx() + 3f)
                    )
                }
            }

            // 7. Scale bar bottom-left
            val scaleMeters = when {
                mpp * 90 >= 1000 -> 1000
                mpp * 90 >= 500 -> 500
                mpp * 90 >= 250 -> 250
                mpp * 90 >= 100 -> 100
                else -> 50
            }
            val barPx = scaleMeters / mpp
            val bx = 18.dp.toPx()
            val by = (h - 18.dp.toPx() - bottomOverlayPadding.toPx()).coerceAtLeast(36.dp.toPx())
            val scaleColor = if (palette.isDark) IceText.copy(alpha = 0.78f) else palette.text.copy(alpha = 0.85f)
            drawLine(scaleColor, Offset(bx, by), Offset(bx + barPx, by), strokeWidth = 2.dp.toPx())
            drawLine(scaleColor, Offset(bx, by - 5.dp.toPx()), Offset(bx, by), strokeWidth = 2.dp.toPx())
            drawLine(scaleColor, Offset(bx + barPx, by - 5.dp.toPx()), Offset(bx + barPx, by), strokeWidth = 2.dp.toPx())
            val scaleText = GeoMath.formatDistance(scaleMeters.toDouble())
            val sKey = if (palette.isDark) "sd_$scaleText" else "sl_$scaleText"
            val scaleLabel = textLayoutCache.getOrPut(sKey) {
                textMeasurer.measure(
                    text = scaleText,
                    style = TextStyle(color = scaleColor, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                )
            }
            drawText(scaleLabel, topLeft = Offset(bx, by - 19.dp.toPx()))
        }

        // Map zoom & center controls
        if (showControls) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp + bottomOverlayPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.surface.copy(alpha = 0.94f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, palette.outline),
                    shadowElevation = 4.dp
                ) {
                    IconButton(onClick = { animateZoomTo(floor(zoomLevel) + 1f) }) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = "Acercar mapa",
                            tint = if (zoomLevel < MAX_MAP_ZOOM - 0.01f) palette.text else palette.textMuted
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = palette.surface.copy(alpha = 0.94f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, palette.outline),
                    shadowElevation = 4.dp
                ) {
                    IconButton(onClick = { animateZoomTo(ceil(zoomLevel) - 1f) }) {
                        Icon(
                            Icons.Filled.Remove,
                            contentDescription = "Alejar mapa",
                            tint = if (zoomLevel > MIN_MAP_ZOOM + 0.01f) palette.text else palette.textMuted
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = palette.surface.copy(alpha = 0.94f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, palette.green.copy(alpha = 0.55f)),
                    shadowElevation = 4.dp
                ) {
                    IconButton(onClick = {
                        zoomAnimJob?.cancel()
                        viewCenter = myLocation ?: area.center
                    }) {
                        Icon(Icons.Filled.MyLocation, contentDescription = "Centrar en GPS", tint = palette.green)
                    }
                }
            }
        }

        // Attribution badge placed cleanly above bottom-left scale bar (never collides with right power-up rail)
        val activeSource = remember(loadedTiles.size) {
            loadedTiles.values.firstOrNull()?.source
        }
        Surface(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, bottom = 44.dp + bottomOverlayPadding),
            shape = RoundedCornerShape(8.dp),
            color = palette.surface.copy(alpha = 0.84f),
            border = androidx.compose.foundation.BorderStroke(0.5.dp, palette.outline.copy(alpha = 0.6f))
        ) {
            Text(
                text = when (activeSource) {
                    "OpenTopoMap" -> "Relieve · © OpenTopoMap"
                    "OpenStreetMap" -> "© OpenStreetMap"
                    else -> "Relieve offline"
                },
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

private fun DrawScope.drawTacticalGrid(
    w: Float,
    h: Float,
    hasTiles: Boolean,
    palette: HideLocatePalette
) {
    val gridColor = palette.outline.copy(alpha = if (hasTiles) 0.14f else 0.42f)
    val step = 48.dp.toPx()
    var x = step
    while (x < w) {
        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        x += step
    }
    var y = step
    while (y < h) {
        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        y += step
    }
    val cx = w / 2f
    val cy = h / 2f
    if (!hasTiles) {
        // Subtle offline topographic contour curves
        val contourColor = if (palette.isDark) {
            Color(0xFF21403B).copy(alpha = 0.55f)
        } else {
            Color(0xFF9FB8AD).copy(alpha = 0.45f)
        }
        for (i in 1..4) {
            drawOval(
                color = contourColor,
                topLeft = Offset(cx - w * 0.12f * i, cy - h * 0.09f * i),
                size = androidx.compose.ui.geometry.Size(w * 0.24f * i, h * 0.18f * i),
                style = Stroke(width = 1.2.dp.toPx())
            )
        }
    }
    val maxR = minOf(w, h) * 0.48f
    for (f in listOf(0.35f, 0.7f, 1f)) {
        drawCircle(
            color = palette.green.copy(alpha = if (hasTiles) 0.08f else 0.16f),
            radius = maxR * f,
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

private fun DrawScope.drawPolygon(
    points: List<Offset>,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
    dashed: Boolean
) {
    if (points.size < 3) return
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
        close()
    }
    if (fill.alpha > 0f) drawPath(path, color = fill)
    drawPath(
        path = path,
        color = stroke,
        style = Stroke(
            width = strokeWidth,
            join = StrokeJoin.Round,
            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(14f, 10f)) else null
        )
    )
}
