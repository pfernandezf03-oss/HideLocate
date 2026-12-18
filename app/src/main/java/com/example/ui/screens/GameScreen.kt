package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.ShareLocation
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.geo.GeoMath
import com.example.geo.OsmTileCache
import com.example.model.AreaType
import com.example.model.ChatChannel
import com.example.model.GamePhase
import com.example.model.PlayerRole
import com.example.model.WinnerTeam
import androidx.compose.material.icons.filled.NotificationsActive
import com.example.ui.components.JoinQrShareDialog
import com.example.ui.components.LiveSpeakerBanner
import com.example.ui.components.PingQrShareDialog
import com.example.ui.components.TacticalMapRadar
import com.example.ui.components.WalkieTalkieStrip
import com.example.ui.theme.HunterCoral
import com.example.ui.theme.HunterCoralContainer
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameScreen(
    state: AppUiState,
    tileCache: OsmTileCache,
    onMarkFound: (String, Boolean) -> Unit,
    onTriggerSoundAlarm: () -> Unit,
    onOpenChat: () -> Unit,
    onWalkieChannelChange: (ChatChannel) -> Unit,
    onStartLiveTalk: (ChatChannel) -> Unit,
    onStopLiveTalk: () -> Unit,
    onTogglePause: () -> Unit,
    onFinishMatch: () -> Unit,
    onRestartLobby: () -> Unit,
    onLeave: () -> Unit,
    onBuildPingLink: () -> String?,
    onImportPingLink: (String) -> Boolean,
    onScanPingQr: () -> Unit,
    onToggleVoiceAnnouncements: () -> Unit = {}
) {
    BackHandler { /* Prevent accidental exit during live match; use menu sheet */ }
    val context = LocalContext.current
    val match = state.match ?: return
    val me = state.myPlayer
    val myLoc = state.myFix?.point
    val isOutOfZone = remember(myLoc, match.area, match.shrinkProgress) {
        myLoc != null && !GeoMath.isInsideArea(myLoc, match.area, match.shrinkProgress)
    }
    val distOutside = remember(myLoc, match.area, match.shrinkProgress) {
        if (myLoc != null && isOutOfZone) GeoMath.distanceToAreaBoundaryMeters(myLoc, match.area, match.shrinkProgress) else 0.0
    }
    val meetingPt = match.area.meetingPoint
    val meetingDist = remember(myLoc, meetingPt) {
        if (myLoc != null && meetingPt != null) GeoMath.distanceMeters(myLoc, meetingPt) else null
    }
    val meetingBearing = remember(myLoc, meetingPt) {
        if (myLoc != null && meetingPt != null) GeoMath.bearingCardinal(myLoc, meetingPt) else ""
    }
    val inMeetingZone = meetingDist != null && meetingDist <= match.area.meetingRadiusMeters

    var showRosterSheet by remember { mutableStateOf(false) }
    var showInviteQr by remember { mutableStateOf(false) }
    var pingLinkToShare by remember { mutableStateOf<String?>(null) }
    var manualPingInput by remember { mutableStateOf("") }
    var bottomBarExpanded by remember { mutableStateOf(true) }

    LaunchedEffect(match.phase) {
        if (match.phase == GamePhase.FINISHED) {
            bottomBarExpanded = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed live Tactical Relief Radar / Map (Admin has NO extra location privilege!)
        TacticalMapRadar(
            area = match.area,
            shrinkProgress = match.shrinkProgress,
            players = match.players,
            myPlayerId = state.playerId,
            myRole = state.myRole,
            myLocation = myLoc,
            revealActive = match.revealActive || match.phase == GamePhase.FINISHED,
            isAdminOrLobby = match.phase == GamePhase.FINISHED,
            tileCache = tileCache,
            initialZoom = if (match.area.type == AreaType.CITY) 15 else 16,
            hunterSeparationEnabled = match.rules.hunterSeparationEnabled,
            maxHunterSeparationMeters = match.rules.maxHunterSeparationMeters,
            modifier = Modifier.fillMaxSize()
        )

        // Floating Top HUD
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = SlateSurface.copy(alpha = 0.94f),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    when {
                        match.revealActive -> HunterCoral
                        match.phase == GamePhase.HIDING -> SignalAmber
                        else -> SlateOutline
                    }
                ),
                tonalElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        val phaseLabel = when {
                            match.phase == GamePhase.FINISHED -> "FINALIZADA"
                            match.revealActive -> "RADAR ACTIVO · ${match.revealRemainingSeconds}s"
                            match.phase == GamePhase.HIDING -> "ESCONDITE"
                            match.isPaused -> "EN PAUSA"
                            else -> "BÚSQUEDA"
                        }
                        val phaseColor = when {
                            match.revealActive -> HunterCoral
                            match.phase == GamePhase.HIDING -> SignalAmber
                            else -> RadarGreen
                        }
                        Text(
                            text = phaseLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = phaseColor
                        )
                        Text(
                            text = GeoMath.formatClock(match.phaseRemainingSeconds),
                            style = MaterialTheme.typography.headlineLarge.copy(fontFamily = JetBrainsMonoFamily),
                            color = IceText
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${match.activeHidersCount}/${match.totalHidersCount} escondidos",
                                style = MaterialTheme.typography.labelMedium,
                                color = RadarGreen
                            )
                            val sub = when {
                                match.phase == GamePhase.HIDING -> "${match.rules.hideDurationSeconds / 60} min para esconderse"
                                match.phase == GamePhase.SEEKING && !match.revealActive ->
                                    "Próximo radar: ${GeoMath.formatClock(match.nextRevealInSeconds)}"
                                match.phase == GamePhase.SEEKING && match.revealActive ->
                                    "Ubicaciones en tiempo real"
                                else -> match.winner.label
                            }
                            Text(sub, style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                        }
                        IconButton(
                            onClick = onToggleVoiceAnnouncements,
                            modifier = Modifier.testTag("toggle_narrator_voice_button")
                        ) {
                            Icon(
                                imageVector = if (state.voiceAnnouncementsEnabled) {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                },
                                contentDescription = if (state.voiceAnnouncementsEnabled) {
                                    "Silenciar narrador Hugo"
                                } else {
                                    "Activar narrador Hugo"
                                },
                                tint = if (state.voiceAnnouncementsEnabled) RadarGreen else MutedSlateText,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // Live incoming walkie-talkie speaker banner
            AnimatedVisibility(visible = state.liveSpeaker != null, enter = fadeIn(), exit = fadeOut()) {
                LiveSpeakerBanner(speaker = state.liveSpeaker)
            }

            // Hunter separation warning banner
            val showSeparationAlert = me != null &&
                me.role == PlayerRole.HUNTER &&
                me.separatedFromHunters &&
                match.rules.hunterSeparationEnabled &&
                match.phase != GamePhase.FINISHED
            AnimatedVisibility(visible = showSeparationAlert, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SignalAmber,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = ObsidianBg)
                        Text(
                            text = "¡Cazadores separados! Estás a ${GeoMath.formatDistance(me?.maxHunterDistanceMeters ?: 0.0)} (máx. ${match.rules.maxHunterSeparationMeters.toInt()} m)",
                            style = MaterialTheme.typography.labelLarge,
                            color = ObsidianBg
                        )
                    }
                }
            }

            // Out-of-zone alert banner
            AnimatedVisibility(visible = isOutOfZone && match.phase != GamePhase.FINISHED, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = HunterCoral,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = ObsidianBg)
                        Text(
                            text = "¡Fuera de la zona segura! Regresa (${GeoMath.formatDistance(distOutside)})",
                            style = MaterialTheme.typography.labelLarge,
                            color = ObsidianBg
                        )
                    }
                }
            }

            // Meeting zone ("Zona de reunión") guidance banner when found or finished
            val mustGoToMeeting = match.area.meetingZoneEnabled &&
                meetingPt != null &&
                ((me?.found == true) || match.phase == GamePhase.FINISHED)
            AnimatedVisibility(visible = mustGoToMeeting, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (inMeetingZone) RadarGreen else SkyCyan,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.DirectionsWalk, contentDescription = null, tint = ObsidianBg)
                            Column {
                                Text(
                                    text = if (inMeetingZone) {
                                        "¡Ya estás en ${match.area.meetingLabel}!"
                                    } else {
                                        "Ve a ${match.area.meetingLabel}"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = ObsidianBg
                                )
                                if (!inMeetingZone && meetingDist != null) {
                                    Text(
                                        text = "Distancia: ${GeoMath.formatDistance(meetingDist)} ($meetingBearing)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ObsidianBg.copy(alpha = 0.85f)
                                    )
                                }
                            }
                        }
                        if (!inMeetingZone && meetingPt != null) {
                            TextButton(
                                onClick = {
                                    val label = Uri.encode(match.area.meetingLabel.ifBlank { "Zona de reunión" })
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("geo:${meetingPt.lat},${meetingPt.lng}?q=${meetingPt.lat},${meetingPt.lng}($label)")
                                    )
                                    runCatching { context.startActivity(intent) }
                                }
                            ) {
                                Text("Cómo ir", color = ObsidianBg, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Area shrinking indicator pill
            if (match.area.shrinkEnabled && match.area.type != AreaType.CITY && match.phase == GamePhase.SEEKING) {
                val info = when (match.area.type) {
                    AreaType.CIRCLE -> "Zona segura: ${GeoMath.formatDistance(GeoMath.currentCircleRadiusMeters(match.area, match.shrinkProgress))}"
                    AreaType.CUSTOM -> "Área al ${((1.0 - (1.0 - match.area.customFinalScale) * GeoMath.effectiveShrinkProgress(match.area, match.shrinkProgress)) * 100).toInt()}%"
                    AreaType.CITY -> ""
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ObsidianBg.copy(alpha = 0.8f)
                ) {
                    Text(
                        text = info,
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalAmber,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Collapsible Bottom Action Bar + Always-visible Toggle Pill
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                onClick = { bottomBarExpanded = !bottomBarExpanded },
                shape = RoundedCornerShape(999.dp),
                color = SlateSurface.copy(alpha = 0.94f),
                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                tonalElevation = 6.dp,
                modifier = Modifier
                    .then(if (!bottomBarExpanded) Modifier.navigationBarsPadding() else Modifier)
                    .padding(bottom = if (bottomBarExpanded) 6.dp else 10.dp)
                    .testTag("toggle_bottom_menu_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (bottomBarExpanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                        contentDescription = if (bottomBarExpanded) "Ocultar menú inferior" else "Mostrar menú inferior",
                        tint = RadarGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (bottomBarExpanded) "Ocultar menú" else "Mostrar menú",
                        style = MaterialTheme.typography.labelMedium,
                        color = IceText
                    )
                }
            }

            AnimatedVisibility(
                visible = bottomBarExpanded,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                    color = SlateSurface.copy(alpha = 0.96f),
                    tonalElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (match.phase == GamePhase.FINISHED) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Filled.EmojiEvents, contentDescription = null, tint = SignalAmber, modifier = Modifier.size(28.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = match.winner.label.ifBlank { "Partida terminada" },
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = IceText
                                    )
                                    Text("Todos los jugadores revelados en el mapa", style = MaterialTheme.typography.bodyMedium, color = MutedSlateText)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (state.amIAdmin) {
                                    Button(onClick = onRestartLobby, modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Revancha")
                                    }
                                }
                                OutlinedButton(onClick = onLeave, modifier = Modifier.weight(1f)) {
                                    Text("Salir al inicio")
                                }
                                Surface(shape = CircleShape, color = SkyCyan.copy(alpha = 0.22f)) {
                                    IconButton(onClick = onOpenChat) {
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
                                }
                            }
                        } else {
                            val canUseAlarmSetting = me != null &&
                                me.role == PlayerRole.HUNTER &&
                                match.rules.soundPowerUpEnabled &&
                                match.rules.soundPowerUpUsesPerHunter > 0 &&
                                match.phase == GamePhase.SEEKING
                            val unlockRemaining = (match.rules.soundPowerUpUnlockAfterSeconds - match.seekingElapsedSeconds).coerceAtLeast(0)
                            val alarmLocked = unlockRemaining > 0
                            val alarmReady = me != null && !alarmLocked && me.powerUpUsesLeft > 0

                            // Live Walkie-Talkie Push-to-Talk right on the radar screen
                            WalkieTalkieStrip(
                                channel = state.walkieChannel,
                                myRole = state.myRole,
                                isTransmitting = state.isTransmittingLive,
                                micLevel = state.liveMicLevel,
                                liveSpeaker = null, // already shown in top HUD banner
                                onChannelChange = onWalkieChannelChange,
                                onStartTalk = onStartLiveTalk,
                                onStopTalk = onStopLiveTalk,
                                showChannelToggle = true
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Roster & admin controls button
                                OutlinedButton(
                                    onClick = { showRosterSheet = true },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("open_roster_button")
                                ) {
                                    Icon(Icons.Filled.Group, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Jugadores")
                                }

                                // Share GPS ping (remote mode without shared Wi-Fi)
                                OutlinedButton(
                                    onClick = { pingLinkToShare = onBuildPingLink() },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.ShareLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Enviar GPS")
                                }

                                // Chat (Text & Voice, General & Team)
                                Surface(
                                    shape = CircleShape,
                                    color = SkyCyan.copy(alpha = 0.22f)
                                ) {
                                    IconButton(
                                        onClick = onOpenChat,
                                        modifier = Modifier.testTag("open_chat_button")
                                    ) {
                                        BadgedBox(
                                            badge = {
                                                if (state.unreadChatCount > 0) {
                                                    Badge(containerColor = HunterCoral) {
                                                        Text("${state.unreadChatCount.coerceAtMost(99)}")
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Filled.Forum,
                                                contentDescription = "Abrir chat de texto y voz",
                                                tint = SkyCyan
                                            )
                                        }
                                    }
                                }

                                // Loud Alarm Power-up button (only for hunters when enabled and >0 uses during SEEKING)
                                if (canUseAlarmSetting && me != null) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (alarmReady) HunterCoralContainer else SlateSurfaceHigh
                                    ) {
                                        IconButton(
                                            onClick = onTriggerSoundAlarm,
                                            enabled = alarmReady,
                                            modifier = Modifier.testTag("alarm_powerup_button")
                                        ) {
                                            Icon(
                                                imageVector = if (alarmLocked) Icons.Filled.Lock else Icons.Filled.NotificationsActive,
                                                contentDescription = when {
                                                    alarmLocked -> "Alarma disponible en ${GeoMath.formatClock(unlockRemaining)}"
                                                    me.powerUpUsesLeft <= 0 -> "Alarma sin usos"
                                                    else -> "Activar alarma sonora (${me.powerUpUsesLeft} usos)"
                                                },
                                                tint = if (alarmReady) SignalAmber else MutedSlateText
                                            )
                                        }
                                    }
                                }
                            }

                            // Power-up status label for hunters
                            if (canUseAlarmSetting && me != null) {
                                Text(
                                    text = when {
                                        alarmLocked -> "Alarma disponible en ${GeoMath.formatClock(unlockRemaining)}"
                                        me.powerUpUsesLeft <= 0 -> "Alarma sin usos"
                                        else -> "Power-up Alarma Sonora disponible: ${me.powerUpUsesLeft} uso(s)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (alarmReady) SignalAmber else MutedSlateText,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                )
                            }

                            // Hider self-found button
                            if (me != null && me.role == PlayerRole.HIDER && !me.found) {
                                Button(
                                    onClick = { onMarkFound(me.id, true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = HunterCoral, contentColor = IceText),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("mark_self_found_button")
                                ) {
                                    Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Me han encontrado")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Roster, Admin Controls & Remote Ping Import Sheet
    if (showRosterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showRosterSheet = false },
            containerColor = SlateSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Control de partida", style = MaterialTheme.typography.headlineSmall, color = IceText)
                    TextButton(onClick = { showInviteQr = true }) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (match.phase == GamePhase.LOBBY) "QR sala" else "QR reconexión")
                    }
                }
                if (match.phase != GamePhase.LOBBY) {
                    Text(
                        text = "Partida cerrada: no se admiten nuevos jugadores (solo reconexión).",
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalAmber
                    )
                }

                // Player list with "Encontrado" toggles (no distance leak to hunters outside reveal!)
                match.players.forEach { player ->
                    val canShowDist = player.id != state.playerId &&
                        myLoc != null &&
                        player.location != null &&
                        !player.locationHidden &&
                        (match.revealActive || match.phase == GamePhase.FINISHED || player.role == PlayerRole.HUNTER || state.myRole == PlayerRole.HIDER)
                    val dist = if (canShowDist) {
                        GeoMath.formatDistance(GeoMath.distanceMeters(myLoc!!, player.location!!))
                    } else null
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SlateSurfaceHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            player.found -> MutedSlateText
                                            player.separatedFromHunters -> SignalAmber
                                            player.role == PlayerRole.HUNTER -> HunterCoral
                                            player.outOfZone -> SignalAmber
                                            else -> RadarGreen
                                        }
                                    )
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(player.name, style = MaterialTheme.typography.titleMedium, color = IceText)
                                val playerInMeeting = match.area.meetingZoneEnabled &&
                                    meetingPt != null &&
                                    player.location != null &&
                                    !player.locationHidden &&
                                    GeoMath.distanceMeters(player.location, meetingPt) <= match.area.meetingRadiusMeters &&
                                    (player.found || match.phase == GamePhase.FINISHED)
                                Text(
                                    text = buildString {
                                        append(player.role.label)
                                        if (playerInMeeting) append(" · En reunión")
                                        else if (player.found) append(" · Encontrado")
                                        else if (player.separatedFromHunters) append(" · Separado (${GeoMath.formatDistance(player.maxHunterDistanceMeters)})")
                                        else if (player.outOfZone) append(" · Fuera de zona")
                                        if (dist != null) append(" · $dist")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when {
                                        playerInMeeting -> SkyCyan
                                        player.outOfZone || player.separatedFromHunters -> SignalAmber
                                        else -> MutedSlateText
                                    }
                                )
                            }
                            if (player.role == PlayerRole.HIDER && state.myRole == PlayerRole.HUNTER) {
                                IconButton(onClick = { onMarkFound(player.id, !player.found) }) {
                                    Icon(
                                        Icons.Filled.CheckCircle,
                                        contentDescription = if (player.found) "Desmarcar encontrado" else "Marcar encontrado",
                                        tint = if (player.found) RadarGreen else MutedSlateText
                                    )
                                }
                            }
                        }
                    }
                }

                // Import remote position QR/link (for city-wide play without shared Wi-Fi)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ObsidianBg,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Importar posición remota (QR/Enlace)", style = MaterialTheme.typography.titleMedium, color = IceText)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = manualPingInput,
                                onValueChange = { manualPingInput = it },
                                placeholder = { Text("escondite://ping?...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                showRosterSheet = false
                                onScanPingQr()
                            }) {
                                Icon(Icons.Filled.QrCodeScanner, contentDescription = "Escanear QR de posición", tint = RadarGreen)
                            }
                        }
                        Button(
                            onClick = {
                                if (onImportPingLink(manualPingInput)) manualPingInput = ""
                            },
                            enabled = manualPingInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Actualizar posición en el radar")
                        }
                    }
                }

                // Admin match lifecycle actions
                if (state.amIAdmin) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onTogglePause, modifier = Modifier.weight(1f)) {
                            Icon(
                                if (match.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (match.isPaused) "Reanudar" else "Pausar")
                        }
                        OutlinedButton(
                            onClick = {
                                showRosterSheet = false
                                onFinishMatch()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Terminar", color = HunterCoral)
                        }
                    }
                }
                TextButton(
                    onClick = {
                        showRosterSheet = false
                        onLeave()
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Abandonar partida", color = MutedSlateText)
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    if (showInviteQr) {
        JoinQrShareDialog(
            hostIp = match.hostIp,
            hostPort = match.hostPort,
            roomCode = match.roomCode,
            onDismiss = { showInviteQr = false }
        )
    }

    pingLinkToShare?.let { link ->
        PingQrShareDialog(
            pingLink = link,
            playerName = state.playerName.ifBlank { "Jugador" },
            onDismiss = { pingLinkToShare = null }
        )
    }
}
