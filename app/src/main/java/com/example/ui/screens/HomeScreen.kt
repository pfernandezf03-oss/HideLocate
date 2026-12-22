package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.GpsOff
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AreaType
import com.example.ui.theme.AppPalette
import com.example.ui.theme.ThemeMode
import com.example.viewmodel.AppUiState

@Composable
fun HomeScreen(
    state: AppUiState,
    onNameChange: (String) -> Unit,
    onRequestLocation: () -> Unit,
    onCreateMatchClick: (AreaType?) -> Unit,
    onJoinMatchClick: () -> Unit,
    onSignOut: () -> Unit = {},
    onThemeModeChange: (ThemeMode) -> Unit = {}
) {
    val palette = AppPalette.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(palette.bgTopGradient, palette.bg, palette.bgBottomGradient)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                // Hero Radar Banner
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(198.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .border(1.dp, palette.green.copy(alpha = 0.35f), RoundedCornerShape(26.dp))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_radar_1797618709314),
                        contentDescription = "Radar táctico de HideLocate",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0x280B1218),
                                        Color(0x660B1218),
                                        Color(0xF0081016)
                                    )
                                )
                            )
                    )
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xFF0B1117).copy(alpha = 0.78f),
                        border = BorderStroke(1.dp, Color(0xFF35E694).copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = Color(0xFF35E694),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "NUBE · 4G/5G",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF35E694)
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                        shape = CircleShape,
                        color = Color(0xFF0B1117).copy(alpha = 0.78f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                    ) {
                        IconButton(
                            onClick = onSignOut,
                            modifier = Modifier.testTag("sign_out_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Logout,
                                contentDescription = "Cerrar sesión",
                                tint = Color(0xFFEAF2F6),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp)
                    ) {
                        Text(
                            text = "HideLocate",
                            style = MaterialTheme.typography.displayLarge,
                            color = Color(0xFFEAF2F6)
                        )
                        Text(
                            text = "Radar en vivo, mapa de relieve y walkie-talkie",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFEAF2F6).copy(alpha = 0.88f)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Clean Theme Mode Selector (Sistema / Claro / Oscuro)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.7f)),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = state.themeMode == mode
                            val bg by animateColorAsState(
                                targetValue = if (selected) palette.greenContainer else Color.Transparent,
                                label = "theme_tab_bg"
                            )
                            val fg by animateColorAsState(
                                targetValue = if (selected) palette.green else palette.textMuted,
                                label = "theme_tab_fg"
                            )
                            val icon = when (mode) {
                                ThemeMode.SYSTEM -> Icons.Rounded.BrightnessAuto
                                ThemeMode.LIGHT -> Icons.Rounded.LightMode
                                ThemeMode.DARK -> Icons.Rounded.DarkMode
                            }
                            Surface(
                                onClick = { onThemeModeChange(mode) },
                                shape = RoundedCornerShape(12.dp),
                                color = bg,
                                border = if (selected) BorderStroke(1.dp, palette.green.copy(alpha = 0.45f)) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("theme_mode_${mode.name.lowercase()}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = "Tema ${mode.label}",
                                        tint = fg,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = fg,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Official Rules Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RuleStatCard(
                        icon = Icons.Rounded.Timer,
                        value = "5 min",
                        label = "Escondite",
                        tint = palette.amber,
                        modifier = Modifier.weight(1f)
                    )
                    RuleStatCard(
                        icon = Icons.Rounded.Radar,
                        value = "30 s",
                        label = "Cada 5 min",
                        tint = palette.coral,
                        modifier = Modifier.weight(1f)
                    )
                    RuleStatCard(
                        icon = Icons.Rounded.GpsFixed,
                        value = "30 min",
                        label = "Máximo",
                        tint = palette.green,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(14.dp))

                // Player identity + GPS status card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.75f)),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Tu alias en la partida",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.text
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = state.playerName,
                            onValueChange = onNameChange,
                            placeholder = { Text("Ej. Alex, Marta...", color = palette.textMuted) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.green,
                                unfocusedBorderColor = palette.outline,
                                focusedContainerColor = palette.bg,
                                unfocusedContainerColor = palette.bg,
                                focusedTextColor = palette.text,
                                unfocusedTextColor = palette.text
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("player_name_input")
                        )
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            onClick = onRequestLocation,
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surfaceHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (state.hasLocationPermission) Icons.Rounded.GpsFixed else Icons.Rounded.GpsOff,
                                        contentDescription = null,
                                        tint = if (state.hasLocationPermission) palette.green else palette.amber,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = when {
                                            !state.hasLocationPermission -> "Activar permiso de ubicación GPS"
                                            state.myFix != null -> "GPS listo (±${state.myFix.accuracyMeters.toInt()} m)"
                                            else -> "Buscando señal GPS..."
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.text
                                    )
                                }
                                if (!state.hasLocationPermission) {
                                    Text(
                                        text = "Activar",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.green
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Primary Actions
                Button(
                    onClick = { onCreateMatchClick(null) },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.green,
                        contentColor = palette.onGreen
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("create_room_button")
                ) {
                    Icon(Icons.Rounded.AddLocationAlt, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Crear partida (Admin)",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }

                Spacer(Modifier.height(10.dp))

                OutlinedButton(
                    onClick = onJoinMatchClick,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, palette.green.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("join_room_button")
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = palette.green)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Unirse con código o QR",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text
                    )
                }

                Spacer(Modifier.height(22.dp))

                // Quick pickers for the 3 area types
                Text(
                    text = "Modos de juego",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AreaModeQuickCard(
                        icon = Icons.Rounded.LocationCity,
                        title = AreaType.CITY.label,
                        subtitle = "Juego libre por todo el pueblo o ciudad sin cierre.",
                        accent = palette.cyan,
                        onClick = { onCreateMatchClick(AreaType.CITY) }
                    )
                    AreaModeQuickCard(
                        icon = Icons.Rounded.Radar,
                        title = AreaType.CIRCLE.label,
                        subtitle = "Cierre normal o invertido con verificación de calles.",
                        accent = palette.green,
                        onClick = { onCreateMatchClick(AreaType.CIRCLE) }
                    )
                    AreaModeQuickCard(
                        icon = Icons.Rounded.Draw,
                        title = AreaType.CUSTOM.label,
                        subtitle = "Dibuja el polígono en el mapa y elige las reglas.",
                        accent = palette.amber,
                        onClick = { onCreateMatchClick(AreaType.CUSTOM) }
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun RuleStatCard(
    icon: ImageVector,
    value: String,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val palette = AppPalette.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.7f)),
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = palette.text
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
        }
    }
}

@Composable
private fun AreaModeQuickCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit
) {
    val palette = AppPalette.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.7f)),
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.35f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = palette.text)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = accent.copy(alpha = 0.85f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
