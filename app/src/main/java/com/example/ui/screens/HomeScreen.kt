package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Timer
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
import com.example.ui.theme.HunterCoral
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

@Composable
fun HomeScreen(
    state: AppUiState,
    onNameChange: (String) -> Unit,
    onRequestLocation: () -> Unit,
    onCreateMatchClick: (AreaType?) -> Unit,
    onJoinMatchClick: () -> Unit,
    onSignOut: () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0E2120), ObsidianBg, Color(0xFF080E13))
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
                        .height(206.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .border(1.dp, RadarGreen.copy(alpha = 0.35f), RoundedCornerShape(26.dp))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_radar_1797618709314),
                        contentDescription = "Radar táctico nocturno de HideLocate",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0x220B1218), Color(0x660B1218), Color(0xF2081016))
                                )
                            )
                    )
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(14.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = ObsidianBg.copy(alpha = 0.80f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, RadarGreen.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Filled.CloudDone,
                                contentDescription = null,
                                tint = RadarGreen,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "NUBE · 4G/5G · SIN LÍMITE",
                                style = MaterialTheme.typography.labelSmall,
                                color = RadarGreen
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                        shape = CircleShape,
                        color = ObsidianBg.copy(alpha = 0.78f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline)
                    ) {
                        IconButton(
                            onClick = onSignOut,
                            modifier = Modifier.testTag("sign_out_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Logout,
                                contentDescription = "Cerrar sesión",
                                tint = IceText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = "HideLocate",
                            style = MaterialTheme.typography.displayLarge,
                            color = IceText
                        )
                        Text(
                            text = "Geolocalización en vivo, mapa de relieve y walkie-talkie instantáneo",
                            style = MaterialTheme.typography.bodyMedium,
                            color = IceText.copy(alpha = 0.88f)
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Official Rules Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RuleStatCard(
                        icon = Icons.Filled.Timer,
                        value = "5 min",
                        label = "Escondite",
                        tint = SignalAmber,
                        modifier = Modifier.weight(1f)
                    )
                    RuleStatCard(
                        icon = Icons.Filled.Radar,
                        value = "30 s",
                        label = "Cada 5 min",
                        tint = HunterCoral,
                        modifier = Modifier.weight(1f)
                    )
                    RuleStatCard(
                        icon = Icons.Filled.GpsFixed,
                        value = "30 min",
                        label = "Máximo",
                        tint = RadarGreen,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(16.dp))

                // Player identity + GPS status card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = SlateSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Tu alias en la partida",
                            style = MaterialTheme.typography.titleMedium,
                            color = IceText
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = state.playerName,
                            onValueChange = onNameChange,
                            placeholder = { Text("Ej. Alex, Marta...") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = RadarGreen,
                                unfocusedBorderColor = SlateOutline,
                                focusedContainerColor = ObsidianBg,
                                unfocusedContainerColor = ObsidianBg,
                                focusedTextColor = IceText,
                                unfocusedTextColor = IceText
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("player_name_input")
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(SlateSurfaceHigh)
                                .clickable { onRequestLocation() }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (state.hasLocationPermission) Icons.Filled.GpsFixed else Icons.Filled.GpsOff,
                                    contentDescription = null,
                                    tint = if (state.hasLocationPermission) RadarGreen else SignalAmber,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = when {
                                        !state.hasLocationPermission -> "Activar permiso de ubicación GPS"
                                        state.myFix != null -> "GPS listo (±${state.myFix.accuracyMeters.toInt()} m)"
                                        else -> "Buscando señal GPS..."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = IceText
                                )
                            }
                            if (!state.hasLocationPermission) {
                                Text(
                                    text = "Activar",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = RadarGreen
                                )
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
                        containerColor = RadarGreen,
                        contentColor = ObsidianBg
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("create_room_button")
                ) {
                    Icon(Icons.Filled.AddLocationAlt, contentDescription = null)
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
                    border = androidx.compose.foundation.BorderStroke(1.dp, RadarGreen.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("join_room_button")
                ) {
                    Icon(Icons.Filled.QrCodeScanner, contentDescription = null, tint = RadarGreen)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Unirse con QR o enlace",
                        style = MaterialTheme.typography.titleMedium,
                        color = IceText
                    )
                }

                Spacer(Modifier.height(22.dp))

                // Quick pickers for the 3 area types
                Text(
                    text = "Modos de área disponibles",
                    style = MaterialTheme.typography.titleLarge,
                    color = IceText
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AreaModeQuickCard(
                        icon = Icons.Filled.LocationCity,
                        title = AreaType.CITY.label,
                        subtitle = "Juego libre por todo el pueblo o ciudad sin cierre automático.",
                        accent = SkyCyan,
                        onClick = { onCreateMatchClick(AreaType.CITY) }
                    )
                    AreaModeQuickCard(
                        icon = Icons.Filled.Radar,
                        title = AreaType.CIRCLE.label,
                        subtitle = "Eliges centro, radio inicial y radio final. Se encoge solo.",
                        accent = RadarGreen,
                        onClick = { onCreateMatchClick(AreaType.CIRCLE) }
                    )
                    AreaModeQuickCard(
                        icon = Icons.Filled.Draw,
                        title = AreaType.CUSTOM.label,
                        subtitle = "Dibuja el polígono tocando el mapa y decide si quieres que se cierre.",
                        accent = SignalAmber,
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
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = SlateSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = IceText
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MutedSlateText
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
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = SlateSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline)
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
                    .background(accent.copy(alpha = 0.16f))
                    .border(1.dp, accent.copy(alpha = 0.4f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = IceText)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = accent.copy(alpha = 0.85f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
