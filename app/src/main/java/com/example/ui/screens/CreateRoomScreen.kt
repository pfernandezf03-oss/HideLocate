package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.SwitchDefaults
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
import com.example.model.ShrinkDirection
import com.example.model.ShrinkMode
import com.example.ui.components.TacticalMapRadar
import com.example.ui.theme.AppPalette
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
    onShrinkDirectionChange: (ShrinkDirection) -> Unit,
    onHostRoleChange: (PlayerRole) -> Unit,
    onRulesChange: (MatchRules) -> Unit,
    onMeetingZoneChange: (Boolean, GeoPoint?, Double, String) -> Unit,
    onSavePreset: (String) -> Unit,
    onLoadPreset: (SavedPolygonPreset) -> Unit,
    onLaunchRoom: () -> Unit
) {
    BackHandler { onBack() }
    val palette = AppPalette.current
    val area = state.draft.area
    val rules = state.draft.rules
    val streetSummary = state.streetAccessibility?.takeIf { it.verifiedFromOsm }?.summary
    var placingShrinkTarget by remember { mutableStateOf(false) }
    var placingMeetingPoint by remember { mutableStateOf(false) }

    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = palette.onGreen,
        checkedTrackColor = palette.green,
        uncheckedThumbColor = palette.textMuted,
        uncheckedTrackColor = palette.surfaceHigh,
        uncheckedBorderColor = palette.outline
    )

    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = palette.greenContainer,
        selectedLabelColor = palette.green,
        selectedLeadingIconColor = palette.green,
        containerColor = palette.surface,
        labelColor = palette.text,
        iconColor = palette.textMuted
    )

    val chipBorder = FilterChipDefaults.filterChipBorder(
        enabled = true,
        selected = false,
        borderColor = palette.outline,
        selectedBorderColor = palette.green
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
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
            IconButton(onClick = onBack, modifier = Modifier.testTag("create_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Volver", tint = palette.text)
            }
            Text(
                text = "Configurar partida",
                style = MaterialTheme.typography.headlineSmall,
                color = palette.text,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.greenContainer,
                border = BorderStroke(1.dp, palette.green.copy(alpha = 0.35f)),
                modifier = Modifier.padding(end = 8.dp)
            ) {
                Text(
                    text = "${rules.hideDurationSeconds / 60}m · ${rules.revealDurationSeconds}s · ${GeoMath.formatMinutes(rules.matchDurationSeconds / 60)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.green,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            // 1. Area Type Selector
            Text("Tipo de área", style = MaterialTheme.typography.titleLarge, color = palette.text)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AreaType.entries.forEach { type ->
                    val icon = when (type) {
                        AreaType.CITY -> Icons.Rounded.LocationCity
                        AreaType.CIRCLE -> Icons.Rounded.Radar
                        AreaType.CUSTOM -> Icons.Rounded.Draw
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
                        colors = chipColors,
                        border = chipBorder,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("area_type_${type.name.lowercase()}")
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = area.type.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted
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
                    focusedBorderColor = palette.green,
                    unfocusedBorderColor = palette.outline,
                    focusedContainerColor = palette.surface,
                    unfocusedContainerColor = palette.surface,
                    focusedTextColor = palette.text,
                    unfocusedTextColor = palette.text,
                    focusedLabelColor = palette.green,
                    unfocusedLabelColor = palette.textMuted
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))

            // 2. Interactive Map / Area Editor
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.outline),
                shadowElevation = if (palette.isDark) 0.dp else 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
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
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = when {
                                placingMeetingPoint -> palette.cyan
                                placingShrinkTarget -> palette.amber
                                else -> palette.green
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (state.myFix != null && area.type != AreaType.CUSTOM) {
                            TextButton(
                                onClick = { onCenterChange(state.myFix.point) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = palette.green, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Mi GPS", color = palette.green)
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
                        OutlinedButton(
                            onClick = { onAddPolygonPoint(state.myFix.point) },
                            border = BorderStroke(1.dp, palette.outline),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = palette.green, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Añadir mi GPS", color = palette.text)
                        }
                    }
                    OutlinedButton(
                        onClick = onUndoPolygonPoint,
                        enabled = area.polygon.isNotEmpty(),
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Deshacer")
                    }
                    OutlinedButton(
                        onClick = onClearPolygon,
                        enabled = area.polygon.isNotEmpty(),
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Limpiar")
                    }
                    if (area.polygon.size >= 3) {
                        OutlinedButton(
                            onClick = { onSavePreset(area.label) },
                            border = BorderStroke(1.dp, palette.green.copy(alpha = 0.5f)),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, tint = palette.green, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Guardar", color = palette.green)
                        }
                    }
                }

                if (state.savedPresets.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Áreas guardadas", style = MaterialTheme.typography.labelMedium, color = palette.textMuted)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.savedPresets.forEach { preset ->
                            FilterChip(
                                selected = false,
                                onClick = { onLoadPreset(preset) },
                                colors = chipColors,
                                border = chipBorder,
                                label = { Text("${preset.name} (${preset.points.size} pts)") },
                                modifier = Modifier.heightIn(min = 48.dp)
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
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.outline),
                    shadowElevation = if (palette.isDark) 0.dp else 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Tamaño del área circular", style = MaterialTheme.typography.titleMedium, color = palette.text)
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Radio inicial", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                            Text(GeoMath.formatDistance(area.initialRadiusMeters), style = MaterialTheme.typography.labelMedium, color = palette.green)
                        }
                        Slider(
                            value = area.initialRadiusMeters.toFloat(),
                            onValueChange = { onCircleRadiiChange(it.toDouble(), area.finalRadiusMeters) },
                            valueRange = 100f..2500f,
                            colors = SliderDefaults.colors(
                                thumbColor = palette.green,
                                activeTrackColor = palette.green,
                                inactiveTrackColor = palette.surfaceHigh
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("¿Encoger progresivamente?", style = MaterialTheme.typography.bodyLarge, color = palette.text)
                            Switch(
                                checked = area.shrinkEnabled,
                                onCheckedChange = {
                                    onShrinkConfigChange(it, area.shrinkMode, area.customFinalScale, area.shrinkDurationSeconds)
                                },
                                colors = switchColors
                            )
                        }
                        if (area.shrinkEnabled) {
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Radio final mínimo", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                Text(GeoMath.formatDistance(area.finalRadiusMeters), style = MaterialTheme.typography.labelMedium, color = palette.amber)
                            }
                            Slider(
                                value = area.finalRadiusMeters.toFloat().coerceAtMost(area.initialRadiusMeters.toFloat()),
                                onValueChange = { onCircleRadiiChange(area.initialRadiusMeters, it.toDouble()) },
                                valueRange = 20f..area.initialRadiusMeters.toFloat().coerceAtLeast(30f),
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.amber,
                                    activeTrackColor = palette.amber,
                                    inactiveTrackColor = palette.surfaceHigh
                                )
                            )
                            ShrinkModeRow(
                                currentMode = area.shrinkMode,
                                currentDirection = area.shrinkDirection,
                                durationMinutes = area.shrinkDurationSeconds / 60,
                                streetSummary = streetSummary,
                                onSelectMode = { mode ->
                                    onShrinkConfigChange(true, mode, area.customFinalScale, area.shrinkDurationSeconds)
                                },
                                onSelectDirection = onShrinkDirectionChange,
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
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.outline),
                    shadowElevation = if (palette.isDark) 0.dp else 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Cierre progresivo opcional", style = MaterialTheme.typography.titleMedium, color = palette.text)
                                Text(
                                    "Actívalo si quieres que el polígono se cierre durante la partida",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textMuted
                                )
                            }
                            Switch(
                                checked = area.shrinkEnabled,
                                onCheckedChange = {
                                    onShrinkConfigChange(it, area.shrinkMode, area.customFinalScale, area.shrinkDurationSeconds)
                                },
                                colors = switchColors
                            )
                        }
                        if (area.shrinkEnabled) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Tamaño final del polígono", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                Text("${(area.customFinalScale * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = palette.amber)
                            }
                            Slider(
                                value = area.customFinalScale.toFloat(),
                                onValueChange = {
                                    onShrinkConfigChange(true, area.shrinkMode, it.toDouble(), area.shrinkDurationSeconds)
                                },
                                valueRange = 0.15f..0.85f,
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.amber,
                                    activeTrackColor = palette.amber,
                                    inactiveTrackColor = palette.surfaceHigh
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { placingShrinkTarget = !placingShrinkTarget },
                                    border = BorderStroke(1.dp, if (placingShrinkTarget) palette.amber else palette.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, tint = palette.amber, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (placingShrinkTarget) "Toca el mapa..." else "Fijar punto final", color = palette.text)
                                }
                                if (area.shrinkTarget != null) {
                                    TextButton(
                                        onClick = { onSetShrinkTarget(null) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Centroide", color = palette.green)
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            ShrinkModeRow(
                                currentMode = area.shrinkMode,
                                currentDirection = area.shrinkDirection,
                                durationMinutes = area.shrinkDurationSeconds / 60,
                                streetSummary = streetSummary,
                                onSelectMode = { mode ->
                                    onShrinkConfigChange(true, mode, area.customFinalScale, area.shrinkDurationSeconds)
                                },
                                onSelectDirection = onShrinkDirectionChange,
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
                color = palette.surface,
                border = BorderStroke(
                    1.dp,
                    if (area.meetingZoneEnabled) palette.cyan.copy(alpha = 0.6f) else palette.outline
                ),
                shadowElevation = if (palette.isDark) 0.dp else 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Zona de reunión", style = MaterialTheme.typography.titleMedium, color = palette.text)
                            Text(
                                "Punto donde empieza la partida y donde hay que reunirse al ser encontrado o al terminar.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted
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
                            },
                            colors = switchColors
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
                                focusedBorderColor = palette.cyan,
                                unfocusedBorderColor = palette.outline,
                                focusedContainerColor = palette.bg,
                                unfocusedContainerColor = palette.bg,
                                focusedTextColor = palette.text,
                                unfocusedTextColor = palette.text,
                                focusedLabelColor = palette.cyan,
                                unfocusedLabelColor = palette.textMuted
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Radio de la zona", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                            Text("${area.meetingRadiusMeters.toInt()} m", style = MaterialTheme.typography.labelMedium, color = palette.cyan)
                        }
                        Slider(
                            value = area.meetingRadiusMeters.toFloat(),
                            onValueChange = {
                                onMeetingZoneChange(true, area.meetingPoint, it.toDouble(), area.meetingLabel)
                            },
                            valueRange = 10f..150f,
                            colors = SliderDefaults.colors(
                                thumbColor = palette.cyan,
                                activeTrackColor = palette.cyan,
                                inactiveTrackColor = palette.surfaceHigh
                            )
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
                                border = BorderStroke(1.dp, if (placingMeetingPoint) palette.cyan else palette.outline),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("place_meeting_zone_button")
                            ) {
                                Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.cyan)
                                Spacer(Modifier.width(6.dp))
                                Text(if (placingMeetingPoint) "Toca el mapa..." else "Fijar en mapa", color = palette.text)
                            }
                            if (state.myFix != null) {
                                OutlinedButton(
                                    onClick = {
                                        placingMeetingPoint = false
                                        onMeetingZoneChange(true, state.myFix.point, area.meetingRadiusMeters, area.meetingLabel)
                                    },
                                    border = BorderStroke(1.dp, palette.outline),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Rounded.MyLocation, contentDescription = null, tint = palette.cyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Mi GPS", color = palette.text)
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
                color = palette.surface,
                border = BorderStroke(1.dp, palette.outline),
                shadowElevation = if (palette.isDark) 0.dp else 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Tu rol inicial (el admin también juega)", style = MaterialTheme.typography.titleMedium, color = palette.text)
                    Text(
                        "No podrás ver las ubicaciones ocultas ni activar el radar manualmente.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = state.draft.hostRole == PlayerRole.HUNTER,
                            onClick = { onHostRoleChange(PlayerRole.HUNTER) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.coralContainer,
                                selectedLabelColor = palette.coral,
                                containerColor = palette.surfaceHigh,
                                labelColor = palette.text
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = state.draft.hostRole == PlayerRole.HUNTER,
                                borderColor = palette.outline,
                                selectedBorderColor = palette.coral
                            ),
                            label = { Text("Cazador") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = state.draft.hostRole == PlayerRole.HIDER,
                            onClick = { onHostRoleChange(PlayerRole.HIDER) },
                            colors = chipColors,
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = state.draft.hostRole == PlayerRole.HIDER,
                                borderColor = palette.outline,
                                selectedBorderColor = palette.green
                            ),
                            label = { Text("Escondido") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 14.dp),
                        color = palette.outline.copy(alpha = 0.5f)
                    )

                    Text("Tiempos de la partida", style = MaterialTheme.typography.titleMedium, color = palette.text)
                    Spacer(Modifier.height(8.dp))

                    // Hide duration
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Tiempo para esconderse", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                        Text("${rules.hideDurationSeconds / 60} min", style = MaterialTheme.typography.labelMedium, color = palette.amber)
                    }
                    Slider(
                        value = (rules.hideDurationSeconds / 60).toFloat(),
                        onValueChange = { onRulesChange(rules.copy(hideDurationSeconds = (it.toInt().coerceIn(1, 15)) * 60)) },
                        valueRange = 1f..15f,
                        steps = 13,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.amber,
                            activeTrackColor = palette.amber,
                            inactiveTrackColor = palette.surfaceHigh
                        )
                    )

                    // Total match duration (up to 5 hours = 300 min)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Tiempo total de juego", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                        Text(GeoMath.formatMinutes(rules.matchDurationSeconds / 60), style = MaterialTheme.typography.labelMedium, color = palette.green)
                    }
                    Slider(
                        value = (rules.matchDurationSeconds / 60).toFloat(),
                        onValueChange = { raw ->
                            val mins = ((raw / 5f).roundToInt() * 5).coerceIn(5, 300)
                            val newTotal = mins * 60
                            onRulesChange(
                                rules.copy(
                                    matchDurationSeconds = newTotal,
                                    soundPowerUpUnlockAfterSeconds = rules.soundPowerUpUnlockAfterSeconds.coerceAtMost(newTotal),
                                    multiCloneUnlockAfterSeconds = rules.multiCloneUnlockAfterSeconds.coerceAtMost(newTotal)
                                )
                            )
                        },
                        valueRange = 5f..300f,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.green,
                            activeTrackColor = palette.green,
                            inactiveTrackColor = palette.surfaceHigh
                        )
                    )

                    // Reveal interval
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Enviar ubicación cada", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                        Text("${rules.revealIntervalSeconds / 60} min", style = MaterialTheme.typography.labelMedium, color = palette.green)
                    }
                    Slider(
                        value = (rules.revealIntervalSeconds / 60).toFloat(),
                        onValueChange = { onRulesChange(rules.copy(revealIntervalSeconds = (it.toInt().coerceIn(1, 15)) * 60)) },
                        valueRange = 1f..15f,
                        steps = 13,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.green,
                            activeTrackColor = palette.green,
                            inactiveTrackColor = palette.surfaceHigh
                        )
                    )

                    // Reveal duration
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Duración de ubicación visible", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                        Text("${rules.revealDurationSeconds} s", style = MaterialTheme.typography.labelMedium, color = palette.amber)
                    }
                    Slider(
                        value = rules.revealDurationSeconds.toFloat(),
                        onValueChange = { onRulesChange(rules.copy(revealDurationSeconds = it.toInt().coerceIn(10, 120))) },
                        valueRange = 10f..120f,
                        steps = 10,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.amber,
                            activeTrackColor = palette.amber,
                            inactiveTrackColor = palette.surfaceHigh
                        )
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = palette.outline.copy(alpha = 0.5f)
                    )

                    // Power-up: Loud Alarm Notification
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Power-up: Alarma sonora", style = MaterialTheme.typography.titleMedium, color = palette.text)
                            Text(
                                "Los cazadores pueden hacer sonar una notificación fuerte en los móviles escondidos",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted
                            )
                        }
                        Switch(
                            checked = rules.soundPowerUpEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(soundPowerUpEnabled = it)) },
                            colors = switchColors
                        )
                    }
                    if (rules.soundPowerUpEnabled) {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Usos por cazador", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                            Text(
                                text = if (rules.soundPowerUpUsesPerHunter == 0) "0 (desactivado)" else "${rules.soundPowerUpUsesPerHunter}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (rules.soundPowerUpUsesPerHunter == 0) palette.textMuted else palette.amber
                            )
                        }
                        Slider(
                            value = rules.soundPowerUpUsesPerHunter.toFloat(),
                            onValueChange = { onRulesChange(rules.copy(soundPowerUpUsesPerHunter = it.roundToInt().coerceIn(0, 15))) },
                            valueRange = 0f..15f,
                            steps = 14,
                            colors = SliderDefaults.colors(
                                thumbColor = palette.amber,
                                activeTrackColor = palette.amber,
                                inactiveTrackColor = palette.surfaceHigh
                            )
                        )
                        if (rules.soundPowerUpUsesPerHunter > 0) {
                            val maxUnlockMin = (rules.matchDurationSeconds / 60).coerceAtLeast(1)
                            val unlockMin = (rules.soundPowerUpUnlockAfterSeconds / 60).coerceIn(0, maxUnlockMin)
                            Spacer(Modifier.height(4.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Se activa a partir de", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                Text(
                                    text = if (unlockMin == 0) "Al empezar" else GeoMath.formatMinutes(unlockMin),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.green
                                )
                            }
                            Slider(
                                value = unlockMin.toFloat(),
                                onValueChange = { raw ->
                                    val clamped = raw.roundToInt().coerceIn(0, maxUnlockMin)
                                    onRulesChange(rules.copy(soundPowerUpUnlockAfterSeconds = clamped * 60))
                                },
                                valueRange = 0f..maxUnlockMin.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.green,
                                    activeTrackColor = palette.green,
                                    inactiveTrackColor = palette.surfaceHigh
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    // Power-up: Proximity Compass (Hunters, only before 2/3 of match)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Power-up: Brújula de Proximidad", style = MaterialTheme.typography.titleMedium, color = palette.text)
                            Text(
                                "Cazadores: usa el giroscopio del móvil como brújula hacia el escondido más cercano. Solo usable antes de los 2/3 de partida.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted
                            )
                        }
                        Switch(
                            checked = rules.compassPowerUpEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(compassPowerUpEnabled = it)) },
                            colors = switchColors,
                            modifier = Modifier.testTag("compass_enabled_switch")
                        )
                    }
                    if (rules.compassPowerUpEnabled) {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Usos por cazador", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                            Text(
                                text = if (rules.compassPowerUpUsesPerHunter == 0) "0 (desactivado)" else "${rules.compassPowerUpUsesPerHunter}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (rules.compassPowerUpUsesPerHunter == 0) palette.textMuted else palette.cyan
                            )
                        }
                        Slider(
                            value = rules.compassPowerUpUsesPerHunter.toFloat(),
                            onValueChange = { onRulesChange(rules.copy(compassPowerUpUsesPerHunter = it.roundToInt().coerceIn(0, 15))) },
                            valueRange = 0f..15f,
                            steps = 14,
                            colors = SliderDefaults.colors(
                                thumbColor = palette.cyan,
                                activeTrackColor = palette.cyan,
                                inactiveTrackColor = palette.surfaceHigh
                            )
                        )
                        if (rules.compassPowerUpUsesPerHunter > 0) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Duración del escaneo", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                Text(
                                    text = "${rules.compassDurationSeconds} s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.cyan
                                )
                            }
                            Slider(
                                value = rules.compassDurationSeconds.toFloat(),
                                onValueChange = { raw ->
                                    val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(10, 60)
                                    onRulesChange(rules.copy(compassDurationSeconds = snapped))
                                },
                                valueRange = 10f..60f,
                                steps = 9,
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.cyan,
                                    activeTrackColor = palette.cyan,
                                    inactiveTrackColor = palette.surfaceHigh
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    // Power-up: Multi-Clone GPS (Hiders, 10 separated fake points inside active safe zone)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Power-up: Multiclón GPS", style = MaterialTheme.typography.titleMedium, color = palette.text)
                            Text(
                                "Escondidos: genera 10 ubicaciones falsas separadas en la zona segura durante el siguiente radar (o 18 s si ya está activo).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted
                            )
                        }
                        Switch(
                            checked = rules.multiCloneEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(multiCloneEnabled = it)) },
                            colors = switchColors,
                            modifier = Modifier.testTag("multiclone_enabled_switch")
                        )
                    }
                    if (rules.multiCloneEnabled) {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Usos por escondido (recomendado: 1)", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                            Text(
                                text = if (rules.multiCloneUsesPerHider == 0) "0 (desactivado)" else "${rules.multiCloneUsesPerHider}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (rules.multiCloneUsesPerHider == 0) palette.textMuted else palette.green
                            )
                        }
                        Slider(
                            value = rules.multiCloneUsesPerHider.toFloat(),
                            onValueChange = { onRulesChange(rules.copy(multiCloneUsesPerHider = it.roundToInt().coerceIn(0, 5))) },
                            valueRange = 0f..5f,
                            steps = 4,
                            colors = SliderDefaults.colors(
                                thumbColor = palette.green,
                                activeTrackColor = palette.green,
                                inactiveTrackColor = palette.surfaceHigh
                            )
                        )
                        if (rules.multiCloneUsesPerHider > 0) {
                            val maxCloneUnlockMin = (rules.matchDurationSeconds / 60).coerceAtLeast(1)
                            val cloneUnlockMin = (rules.multiCloneUnlockAfterSeconds / 60).coerceIn(0, maxCloneUnlockMin)
                            Spacer(Modifier.height(4.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Se desbloquea a partir de", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                                Text(
                                    text = if (cloneUnlockMin == 0) "Al empezar" else GeoMath.formatMinutes(cloneUnlockMin),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.green
                                )
                            }
                            Slider(
                                value = cloneUnlockMin.toFloat(),
                                onValueChange = { raw ->
                                    val clamped = raw.roundToInt().coerceIn(0, maxCloneUnlockMin)
                                    onRulesChange(rules.copy(multiCloneUnlockAfterSeconds = clamped * 60))
                                },
                                valueRange = 0f..maxCloneUnlockMin.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.green,
                                    activeTrackColor = palette.green,
                                    inactiveTrackColor = palette.surfaceHigh
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    // Random Stealth Circle info card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.violet.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, palette.violet.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = palette.violet,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Objeto aleatorio: Círculo de Sigilo",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = palette.text
                                )
                                Text(
                                    text = "Aparece en 1 de cada 3 partidas durante un único radar aleatorio. Quien entre dentro es invisible al localizador y a la brújula.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    // Flash Shrink random event info card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.flashOrange.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, palette.flashOrange.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = palette.flashOrange,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Eventos aleatorios: Cierre Relámpago y Anillo Invertido",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = palette.text
                                )
                                Text(
                                    text = "En zonas con cierre: 1 de cada 4 partidas adelanta un tramo de golpe; y si eliges Aleatorio, 1 de cada 5 invierte el cierre respetando calles y edificios.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    // Map Coins & Tactical Shop toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MonetizationOn,
                                contentDescription = null,
                                tint = palette.gold,
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text("Monedas y Tienda táctica", style = MaterialTheme.typography.titleMedium, color = palette.text)
                                Text(
                                    "Genera pocas monedas en la zona segura para invocar eventos durante la partida (se reinician al acabar).",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textMuted
                                )
                            }
                        }
                        Switch(
                            checked = rules.coinsShopEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(coinsShopEnabled = it)) },
                            colors = switchColors,
                            modifier = Modifier.testTag("coins_shop_switch")
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    // Hunter Max Separation Limit
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Separación máx. cazadores", style = MaterialTheme.typography.titleMedium, color = palette.text)
                            Text(
                                "Avisa si los buscadores se alejan más del límite configurado",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted
                            )
                        }
                        Switch(
                            checked = rules.hunterSeparationEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(hunterSeparationEnabled = it)) },
                            colors = switchColors
                        )
                    }
                    if (rules.hunterSeparationEnabled) {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Distancia máxima", style = MaterialTheme.typography.bodyMedium, color = palette.textMuted)
                            Text("${rules.maxHunterSeparationMeters.toInt()} m", style = MaterialTheme.typography.labelMedium, color = palette.green)
                        }
                        Slider(
                            value = rules.maxHunterSeparationMeters.toFloat(),
                            onValueChange = { onRulesChange(rules.copy(maxHunterSeparationMeters = it.toDouble())) },
                            valueRange = 15f..300f,
                            colors = SliderDefaults.colors(
                                thumbColor = palette.green,
                                activeTrackColor = palette.green,
                                inactiveTrackColor = palette.surfaceHigh
                            )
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
                            Text("Explicación en vídeo con audio", style = MaterialTheme.typography.titleMedium, color = palette.text)
                            Text(
                                "Antes de empezar la partida reproduce el vídeo que explica el juego y dicta las normas",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted
                            )
                        }
                        Switch(
                            checked = rules.briefingEnabled,
                            onCheckedChange = { onRulesChange(rules.copy(briefingEnabled = it)) },
                            colors = switchColors,
                            modifier = Modifier.testTag("briefing_enabled_switch")
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }

        // Bottom CTA
        Surface(
            color = palette.surface,
            border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.5f)),
            shadowElevation = 6.dp,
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
                        containerColor = palette.green,
                        contentColor = palette.onGreen
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .height(54.dp)
                        .testTag("launch_lobby_button")
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null)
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
    currentDirection: ShrinkDirection,
    durationMinutes: Int,
    streetSummary: String?,
    onSelectMode: (ShrinkMode) -> Unit,
    onSelectDirection: (ShrinkDirection) -> Unit,
    onSelectDurationMin: (Int) -> Unit
) {
    val palette = AppPalette.current
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = palette.amberContainer,
        selectedLabelColor = palette.amber,
        containerColor = palette.surfaceHigh,
        labelColor = palette.text
    )

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ShrinkMode.entries.forEach { mode ->
                FilterChip(
                    selected = currentMode == mode,
                    onClick = { onSelectMode(mode) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = currentMode == mode,
                        borderColor = palette.outline,
                        selectedBorderColor = palette.amber
                    ),
                    label = { Text(mode.label) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = "Dirección del cierre",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textMuted
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ShrinkDirection.entries.forEach { dir ->
                FilterChip(
                    selected = currentDirection == dir,
                    onClick = { onSelectDirection(dir) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = currentDirection == dir,
                        borderColor = palette.outline,
                        selectedBorderColor = palette.amber
                    ),
                    label = { Text(dir.label) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("shrink_dir_${dir.name.lowercase()}")
                )
            }
        }
        if (currentDirection == ShrinkDirection.INVERTED || currentDirection == ShrinkDirection.RANDOM) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.greenContainer.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, palette.green.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Route,
                        contentDescription = null,
                        tint = palette.green,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = streetSummary
                            ?: "Al iniciar, HideLocate verifica calles, aceras y edificios reales (OpenStreetMap) para que el anillo exterior siga siendo accesible.",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.text
                    )
                }
            }
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(15, 30, 60, 120, 300).forEach { mins ->
                FilterChip(
                    selected = durationMinutes == mins,
                    onClick = { onSelectDurationMin(mins) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = durationMinutes == mins,
                        borderColor = palette.outline,
                        selectedBorderColor = palette.amber
                    ),
                    label = { Text("En ${GeoMath.formatMinutes(mins)}") },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
    }
}
