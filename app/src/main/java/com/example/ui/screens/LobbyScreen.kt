package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Badge
import android.widget.Toast
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.geo.GeoMath
import com.example.model.AreaType
import com.example.model.PlayerRole
import com.example.qr.QrCodeUtil
import com.example.ui.components.JoinQrShareDialog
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
import com.example.ui.theme.SlateSurfaceHigh
import com.example.viewmodel.AppUiState

@Composable
fun LobbyScreen(
    state: AppUiState,
    onLeave: () -> Unit,
    onToggleRole: (String) -> Unit,
    onAddManualPlayer: (String, PlayerRole) -> Unit,
    onRemovePlayer: (String) -> Unit,
    onOpenChat: () -> Unit,
    onToggleBriefing: (Boolean) -> Unit = {},
    onPreviewBriefing: () -> Unit = {},
    onStartMatch: () -> Unit
) {
    BackHandler { onLeave() }
    val match = state.match ?: return
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showQrDialog by remember { mutableStateOf(false) }
    var webQr by remember { mutableStateOf(false) }
    var manualName by remember { mutableStateOf("") }

    val isCloud = match.hostIp.equals("NUBE", ignoreCase = true) || match.hostIp.isBlank()
    val qrLink = remember(match.hostIp, match.hostPort, match.roomCode, webQr, isCloud) {
        if (isCloud) QrCodeUtil.buildCloudJoinLink(match.roomCode)
        else if (webQr) QrCodeUtil.buildWebJoinLink(match.hostIp, match.hostPort, match.roomCode)
        else QrCodeUtil.buildAppJoinLink(match.hostIp, match.hostPort, match.roomCode)
    }
    val qrBitmap = remember(qrLink) { QrCodeUtil.generateQrBitmap(qrLink, 520) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0E2120), ObsidianBg, Color(0xFF080E13))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onLeave) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Salir de la sala", tint = IceText)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Sala ${match.roomCode}", style = MaterialTheme.typography.headlineSmall, color = IceText)
                Text(
                    text = if (isCloud) "Nube activa · 4G/5G y Wi-Fi sin límite" else "${match.hostIp}:${match.hostPort} · Red local",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarGreen
                )
            }
            IconButton(onClick = onOpenChat, modifier = Modifier.testTag("lobby_chat_button")) {
                BadgedBox(
                    badge = {
                        if (state.unreadChatCount > 0) {
                            Badge(containerColor = HunterCoral) {
                                Text("${state.unreadChatCount.coerceAtMost(99)}")
                            }
                        }
                    }
                ) {
                    Icon(Icons.Filled.Forum, contentDescription = "Abrir chat", tint = SkyCyan)
                }
            }
            IconButton(onClick = { showQrDialog = true }) {
                Icon(Icons.Filled.Share, contentDescription = "Compartir QR o enlace", tint = RadarGreen)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            // QR Card for Participants
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = SlateSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Filled.WifiTethering, contentDescription = null, tint = RadarGreen, modifier = Modifier.size(16.dp))
                        Text(
                            text = if (isCloud) {
                                "Sala en la nube · Sin límite de distancia"
                            } else if (state.isHostMode) {
                                "Tu móvil actúa como anfitrión (red local)"
                            } else {
                                "Conectado a ${match.hostIp}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = RadarGreen
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    // Prominent 5-digit room code banner
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ObsidianBg,
                        border = androidx.compose.foundation.BorderStroke(1.dp, RadarGreen.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "Código de partida (5 dígitos)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedSlateText
                                )
                                Text(
                                    text = match.roomCode.toCharArray().joinToString(" "),
                                    style = MaterialTheme.typography.headlineMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 2.sp
                                    ),
                                    color = RadarGreen
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(match.roomCode))
                                    Toast.makeText(context, "Código ${match.roomCode} copiado", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copiar código de 5 dígitos", tint = RadarGreen)
                            }
                        }
                    }
                    if (!isCloud) {
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !webQr, onClick = { webQr = false }, label = { Text("QR App") })
                            FilterChip(selected = webQr, onClick = { webQr = true }, label = { Text("QR Navegador") })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (qrBitmap != null) {
                        Box(
                            modifier = Modifier
                                .size(190.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .padding(8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = "QR de invitación a la sala",
                                modifier = Modifier.size(174.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = qrLink,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MutedSlateText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { showQrDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Ampliar QR o compartir enlace")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Area Summary Chip Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SlateSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Área: ${match.area.type.label}" + if (match.area.label.isNotBlank()) " · ${match.area.label}" else "",
                        style = MaterialTheme.typography.titleMedium,
                        color = IceText
                    )
                    Spacer(Modifier.height(4.dp))
                    val desc = when (match.area.type) {
                        AreaType.CITY -> "Zona abierta urbana sin cierre automático."
                        AreaType.CIRCLE -> if (match.area.shrinkEnabled) {
                            "Radio ${GeoMath.formatDistance(match.area.initialRadiusMeters)} → ${GeoMath.formatDistance(match.area.finalRadiusMeters)}"
                        } else {
                            "Radio fijo de ${GeoMath.formatDistance(match.area.initialRadiusMeters)}"
                        }
                        AreaType.CUSTOM -> if (match.area.shrinkEnabled) {
                            "Polígono de ${match.area.polygon.size} pts · cierra al ${(match.area.customFinalScale * 100).toInt()}%"
                        } else {
                            "Polígono fijo de ${match.area.polygon.size} pts"
                        }
                    }
                    Text(desc, style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            append("Escondite: ${match.rules.hideDurationSeconds / 60}m · ")
                            append("Radar: ${match.rules.revealDurationSeconds}s / ${match.rules.revealIntervalSeconds / 60}m · ")
                            append("Total: ${GeoMath.formatMinutes(match.rules.matchDurationSeconds / 60)}")
                            if (match.rules.hunterSeparationEnabled) {
                                append(" · Máx. cazadores: ${match.rules.maxHunterSeparationMeters.toInt()}m")
                            }
                            if (match.rules.soundPowerUpEnabled && match.rules.soundPowerUpUsesPerHunter > 0) {
                                append(" · Alarma ON (${match.rules.soundPowerUpUsesPerHunter} usos")
                                if (match.rules.soundPowerUpUnlockAfterSeconds > 0) {
                                    append(", desde ${GeoMath.formatMinutes(match.rules.soundPowerUpUnlockAfterSeconds / 60)}")
                                }
                                append(")")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarGreen
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Una vez iniciada la partida nadie más podrá entrar (solo reconexión).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlateText
                    )
                    if (match.area.meetingZoneEnabled && match.area.meetingPoint != null) {
                        Spacer(Modifier.height(6.dp))
                        val distTxt = state.myFix?.point?.let { myPt ->
                            val d = GeoMath.distanceMeters(myPt, match.area.meetingPoint)
                            if (d <= match.area.meetingRadiusMeters) " · ¡Ya estás en la zona!"
                            else " · A ${GeoMath.formatDistance(d)} (${GeoMath.bearingCardinal(myPt, match.area.meetingPoint)})"
                        }.orEmpty()
                        Text(
                            text = "Zona de reunión: ${match.area.meetingLabel} (${match.area.meetingRadiusMeters.toInt()} m)$distTxt",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = SkyCyan
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Vídeo de normas con audio",
                                style = MaterialTheme.typography.labelLarge,
                                color = IceText
                            )
                            Text(
                                text = if (match.rules.briefingEnabled) "Se reproducirá antes de empezar" else "Desactivado (inicio directo)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (match.rules.briefingEnabled) RadarGreen else MutedSlateText
                            )
                        }
                        if (state.isHostMode) {
                            Switch(
                                checked = match.rules.briefingEnabled,
                                onCheckedChange = onToggleBriefing,
                                modifier = Modifier.testTag("lobby_briefing_switch")
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onPreviewBriefing,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("preview_briefing_button")
                    ) {
                        Icon(Icons.Filled.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp), tint = SkyCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Ver vídeo de normas con audio")
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Team Counters
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SlateSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, RadarGreen.copy(alpha = 0.6f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Escondidos: ${match.totalHidersCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = RadarGreen,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SlateSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, HunterCoral.copy(alpha = 0.6f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cazadores: ${match.huntersCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = HunterCoral,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Players Roster
            Text(
                text = "Participantes (${match.players.size})",
                style = MaterialTheme.typography.titleLarge,
                color = IceText
            )
            Spacer(Modifier.height(8.dp))

            match.players.forEach { player ->
                val isHunter = player.role == PlayerRole.HUNTER
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SlateSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (isHunter) HunterCoral.copy(alpha = 0.2f) else RadarGreen.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = player.name.take(1).uppercase(),
                                style = MaterialTheme.typography.titleMedium,
                                color = if (isHunter) HunterCoral else RadarGreen
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = player.name + if (player.isHost) " (Admin)" else "",
                                style = MaterialTheme.typography.titleMedium,
                                color = IceText
                            )
                            Text(
                                text = if (isHunter) "Cazador" else "Escondido",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isHunter) HunterCoral else RadarGreen
                            )
                        }
                        if (state.isHostMode) {
                            IconButton(onClick = { onToggleRole(player.id) }) {
                                Icon(Icons.Filled.SwapHoriz, contentDescription = "Cambiar rol", tint = SignalAmber)
                            }
                            if (!player.isHost) {
                                IconButton(onClick = { onRemovePlayer(player.id) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Quitar jugador", tint = MutedSlateText)
                                }
                            }
                        }
                    }
                }
            }

            // Optional manual participant entry for remote link-ping play
            if (state.isHostMode) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = manualName,
                        onValueChange = { manualName = it },
                        placeholder = { Text("Añadir jugador por enlace GPS") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (manualName.isNotBlank()) {
                                onAddManualPlayer(manualName, PlayerRole.HIDER)
                                manualName = ""
                            }
                        }
                    ) {
                        Icon(Icons.Filled.PersonAdd, contentDescription = "Añadir jugador", tint = RadarGreen)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        // Bottom start button (admin only)
        Surface(color = SlateSurfaceHigh, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                if (state.isHostMode) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Button(
                            onClick = onStartMatch,
                            enabled = match.players.isNotEmpty(),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = RadarGreen, contentColor = ObsidianBg),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp)
                                .height(54.dp)
                                .testTag("start_match_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Iniciar escondite (${GeoMath.formatClock(match.rules.hideDurationSeconds)})",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Esperando a que el administrador inicie la partida...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SignalAmber,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }
    }

    if (showQrDialog) {
        JoinQrShareDialog(
            hostIp = match.hostIp,
            hostPort = match.hostPort,
            roomCode = match.roomCode,
            onDismiss = { showQrDialog = false }
        )
    }
}
