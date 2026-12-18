package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geo.GeoMath
import com.example.geo.OsmTileCache
import com.example.geo.TileResult
import com.example.model.AreaConfig
import com.example.model.AreaType
import com.example.model.GeoPoint
import com.example.model.PlayerRole
import com.example.model.PlayerState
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
import kotlin.math.roundToInt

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
    maxHunterSeparationMeters: Double = 50.0
) {
    var zoom by remember { mutableIntStateOf(initialZoom.coerceIn(12, 18)) }
    var viewCenter by remember(area.center.lat, area.center.lng) {
        mutableStateOf(area.center)
    }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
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

    // Only animate when radar reveal or meeting zone pulse is actively needed (saves CPU/GPU & battery)
    val shouldAnimatePulse = revealActive || (area.meetingZoneEnabled && area.meetingPoint != null)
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
    val centerTile = remember(viewCenter, zoom) {
        GeoMath.latLngToTileXY(viewCenter.lat, viewCenter.lng, zoom)
    }
    LaunchedEffect(viewCenter.lat, viewCenter.lng, zoom, canvasSize) {
        if (canvasSize.width <= 1) return@LaunchedEffect
        val tileSizePx = 256f
        val halfW = canvasSize.width / 2f
        val halfH = canvasSize.height / 2f
        val minTx = floor(centerTile.first - halfW / tileSizePx).toInt()
        val maxTx = ceil(centerTile.first + halfW / tileSizePx).toInt()
        val minTy = floor(centerTile.second - halfH / tileSizePx).toInt()
        val maxTy = ceil(centerTile.second + halfH / tileSizePx).toInt()

        // Keep in-composable tile snapshot bounded for long 5h matches
        if (loadedTiles.size > 96) {
            val keepKeys = buildSet {
                for (ty in (minTy - 1)..(maxTy + 1)) {
                    for (tx in (minTx - 1)..(maxTx + 1)) {
                        add("$zoom/$tx/$ty")
                    }
                }
            }
            val staleKeys = loadedTiles.keys.filter { it !in keepKeys }
            staleKeys.forEach { loadedTiles.remove(it) }
        }

        val missing = mutableListOf<Pair<Int, Int>>()
        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                val key = "$zoom/$tx/$ty"
                if (!loadedTiles.containsKey(key)) {
                    val cached = tileCache.getMemoryCached(zoom, tx, ty)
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
                    val key = "$zoom/$tx/$ty"
                    launch {
                        val bmp = tileCache.loadTile(zoom, tx, ty)
                        if (bmp != null) loadedTiles[key] = bmp
                    }
                }
            }
        }
    }

    fun project(pt: GeoPoint): Offset {
        val (tx, ty) = GeoMath.latLngToTileXY(pt.lat, pt.lng, zoom)
        val cx = canvasSize.width / 2f
        val cy = canvasSize.height / 2f
        val dx = ((tx - centerTile.first) * 256.0).toFloat()
        val dy = ((ty - centerTile.second) * 256.0).toFloat()
        return Offset(cx + dx, cy + dy)
    }

    fun unproject(offset: Offset): GeoPoint {
        val cx = canvasSize.width / 2f
        val cy = canvasSize.height / 2f
        val tx = centerTile.first + (offset.x - cx) / 256.0
        val ty = centerTile.second + (offset.y - cy) / 256.0
        return GeoMath.tileXYToLatLng(tx, ty, zoom)
    }

    Box(
        modifier = modifier
            .background(ObsidianBg)
            .onSizeChanged { canvasSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(zoom, viewCenter, onMapTap) {
                    detectTapGestures { offset ->
                        onMapTap?.invoke(unproject(offset))
                    }
                }
                .pointerInput(zoom) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val (tx, ty) = GeoMath.latLngToTileXY(viewCenter.lat, viewCenter.lng, zoom)
                        viewCenter = GeoMath.tileXYToLatLng(
                            tx - dragAmount.x / 256.0,
                            ty - dragAmount.y / 256.0,
                            zoom
                        )
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f

            // 1. Offline dark tactical backdrop
            drawRect(color = ObsidianBg)

            // 2. Topographic relief map tiles (OpenTopoMap with OSM fallback)
            var drewAnyTile = false
            val minTx = floor(centerTile.first - cx / 256f).toInt()
            val maxTx = ceil(centerTile.first + cx / 256f).toInt()
            val minTy = floor(centerTile.second - cy / 256f).toInt()
            val maxTy = ceil(centerTile.second + cy / 256f).toInt()
            for (ty in minTy..maxTy) {
                for (tx in minTx..maxTx) {
                    val tileRes = loadedTiles["$zoom/$tx/$ty"]
                    if (tileRes != null) {
                        drewAnyTile = true
                        val left = (cx + (tx - centerTile.first) * 256.0).roundToInt()
                        val top = (cy + (ty - centerTile.second) * 256.0).roundToInt()
                        drawImage(
                            image = tileRes.imageBitmap,
                            dstOffset = IntOffset(left, top),
                            dstSize = IntSize(257, 257),
                            alpha = 0.74f
                        )
                    }
                }
            }

            // Light tactical vignette so relief contour lines remain crisp & readable
            drawRect(
                color = if (drewAnyTile) Color(0x440B1218) else ObsidianBg
            )

            // 3. Tactical radar rings & topographic contour grid
            drawTacticalGrid(w, h, drewAnyTile)

            // 4. Area overlays (CITY, CIRCLE, CUSTOM polygon)
            val mpp = GeoMath.metersPerPixel(viewCenter.lat, zoom).toFloat().coerceAtLeast(0.05f)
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
                    val currentR = (GeoMath.currentCircleRadiusMeters(area, shrinkProgress) / mpp).toFloat()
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

                AreaType.CUSTOM -> {
                    val basePoly = area.polygon
                    val curPoly = GeoMath.currentPolygon(area, shrinkProgress)
                    val finPoly = GeoMath.finalPolygon(area)

                    if (basePoly.size >= 3 && area.shrinkEnabled && shrinkProgress > 0.01) {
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
                            fill = RadarGreen.copy(alpha = 0.14f),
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
                    if (area.shrinkEnabled && finPoly.size >= 3) {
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

            // 5. Animated radar sweep during 30s reveal window!
            if (revealActive) {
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

            // 6. Player markers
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
                    drawCircle(
                        color = HunterCoral.copy(alpha = pulse),
                        radius = 16.dp.toPx() * (0.7f + 0.5f * pulse),
                        center = px,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
                drawCircle(color = ObsidianBg, radius = 9.dp.toPx(), center = px)
                drawCircle(color = markerColor, radius = 6.5.dp.toPx(), center = px)

                // Player name tag (cached layout for smooth 60fps)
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
            val by = h - 18.dp.toPx()
            drawLine(IceText.copy(alpha = 0.75f), Offset(bx, by), Offset(bx + barPx, by), strokeWidth = 2.dp.toPx())
            drawLine(IceText.copy(alpha = 0.75f), Offset(bx, by - 5.dp.toPx()), Offset(bx, by), strokeWidth = 2.dp.toPx())
            drawLine(IceText.copy(alpha = 0.75f), Offset(bx + barPx, by - 5.dp.toPx()), Offset(bx + barPx, by), strokeWidth = 2.dp.toPx())
            val scaleText = GeoMath.formatDistance(scaleMeters.toDouble())
            val scaleLabel = textLayoutCache.getOrPut("s_$scaleText") {
                textMeasurer.measure(
                    text = scaleText,
                    style = TextStyle(color = IceText.copy(alpha = 0.85f), fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                )
            }
            drawText(scaleLabel, topLeft = Offset(bx, by - 19.dp.toPx()))
        }

        // Map zoom & center controls
        if (showControls) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = SlateSurface.copy(alpha = 0.92f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                    tonalElevation = 4.dp
                ) {
                    IconButton(onClick = { zoom = (zoom + 1).coerceAtMost(19) }) {
                        Icon(Icons.Filled.Add, contentDescription = "Acercar mapa", tint = IceText)
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = SlateSurface.copy(alpha = 0.92f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                    tonalElevation = 4.dp
                ) {
                    IconButton(onClick = { zoom = (zoom - 1).coerceAtLeast(12) }) {
                        Icon(Icons.Filled.Remove, contentDescription = "Alejar mapa", tint = IceText)
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = SlateSurface.copy(alpha = 0.92f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, RadarGreen.copy(alpha = 0.55f)),
                    tonalElevation = 4.dp
                ) {
                    IconButton(onClick = { viewCenter = myLocation ?: area.center }) {
                        Icon(Icons.Filled.MyLocation, contentDescription = "Centrar en GPS", tint = RadarGreen)
                    }
                }
            }
        }

        // Attribution badge for relief map tiles
        val activeSource = remember(loadedTiles.size) {
            loadedTiles.values.firstOrNull()?.source
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
            shape = RoundedCornerShape(8.dp),
            color = ObsidianBg.copy(alpha = 0.78f)
        ) {
            Text(
                text = when (activeSource) {
                    "OpenTopoMap" -> "Relieve · © OpenTopoMap"
                    "OpenStreetMap" -> "© OpenStreetMap"
                    else -> "Relieve offline"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MutedSlateText,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

private fun DrawScope.drawTacticalGrid(w: Float, h: Float, hasTiles: Boolean) {
    val gridColor = SlateOutline.copy(alpha = if (hasTiles) 0.16f else 0.42f)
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
        val contourColor = Color(0xFF21403B).copy(alpha = 0.55f)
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
            color = RadarGreen.copy(alpha = if (hasTiles) 0.08f else 0.14f),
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
