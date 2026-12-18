package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.geo.GeoMath
import com.example.geo.OsmTileCache
import com.example.model.AreaType
import com.example.model.GeoPoint
import com.example.model.MatchRules
import com.example.model.PlayerRole
import com.example.model.SavedPolygonPreset
import com.example.model.ShrinkMode
import com.example.ui.components.TacticalMapRadar
import com.example.ui.theme.IceText
import com.example.ui.theme.MutedSlateText
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RadarGreen
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceHigh
import com.example.viewmodel.AppUiState
import kotlin.math.roundToInt

@Composable
fun CreateRoomScreen(
    state: AppUiState,
    tileCache: OsmTileCache,
    onBack: () -> Unit,
    onAreaTypeChange: (AreaType) -> Unit,
    onAreaLabelChange: (String) -> Unit,
    onCenterChange: (GeoPoint) -> Unit,
    onCircleRadiiChange: (Double, Double) -> Unit,
    onAddPolygonPoint: (GeoPoint) -> Unit,
    onUndoPolygonPoint: () -> Unit,
    onClearPolygon: () -> Unit,
    onSetShrinkTarget: (GeoPoint?) -> Unit,
    onShrinkConfigChange: (Boolean, ShrinkMode, Double, Int) -> Unit,
    onHostRoleChange: (PlayerRole) -> Unit,
    onRulesChange: (MatchRules) -> Unit,
    onMeetingZoneChange: (Boolean, GeoPoint?, Double, String) -> Unit,
    onSavePreset: (String) -> Unit,
    onLoadPreset: (SavedPolygonPreset) -> Unit,
    onLaunchRoom: () -> Unit
) {
    BackHandler { onBack() }
    val area = state.draft.area
    val rules = state.draft.rules
    var placingShrinkTarget by remember { mutableStateOf(false) }
    var placingMeetingPoint by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = IceText)
            }
            Text(
                text = "Configurar partida",
                style = MaterialTheme.typography.headlineSmall,
                color = IceText,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${rules.hideDurationSeconds / 60}m / ${rules.revealDurationSeconds}s / ${GeoMath.formatMinutes(rules.matchDurationSeconds / 60)}",
                style = MaterialTheme.typography.labelSmall,
                color = RadarGreen,
                modifier = Modifier.padding(end = 10.dp)
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            // 1. Area Type Selector
            Text("Tipo de área", style = MaterialTheme.typography.titleLarge, color = IceText)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AreaType.entries.forEach { type ->
                    val icon = when (type) {
                        AreaType.CITY -> Icons.Filled.LocationCity
                        AreaType.CIRCLE -> Icons.Filled.Radar
                        AreaType.CUSTOM -> Icons.Filled.Draw
                    }
                    FilterChip(
                        selected = area.type == type,
                        onClick = {
                            placingShrinkTarget = false
                            onAreaTypeChange(type)
                        },
                        leadingIcon = {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = { Text(type.label) },
                        modifier = Modifier.testTag("area_type_${type.name.lowercase()}")
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = area.type.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSlateText
            )

            Spacer(Modifier.height(12.dp))

            // Optional zone label
            OutlinedTextField(
                value = area.label,
                onValueChange = onAreaLabelChange,
                label = {
                    Text(
                        when (area.type) {
                            AreaType.CITY -> "Nombre del pueblo o ciudad"
                            AreaType.CIRCLE -> "Nombre de la zona (opcional)"
                            AreaType.CUSTOM -> "Nombre del área personalizada"
                        }
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = RadarGreen,
                    unfocusedBorderColor = SlateOutline,
                    focusedContainerColor = SlateSurface,
                    unfocusedContainerColor = SlateSurface
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))

            // 2. Interactive Map / Area Editor
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SlateSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                placingMeetingPoint -> "Toca el mapa para fijar la Zona de reunión"
                                area.type == AreaType.CITY -> "Toca el mapa para fijar el centro"
                                area.type == AreaType.CIRCLE -> "Toca el mapa para mover el centro"
                                placingShrinkTarget -> "Toca donde se cerrará el área"
                                else -> "Toca el mapa para añadir vértices (${area.polygon.size})"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = when {
                                placingMeetingPoint -> SkyCyan
                                placingShrinkTarget -> SignalAmber
                                else -> RadarGreen
                            }
                        )
                        if (state.myFix != null && area.type != AreaType.CUSTOM) {
                            TextButton(onClick = { onCenterChange(state.myFix.point) }) {
                                Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Mi GPS")
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(270.dp)
                            .clip(RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp))
                    ) {
                        TacticalMapRadar(
                            area = area,
                            shrinkProgress = 0.0,
                            players = emptyList(),
                            myPlayerId = state.playerId,
                            myRole = state.draft.hostRole,
                            myLocation = state.myFix?.point,
                            revealActive = false,
                            isAdminOrLobby = true,
                            tileCache = tileCache,
                            initialZoom = if (area.type == AreaType.CITY) 14 else 16,
                            showVertexNumbers = area.type == AreaType.CUSTOM,
                            onMapTap = { tapped ->
                                if (placingMeetingPoint) {
                                    onMeetingZoneChange(true, tapped, area.meetingRadiusMeters, area.meetingLabel)
                                    placingMeetingPoint = false
                                } else {
                                    when (area.type) {
                                        AreaType.CITY, AreaType.CIRCLE -> onCenterChange(tapped)
                                        AreaType.CUSTOM -> {
                                            if (placingShrinkTarget) {
                                                onSetShrinkTarget(tapped)
                                                placingShrinkTarget = false
                                            } else {
                                                onAddPolygonPoint(tapped)
                                            }
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }

            // Custom polygon toolbar + presets
            if (area.type == AreaType.CUSTOM) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.myFix != null) {
                        OutlinedButton(onClick = { onAddPolygonPoint(state.myFix.point) }) {
                            Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Añadir mi GPS")
                        }
                    }
                    OutlinedButton(
                        onClick = onUndoPolygonPoint,
                        enabled = area.polygon.isNotEmpty()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Deshacer")
                    }
                    OutlinedButton(
                        onClick = onClearPolygon,
                        enabled = area.polygon.isNotEmpty()
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Limpiar")
                    }
                    if (area.polygon.size >= 3) {
                        OutlinedButton(onClick = { onSavePreset(area.label) }) {
                            Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Guardar")
                        }
                    }
                }

                if (state.savedPresets.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Áreas guardadas", style = MaterialTheme.typography.labelMedium, color = MutedSlateText)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.savedPresets.forEach { preset ->
                            FilterChip(
                                selected = false,
                                onClick = { onLoadPreset(preset) },
                                label = { Text("${preset.name} (${preset.points.size} pts)") }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 3. Area Sizing & Optional Shrink Controls
            if (area.type == AreaType.CIRCLE) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = SlateSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Tamaño del área circular", style = MaterialTheme.typography.titleMedium, color = IceText)
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Radio inicial", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                            Text(GeoMath.formatDistance(area.initialRadiusMeters), style = MaterialTheme.typography.labelMedium, color = RadarGreen)
                        }
                        Slider(
                            value = area.initialRadiusMeters.toFloat(),
                            onValueChange = { onCircleRadiiChange(it.toDouble(), area.finalRadiusMeters) },
                            valueRange = 100f..2500f,
                            colors = SliderDefaults.colors(thumbColor = RadarGreen, activeTrackColor = RadarGreen)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("¿Encoger progresivamente?", style = MaterialTheme.typography.bodyLarge, color = IceText)
                            Switch(
                                checked = area.shrinkEnabled,
                                onCheckedChange = {
                                    onShrinkConfigChange(it, area.shrinkMode, area.customFinalScale, area.shrinkDurationSeconds)
                                }
                            )
                        }
                        if (area.shrinkEnabled) {
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Radio final mínimo", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                                Text(GeoMath.formatDistance(area.finalRadiusMeters), style = MaterialTheme.typography.labelMedium, color = SignalAmber)
                            }
                            Slider(
                                value = area.finalRadiusMeters.toFloat().coerceAtMost(area.initialRadiusMeters.toFloat()),
                                onValueChange = { onCircleRadiiChange(area.initialRadiusMeters, it.toDouble()) },
                                valueRange = 20f..area.initialRadiusMeters.toFloat().coerceAtLeast(30f),
                                colors = SliderDefaults.colors(thumbColor = SignalAmber, activeTrackColor = SignalAmber)
                            )
                            ShrinkModeRow(
                                currentMode = area.shrinkMode,
                                durationMinutes = area.shrinkDurationSeconds / 60,
                                onSelectMode = { mode ->
                                    onShrinkConfigChange(true, mode, area.customFinalScale, area.shrinkDurationSeconds)
                                },
                                onSelectDurationMin = { mins ->
                                    onShrinkConfigChange(true, area.shrinkMode, area.customFinalScale, mins * 60)
                                }
                            )
                        }
                    }
                }
            }

            if (area.type == AreaType.CUSTOM) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = SlateSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Cierre progresivo opcional", style = MaterialTheme.typography.titleMedium, color = IceText)
                                Text(
                                    "Actívalo si quieres que el polígono se cierre durante la partida",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MutedSlateText
                                )
                            }
                            Switch(
                                checked = area.shrinkEnabled,
                                onCheckedChange = {
                                    onShrinkConfigChange(it, area.shrinkMode, area.customFinalScale, area.shrinkDurationSeconds)
                                }
                            )
                        }
                        if (area.shrinkEnabled) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Tamaño final del polígono", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                                Text("${(area.customFinalScale * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = SignalAmber)
                            }
                            Slider(
                                value = area.customFinalScale.toFloat(),
                                onValueChange = {
                                    onShrinkConfigChange(true, area.shrinkMode, it.toDouble(), area.shrinkDurationSeconds)
                                },
                                valueRange = 0.15f..0.85f,
                                colors = SliderDefaults.colors(thumbColor = SignalAmber, activeTrackColor = SignalAmber)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { placingShrinkTarget = !placingShrinkTarget },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (placingShrinkTarget) "Toca el mapa..." else "Fijar punto final")
                                }
                                if (area.shrinkTarget != null) {
                                    TextButton(onClick = { onSetShrinkTarget(null) }) {
                                        Text("Centroide")
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            ShrinkModeRow(
                                currentMode = area.shrinkMode,
                                durationMinutes = area.shrinkDurationSeconds / 60,
                                onSelectMode = { mode ->
                                    onShrinkConfigChange(true, mode, area.customFinalScale, area.shrinkDurationSeconds)
                                },
                                onSelectDurationMin = { mins ->
                                    onShrinkConfigChange(true, area.shrinkMode, area.customFinalScale, mins * 60)
                                }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 3.5 Meeting Zone ("Zona de reunión") Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SlateSurface,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (area.meetingZoneEnabled) SkyCyan.copy(alpha = 0.6f) else SlateOutline
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Zona de reunión", style = MaterialTheme.typography.titleMedium, color = IceText)
                            Text(
                                "Punto donde empieza la partida y donde hay que reunirse al ser encontrado o al terminar.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MutedSlateText
                            )
                        }
                        Switch(
                            checked = area.meetingZoneEnabled,
                            onCheckedChange = { enabled ->
                                placingMeetingPoint = false
                                onMeetingZoneChange(
                                    enabled,
                                    area.meetingPoint ?: state.myFix?.point ?: area.center,
                                    area.meetingRadiusMeters,
                                    area.meetingLabel
                                )
                            }
                        )
                    }
                    if (area.meetingZoneEnabled) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = area.meetingLabel,
                            onValueChange = { lbl ->
                                onMeetingZoneChange(true, area.meetingPoint, area.meetingRadiusMeters, lbl)
                            },
                            label = { Text("Nombre del punto (ej. Plaza Mayor)") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = SkyCyan,
                                unfocusedBorderColor = SlateOutline,
                                focusedContainerColor = ObsidianBg,
                                unfocusedContainerColor = ObsidianBg
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Radio de la zona", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                            Text("${area.meetingRadiusMeters.toInt()} m", style = MaterialTheme.typography.labelMedium, color = SkyCyan)
                        }
                        Slider(
                            value = area.meetingRadiusMeters.toFloat(),
                            onValueChange = {
                                onMeetingZoneChange(true, area.meetingPoint, it.toDouble(), area.meetingLabel)
                            },
                            valueRange = 10f..150f,
                            colors = SliderDefaults.colors(thumbColor = SkyCyan, activeTrackColor = SkyCyan)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    placingShrinkTarget = false
                                    placingMeetingPoint = !placingMeetingPoint
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("place_meeting_zone_button")
                            ) {
                                Icon(Icons.Filled.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(16.dp), tint = SkyCyan)
                                Spacer(Modifier.width(6.dp))
                                Text(if (placingMeetingPoint) "Toca el mapa..." else "Fijar en mapa")
                            }
                            if (state.myFix != null) {
                                OutlinedButton(
                                    onClick = {
                                        placingMeetingPoint = false
                                        onMeetingZoneChange(true, state.myFix.point, area.meetingRadiusMeters, area.meetingLabel)
                                    }
                                ) {
                                    Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Mi GPS")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 4. Host Role & Customizable Match Rules
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SlateSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Tu rol inicial (el admin también juega)", style = MaterialTheme.typography.titleMedium, color = IceText)
                    Text(
                        "No podrás ver las ubicaciones ocultas ni activar el radar manualmente.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedSlateText
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = state.draft.hostRole == PlayerRole.HUNTER,
                            onClick = { onHostRoleChange(PlayerRole.HUNTER) },
                            label = { Text("Cazador") }
                        )
                        FilterChip(
                            selected = state.draft.hostRole == PlayerRole.HIDER,
                            onClick = { onHostRoleChange(PlayerRole.HIDER) },
                            label = { Text("Escondido") }
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Text("Tiempos de la partida", style = MaterialTheme.typography.titleMedium, color = IceText)
                    Spacer(Modifier.height(8.dp))

                    // Hide duration
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Tiempo para esconderse", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                        Text("${rules.hideDurationSeconds / 60} min", style = MaterialTheme.typography.labelMedium, color = SignalAmber)
                    }
                    Slider(
                        value = (rules.hideDurationSeconds / 60).toFloat(),
                        onValueChange = { onRulesChange(rules.copy(hideDurationSeconds = (it.toInt().coerceIn(1, 15)) * 60)) },
                        valueRange = 1f..15f,
                        steps = 13,
                        colors = SliderDefaults.colors(thumbColor = SignalAmber, activeTrackColor = SignalAmber)
                    )

                    // Total match duration (up to 5 hours = 300 min)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Tiempo total de juego", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                        Text(GeoMath.formatMinutes(rules.matchDurationSeconds / 60), style = MaterialTheme.typography.labelMedium, color = RadarGreen)
                    }
                    Slider(
                        value = (rules.matchDurationSeconds / 60).toFloat(),
                        onValueChange = { raw ->
                            val mins = ((raw / 5f).roundToInt() * 5).coerceIn(5, 300)
                            val newTotal = mins * 60
                            onRulesChange(
                                rules.copy(
                                    matchDurationSeconds = newTotal,
                                    soundPowerUpUnlockAfterSeconds = rules.soundPowerUpUnlockAfterSeconds.coerceAtMost(newTotal)
                                )
                            )
                        },
                        valueRange = 5f..300f,
                        colors = SliderDefaults.colors(thumbColor = RadarGreen, activeTrackColor = RadarGreen)
                    )

                    // Reveal interval
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Enviar ubicación cada", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                        Text("${rules.revealIntervalSeconds / 60} min", style = MaterialTheme.typography.labelMedium, color = RadarGreen)
                    }
                    Slider(
                        value = (rules.revealIntervalSeconds / 60).toFloat(),
                        onValueChange = { onRulesChange(rules.copy(revealIntervalSeconds = (it.toInt().coerceIn(1, 15)) * 60)) },
                        valueRange = 1f..15f,
                        steps = 13,
                        colors = SliderDefaults.colors(thumbColor = RadarGreen, activeTrackColor = RadarGreen)
                    )

                    // Reveal duration
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Duración de ubicación visible", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                        Text("${rules.revealDurationSeconds} s", style = MaterialTheme.typography.labelMedium, color = SignalAmber)
                    }
                    Slider(
                        value = rules.revealDurationSeconds.toFloat(),
                        onValueChange = { onRulesChange(rules.copy(revealDurationSeconds = it.toInt().coerceIn(10, 120))) },
                        valueRange = 10f..120f,
                        steps = 10,
                        colors = SliderDefaults.colors(thumbColor = SignalAmber, activeTrackColor = SignalAmber)
                    )

                    Spacer(Modifier.height(10.dp))
                    // Power-up: Loud Alarm Notification
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Power-up: Alarma sonora", style = MaterialTheme.typography.titleMedium, color = IceText)
                            Text(
                                "Los cazadores pueden hacer sonar una notificación fuerte en los móviles escondidos",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MutedSlateText
                            )
                        }
                        Switch(
                            checked = rules.soundPowerUpEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(soundPowerUpEnabled = it)) }
                        )
                    }
                    if (rules.soundPowerUpEnabled) {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Usos por cazador", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                            Text(
                                text = if (rules.soundPowerUpUsesPerHunter == 0) "0 (desactivado)" else "${rules.soundPowerUpUsesPerHunter}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (rules.soundPowerUpUsesPerHunter == 0) MutedSlateText else SignalAmber
                            )
                        }
                        Slider(
                            value = rules.soundPowerUpUsesPerHunter.toFloat(),
                            onValueChange = { onRulesChange(rules.copy(soundPowerUpUsesPerHunter = it.roundToInt().coerceIn(0, 15))) },
                            valueRange = 0f..15f,
                            steps = 14,
                            colors = SliderDefaults.colors(thumbColor = SignalAmber, activeTrackColor = SignalAmber)
                        )
                        if (rules.soundPowerUpUsesPerHunter > 0) {
                            val maxUnlockMin = (rules.matchDurationSeconds / 60).coerceAtLeast(1)
                            val unlockMin = (rules.soundPowerUpUnlockAfterSeconds / 60).coerceIn(0, maxUnlockMin)
                            Spacer(Modifier.height(4.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Se activa a partir de", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                                Text(
                                    text = if (unlockMin == 0) "Al empezar" else GeoMath.formatMinutes(unlockMin),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = RadarGreen
                                )
                            }
                            Slider(
                                value = unlockMin.toFloat(),
                                onValueChange = { raw ->
                                    val clamped = raw.roundToInt().coerceIn(0, maxUnlockMin)
                                    onRulesChange(rules.copy(soundPowerUpUnlockAfterSeconds = clamped * 60))
                                },
                                valueRange = 0f..maxUnlockMin.toFloat(),
                                colors = SliderDefaults.colors(thumbColor = RadarGreen, activeTrackColor = RadarGreen)
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    // Hunter Max Separation Limit
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Separación máx. cazadores", style = MaterialTheme.typography.titleMedium, color = IceText)
                            Text(
                                "Avisa si los buscadores se alejan más del límite configurado",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MutedSlateText
                            )
                        }
                        Switch(
                            checked = rules.hunterSeparationEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(hunterSeparationEnabled = it)) }
                        )
                    }
                    if (rules.hunterSeparationEnabled) {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Distancia máxima", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                            Text("${rules.maxHunterSeparationMeters.toInt()} m", style = MaterialTheme.typography.labelMedium, color = RadarGreen)
                        }
                        Slider(
                            value = rules.maxHunterSeparationMeters.toFloat(),
                            onValueChange = { onRulesChange(rules.copy(maxHunterSeparationMeters = it.toDouble())) },
                            valueRange = 15f..300f,
                            colors = SliderDefaults.colors(thumbColor = RadarGreen, activeTrackColor = RadarGreen)
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    // Pre-match animated video explanation toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Explicación en vídeo con audio", style = MaterialTheme.typography.titleMedium, color = IceText)
                            Text(
                                "Antes de empezar la partida reproduce el vídeo que explica el juego y dicta las normas",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MutedSlateText
                            )
                        }
                        Switch(
                            checked = rules.briefingEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(briefingEnabled = it)) },
                            modifier = Modifier.testTag("briefing_enabled_switch")
                        )
                    }

                }
            }

            Spacer(Modifier.height(16.dp))
        }

        // Bottom CTA
        Surface(
            color = SlateSurfaceHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Button(
                    onClick = onLaunchRoom,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RadarGreen,
                        contentColor = ObsidianBg
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .height(54.dp)
                        .testTag("launch_lobby_button")
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Crear sala y generar QR",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }
}

@Composable
private fun ShrinkModeRow(
    currentMode: ShrinkMode,
    durationMinutes: Int,
    onSelectMode: (ShrinkMode) -> Unit,
    onSelectDurationMin: (Int) -> Unit
) {
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ShrinkMode.entries.forEach { mode ->
                FilterChip(
                    selected = currentMode == mode,
                    onClick = { onSelectMode(mode) },
                    label = { Text(mode.label) }
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(15, 30, 60, 120, 300).forEach { mins ->
                FilterChip(
                    selected = durationMinutes == mins,
                    onClick = { onSelectDurationMin(mins) },
                    label = { Text("En ${GeoMath.formatMinutes(mins)}") }
                )
            }
        }
    }
}
