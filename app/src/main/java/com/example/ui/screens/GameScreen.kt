package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ControlPointDuplicate
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.ShareLocation
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geo.GeoMath
import com.example.geo.OsmTileCache
import com.example.model.AreaType
import com.example.model.ChatChannel
import com.example.model.GamePhase
import com.example.model.PlayerRole
import com.example.model.ShopItemType
import com.example.ui.components.JoinQrShareDialog
import com.example.ui.components.LiveSpeakerBanner
import com.example.ui.components.PingQrShareDialog
import com.example.ui.components.ProximityCompassOverlay
import com.example.ui.components.TacticalMapRadar
import com.example.ui.components.TacticalShopSheet
import com.example.ui.components.WalkieTalkieStrip
import com.example.ui.theme.AppPalette
import com.example.ui.theme.JetBrainsMonoFamily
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
    onToggleVoiceAnnouncements: () -> Unit = {},
    onWalkieVolumeChange: (Float) -> Unit = {},
    onTriggerCompass: () -> Unit = {},
    onDismissCompass: () -> Unit = {},
    onTriggerMultiClone: () -> Unit = {},
    onOpenShop: () -> Unit = {},
    onDismissShop: () -> Unit = {},
    onBuyShopItem: (ShopItemType) -> Unit = {},
    onCollectNearbyCoin: () -> Unit = {},
    onToggleTheme: () -> Unit = {},
    onSelectLocalPlayer: (String) -> Unit = {}
) {
    BackHandler { /* Prevent accidental exit during live match; use menu sheet */ }
    val palette = AppPalette.current
    val context = LocalContext.current
    val match = state.match ?: return
    val me = state.myPlayer
    val myLoc = state.myFix?.point
    val streetInfo = state.streetAccessibility?.takeIf { it.verifiedFromOsm }
    val maxInnerOverride = streetInfo?.safeMaxInnerRadiusMeters

    val isOutOfZone = remember(myLoc, match.area, match.shrinkProgress, match.invertedShrinkActive, maxInnerOverride) {
        myLoc != null && !GeoMath.isInsideArea(myLoc, match.area, match.shrinkProgress, match.invertedShrinkActive, maxInnerOverride)
    }
    val distOutside = remember(myLoc, match.area, match.shrinkProgress, match.invertedShrinkActive, maxInnerOverride) {
        if (myLoc != null && isOutOfZone) {
            GeoMath.distanceToAreaBoundaryMeters(myLoc, match.area, match.shrinkProgress, match.invertedShrinkActive, maxInnerOverride)
        } else 0.0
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

    // Power-up availability calculations
    val canUseAlarmSetting = me != null &&
        me.role == PlayerRole.HUNTER &&
        match.rules.soundPowerUpEnabled &&
        match.rules.soundPowerUpUsesPerHunter > 0 &&
        match.phase == GamePhase.SEEKING
    val unlockRemaining = (match.rules.soundPowerUpUnlockAfterSeconds - match.seekingElapsedSeconds).coerceAtLeast(0)
    val alarmLocked = unlockRemaining > 0
    val alarmReady = me != null && !alarmLocked && me.powerUpUsesLeft > 0

    val canShowCompassSetting = me != null &&
        me.role == PlayerRole.HUNTER &&
        match.rules.compassPowerUpEnabled &&
        match.rules.compassPowerUpUsesPerHunter > 0 &&
        match.phase == GamePhase.SEEKING
    val compassWindowOpen = match.isCompassWindowOpen
    val compassReady = me != null &&
        compassWindowOpen &&
        me.compassUsesLeft > 0 &&
        !state.compassActive

    val canShowMultiClone = me != null &&
        me.role == PlayerRole.HIDER &&
        !me.found &&
        match.phase == GamePhase.SEEKING &&
        match.rules.multiCloneEnabled &&
        match.rules.multiCloneUsesPerHider > 0
    val cloneUnlockRemaining = (match.rules.multiCloneUnlockAfterSeconds - match.seekingElapsedSeconds).coerceAtLeast(0)
    val cloneLocked = cloneUnlockRemaining > 0
    val nowMs = System.currentTimeMillis()
    val cloneActiveSec = if (state.myMultiCloneActiveUntilMs > nowMs) {
        ((state.myMultiCloneActiveUntilMs - nowMs) / 1000L).toInt().coerceAtLeast(1)
    } else 0
    val cloneReady = me != null && !cloneLocked && !me.multiCloneArmed && cloneActiveSec == 0 && me.multiCloneUsesLeft > 0
    val showShopSide = match.rules.coinsShopEnabled && match.phase == GamePhase.SEEKING

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed live Tactical Relief Radar / Map
        TacticalMapRadar(
            area = match.area,
            shrinkProgress = match.shrinkProgress,
            players = match.players,
            myPlayerId = state.effectivePlayerId,
            myRole = state.myRole,
            myLocation = myLoc,
            revealActive = match.revealActive || match.phase == GamePhase.FINISHED,
            isAdminOrLobby = match.phase == GamePhase.FINISHED,
            tileCache = tileCache,
            initialZoom = if (match.area.type == AreaType.CITY) 15 else 16,
            hunterSeparationEnabled = match.rules.hunterSeparationEnabled,
            maxHunterSeparationMeters = match.rules.maxHunterSeparationMeters,
            stealthZoneActive = match.stealthZoneActive,
            stealthZoneCenter = match.stealthZoneCenter,
            stealthZoneRadiusMeters = match.stealthZoneRadiusMeters,
            decoyBursts = match.decoyBursts,
            invertedShrinkActive = match.invertedShrinkActive,
            invertedMaxInnerOverrideMeters = maxInnerOverride,
            coins = match.mapCoins,
            radarBlackoutActive = match.isRadarBlackoutActive,
            bottomOverlayPadding = if (bottomBarExpanded) 232.dp else 72.dp,
            topOverlayPadding = 116.dp,
            modifier = Modifier.fillMaxSize()
        )

        // Floating Top Island + Alerts + Side Power-Up Rails
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Tactical Island
            val islandBorderColor by animateColorAsState(
                targetValue = when {
                    match.isRadarBlackoutActive -> palette.cyan
                    match.revealActive -> palette.coral
                    match.phase == GamePhase.HIDING -> palette.amber
                    else -> palette.outline
                },
                label = "island_border"
            )
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.surface.copy(alpha = if (palette.isDark) 0.92f else 0.96f),
                border = BorderStroke(1.dp, islandBorderColor),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val blackoutSec = if (match.isRadarBlackoutActive) {
                            ((match.radarBlackoutUntilMs - nowMs).coerceAtLeast(0L) / 1000L)
                        } else 0L
                        val phaseLabel = when {
                            match.phase == GamePhase.FINISHED -> "FINALIZADA"
                            match.isRadarBlackoutActive -> "APAGÓN · ${blackoutSec}s"
                            match.revealActive -> "RADAR · ${match.revealRemainingSeconds}s"
                            match.phase == GamePhase.HIDING -> "ESCONDITE"
                            match.isPaused -> "EN PAUSA"
                            else -> "BÚSQUEDA"
                        }
                        val phaseColor = when {
                            match.isRadarBlackoutActive -> palette.cyan
                            match.revealActive -> palette.coral
                            match.phase == GamePhase.HIDING -> palette.amber
                            else -> palette.green
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(phaseColor)
                            )
                            Text(
                                text = phaseLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = phaseColor
                            )
                        }
                        Text(
                            text = GeoMath.formatClock(match.phaseRemainingSeconds),
                            style = MaterialTheme.typography.headlineLarge.copy(fontFamily = JetBrainsMonoFamily),
                            color = palette.text
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            Text(
                                text = "${match.activeHidersCount}/${match.totalHidersCount} ocultos",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.green
                            )
                            val sub = when {
                                match.phase == GamePhase.HIDING -> "Escondiéndose"
                                match.isRadarBlackoutActive -> "Radar bloqueado"
                                match.phase == GamePhase.SEEKING && !match.revealActive ->
                                    "Radar: ${GeoMath.formatClock(match.nextRevealInSeconds)}"
                                match.phase == GamePhase.SEEKING && match.revealActive ->
                                    "En tiempo real"
                                else -> match.winner.label
                            }
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                        }
                        IconButton(
                            onClick = onToggleTheme,
                            modifier = Modifier.testTag("game_theme_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (palette.isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = if (palette.isDark) "Cambiar a tema claro" else "Cambiar a tema oscuro",
                                tint = palette.amber,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = onToggleVoiceAnnouncements,
                            modifier = Modifier.testTag("toggle_narrator_voice_button")
                        ) {
                            Icon(
                                imageVector = if (state.voiceAnnouncementsEnabled) {
                                    Icons.AutoMirrored.Rounded.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Rounded.VolumeOff
                                },
                                contentDescription = if (state.voiceAnnouncementsEnabled) {
                                    "Silenciar narrador Hugo"
                                } else {
                                    "Activar narrador Hugo"
                                },
                                tint = if (state.voiceAnnouncementsEnabled) palette.green else palette.textMuted,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }
            }

            // Local companion player switcher (only shown when >1 person plays on this phone)
            if (state.myLocalPlayers.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.myLocalPlayers.forEach { localP ->
                        val selected = localP.id == state.effectivePlayerId
                        val roleAccent = if (localP.role == PlayerRole.HUNTER) palette.coral else palette.green
                        Surface(
                            onClick = { onSelectLocalPlayer(localP.id) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) roleAccent.copy(alpha = 0.22f) else palette.surface.copy(alpha = 0.90f),
                            border = BorderStroke(1.dp, if (selected) roleAccent else palette.outline),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("local_player_switch_${localP.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = roleAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${localP.name}${if (localP.found) " ✓" else ""}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
                                    color = if (selected) roleAccent else palette.text
                                )
                            }
                        }
                    }
                }
            }

            // Compact Event Pills Row (Shrink radius, Street verification, Flash, Blackout, Stealth)
            val showShrinkPill = match.effectiveShrinkActive && match.phase == GamePhase.SEEKING
            val showFlashPill = match.lastFlashShrinkId > 0L && match.effectiveShrinkActive && match.phase == GamePhase.SEEKING
            val showStealthPill = match.stealthZoneActive && match.phase == GamePhase.SEEKING
            if (showShrinkPill || showFlashPill || showStealthPill || match.isRadarBlackoutActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showShrinkPill) {
                        val info = if (match.invertedShrinkActive) {
                            val innerRadius = GeoMath.invertedInnerCircle(match.area, match.shrinkProgress, maxInnerOverride)?.second ?: 0.0
                            "Anillo prohibido: ${GeoMath.formatDistance(innerRadius)}"
                        } else {
                            when (match.area.type) {
                                AreaType.CIRCLE -> "Zona: ${GeoMath.formatDistance(GeoMath.currentCircleRadiusMeters(match.area, match.shrinkProgress))}"
                                AreaType.CUSTOM -> "Zona: ${((1.0 - (1.0 - match.area.customFinalScale) * GeoMath.effectiveShrinkProgress(match.area, match.shrinkProgress)) * 100).toInt()}%"
                                AreaType.CITY -> ""
                            }
                        }
                        EventPill(
                            text = info,
                            color = if (match.invertedShrinkActive) palette.coral else palette.amber,
                            icon = if (match.invertedShrinkActive) Icons.Rounded.Route else null
                        )
                        if (match.invertedShrinkActive && streetInfo != null) {
                            EventPill(
                                text = "Calles verificadas",
                                color = palette.green,
                                icon = Icons.Rounded.Route
                            )
                        }
                    }
                    if (showFlashPill) {
                        EventPill(
                            text = "Cierre Relámpago",
                            color = palette.flashOrange,
                            icon = Icons.Rounded.Bolt
                        )
                    }
                    if (match.isRadarBlackoutActive) {
                        EventPill(
                            text = "Apagón de Radar",
                            color = palette.cyan,
                            icon = Icons.Rounded.WifiOff
                        )
                    }
                    if (showStealthPill) {
                        val shieldedMe = me?.role == PlayerRole.HIDER && state.amIInStealthZone && !me.found
                        EventPill(
                            text = if (shieldedMe) "Invisible en Sigilo" else "Círculo de Sigilo",
                            color = palette.violet,
                            icon = Icons.Rounded.Shield,
                            filled = shieldedMe
                        )
                    }
                }
            }

            // Live incoming walkie-talkie speaker banner
            AnimatedVisibility(
                visible = state.displayActiveSpeaker != null,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 }
            ) {
                LiveSpeakerBanner(speaker = state.displayActiveSpeaker)
            }

            // Critical alerts (separation / out-of-zone / meeting zone)
            val showSeparationAlert = me != null &&
                me.role == PlayerRole.HUNTER &&
                me.separatedFromHunters &&
                match.rules.hunterSeparationEnabled &&
                match.phase != GamePhase.FINISHED
            AnimatedVisibility(visible = showSeparationAlert, enter = fadeIn(), exit = fadeOut()) {
                AlertBanner(
                    text = "Cazadores separados (${GeoMath.formatDistance(me?.maxHunterDistanceMeters ?: 0.0)} / máx. ${match.rules.maxHunterSeparationMeters.toInt()} m)",
                    bg = palette.amber,
                    fg = if (palette.isDark) Color(0xFF1A1200) else Color.White,
                    icon = Icons.Rounded.Warning
                )
            }

            AnimatedVisibility(visible = isOutOfZone && match.phase != GamePhase.FINISHED, enter = fadeIn(), exit = fadeOut()) {
                AlertBanner(
                    text = if (state.outOfZoneInnerRing) {
                        "¡Sal del círculo interior prohibido! (${GeoMath.formatDistance(distOutside)})"
                    } else {
                        "¡Fuera de la zona segura! Regresa (${GeoMath.formatDistance(distOutside)})"
                    },
                    bg = palette.coral,
                    fg = Color.White,
                    icon = Icons.Rounded.Warning
                )
            }

            val mustGoToMeeting = match.area.meetingZoneEnabled &&
                meetingPt != null &&
                ((me?.found == true) || match.phase == GamePhase.FINISHED)
            AnimatedVisibility(visible = mustGoToMeeting, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (inMeetingZone) palette.green else palette.cyan,
                    shadowElevation = 4.dp,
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
                            Icon(Icons.Rounded.DirectionsWalk, contentDescription = null, tint = Color.White)
                            Column {
                                Text(
                                    text = if (inMeetingZone) "En ${match.area.meetingLabel}" else "Ve a ${match.area.meetingLabel}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                                if (!inMeetingZone && meetingDist != null) {
                                    Text(
                                        text = "${GeoMath.formatDistance(meetingDist)} ($meetingBearing)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.9f)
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
                                Text("Cómo ir", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Nearby Coin Quick-Collect Banner
            val nearbyCoin = state.nearbyCoin
            AnimatedVisibility(
                visible = nearbyCoin != null && match.rules.coinsShopEnabled && match.phase == GamePhase.SEEKING,
                enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(),
                exit = scaleOut() + fadeOut()
            ) {
                val distToCoin = if (myLoc != null && nearbyCoin != null) {
                    GeoMath.formatDistance(GeoMath.distanceMeters(myLoc, nearbyCoin.location))
                } else ""
                Surface(
                    onClick = onCollectNearbyCoin,
                    shape = RoundedCornerShape(14.dp),
                    color = palette.gold,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("collect_coin_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MonetizationOn,
                            contentDescription = "Recoger moneda cercana",
                            tint = if (palette.isDark) Color(0xFF1A1400) else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (distToCoin.isNotBlank()) "Recoger moneda ($distToCoin)" else "Recoger moneda",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = if (palette.isDark) Color(0xFF1A1400) else Color.White
                        )
                    }
                }
            }

            // Proximity gyroscope compass overlay (hunters only)
            AnimatedVisibility(
                visible = state.compassActive && me?.role == PlayerRole.HUNTER && match.phase == GamePhase.SEEKING,
                enter = slideInVertically { -it / 2 } + fadeIn(),
                exit = slideOutVertically { -it / 2 } + fadeOut()
            ) {
                ProximityCompassOverlay(
                    azimuthDeg = state.compassAzimuthDeg,
                    targetBearingDeg = state.compassTargetBearingDeg,
                    targetDistanceMeters = state.compassTargetDistanceMeters,
                    remainingSeconds = state.compassRemainingSeconds,
                    sensorAvailable = state.compassSensorAvailable,
                    onDismiss = onDismissCompass
                )
            }

            // Lateral Floating Power-Up Rails directly underneath the top island (separated from Chat!)
            if (match.phase == GamePhase.SEEKING && !state.compassActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    // LEFT RAIL: Tactical Shop + Hider Multi-Clone GPS
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        AnimatedVisibility(
                            visible = showShopSide,
                            enter = slideInHorizontally { -it } + fadeIn(),
                            exit = slideOutHorizontally { -it } + fadeOut()
                        ) {
                            SidePowerUpButton(
                                icon = Icons.Rounded.MonetizationOn,
                                label = "${me?.coins ?: 0}",
                                contentDescription = "Abrir tienda táctica",
                                accent = palette.gold,
                                enabled = true,
                                active = state.isShopOpen,
                                badgeText = null,
                                testTag = "open_shop_button",
                                onClick = onOpenShop
                            )
                        }
                        AnimatedVisibility(
                            visible = canShowMultiClone && me != null,
                            enter = slideInHorizontally { -it } + fadeIn(),
                            exit = slideOutHorizontally { -it } + fadeOut()
                        ) {
                            SidePowerUpButton(
                                icon = if (cloneLocked) Icons.Rounded.Lock else Icons.Rounded.ControlPointDuplicate,
                                label = when {
                                    cloneActiveSec > 0 -> "${cloneActiveSec}s"
                                    me?.multiCloneArmed == true -> "Listo"
                                    cloneLocked -> GeoMath.formatClock(cloneUnlockRemaining)
                                    else -> "Clon"
                                },
                                contentDescription = when {
                                    cloneActiveSec > 0 -> "Multiclón GPS activo (${cloneActiveSec}s)"
                                    me?.multiCloneArmed == true -> "Multiclón GPS armado para el próximo radar"
                                    cloneLocked -> "Multiclón GPS disponible en ${GeoMath.formatClock(cloneUnlockRemaining)}"
                                    (me?.multiCloneUsesLeft ?: 0) <= 0 -> "Multiclón GPS sin usos"
                                    else -> "Activar Multiclón GPS (${me?.multiCloneUsesLeft} usos)"
                                },
                                accent = palette.green,
                                enabled = cloneReady,
                                active = cloneActiveSec > 0 || me?.multiCloneArmed == true,
                                badgeText = if (!cloneLocked && cloneActiveSec == 0) "${me?.multiCloneUsesLeft ?: 0}" else null,
                                testTag = "multiclone_powerup_button",
                                onClick = onTriggerMultiClone
                            )
                        }
                    }

                    // RIGHT RAIL: Hunter Compass + Hunter Sound Alarm
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        AnimatedVisibility(
                            visible = canShowCompassSetting && me != null,
                            enter = slideInHorizontally { it } + fadeIn(),
                            exit = slideOutHorizontally { it } + fadeOut()
                        ) {
                            SidePowerUpButton(
                                icon = if (!compassWindowOpen) Icons.Rounded.Lock else Icons.Rounded.Explore,
                                label = when {
                                    state.compassActive -> "${state.compassRemainingSeconds}s"
                                    !compassWindowOpen -> ">2/3"
                                    else -> "Brújula"
                                },
                                contentDescription = when {
                                    state.compassActive -> "Brújula activa"
                                    !compassWindowOpen -> "Brújula bloqueada tras 2/3 de partida"
                                    (me?.compassUsesLeft ?: 0) <= 0 -> "Brújula sin usos"
                                    else -> "Activar Brújula de Proximidad (${me?.compassUsesLeft} usos)"
                                },
                                accent = palette.cyan,
                                enabled = compassReady,
                                active = state.compassActive,
                                badgeText = if (compassWindowOpen) "${me?.compassUsesLeft ?: 0}" else null,
                                testTag = "compass_powerup_button",
                                onClick = onTriggerCompass
                            )
                        }
                        AnimatedVisibility(
                            visible = canUseAlarmSetting && me != null,
                            enter = slideInHorizontally { it } + fadeIn(),
                            exit = slideOutHorizontally { it } + fadeOut()
                        ) {
                            SidePowerUpButton(
                                icon = if (alarmLocked) Icons.Rounded.Lock else Icons.Rounded.NotificationsActive,
                                label = if (alarmLocked) GeoMath.formatClock(unlockRemaining) else "Alarma",
                                contentDescription = when {
                                    alarmLocked -> "Alarma disponible en ${GeoMath.formatClock(unlockRemaining)}"
                                    (me?.powerUpUsesLeft ?: 0) <= 0 -> "Alarma sin usos"
                                    else -> "Activar alarma sonora (${me?.powerUpUsesLeft} usos)"
                                },
                                accent = palette.amber,
                                enabled = alarmReady,
                                active = false,
                                badgeText = if (!alarmLocked) "${me?.powerUpUsesLeft ?: 0}" else null,
                                testTag = "alarm_powerup_button",
                                onClick = onTriggerSoundAlarm
                            )
                        }
                    }
                }
            }
        }

        // Collapsible Bottom Bar (Walkie-Talkie + Roster + GPS + Chat — NO power-ups crammed here!)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                onClick = { bottomBarExpanded = !bottomBarExpanded },
                shape = RoundedCornerShape(999.dp),
                color = palette.surface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, palette.outline),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .then(if (!bottomBarExpanded) Modifier.navigationBarsPadding() else Modifier)
                    .padding(bottom = if (bottomBarExpanded) 6.dp else 10.dp)
                    .testTag("toggle_bottom_menu_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (bottomBarExpanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                        contentDescription = if (bottomBarExpanded) "Ocultar panel inferior" else "Mostrar panel inferior",
                        tint = palette.green,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (bottomBarExpanded) "Ocultar panel" else "Walkie y chat",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.text
                    )
                }
            }

            AnimatedVisibility(
                visible = bottomBarExpanded,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    color = palette.surface.copy(alpha = if (palette.isDark) 0.96f else 0.98f),
                    border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.6f)),
                    shadowElevation = 12.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (match.phase == GamePhase.FINISHED) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.EmojiEvents, contentDescription = null, tint = palette.amber, modifier = Modifier.size(30.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = match.winner.label.ifBlank { "Partida terminada" },
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = palette.text
                                    )
                                    Text("Todos los jugadores revelados en el mapa", style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (state.amIAdmin) {
                                    Button(
                                        onClick = onRestartLobby,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.green, contentColor = palette.onGreen),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Revancha")
                                    }
                                }
                                OutlinedButton(
                                    onClick = onLeave,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Text("Inicio", color = palette.text)
                                }
                                Surface(shape = CircleShape, color = palette.cyan.copy(alpha = 0.18f)) {
                                    IconButton(onClick = onOpenChat) {
                                        BadgedBox(
                                            badge = {
                                                if (state.unreadChatCount > 0) {
                                                    Badge(containerColor = palette.coral) {
                                                        Text("${state.unreadChatCount.coerceAtMost(99)}", color = Color.White)
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Rounded.Forum, contentDescription = "Abrir chat", tint = palette.cyan)
                                        }
                                    }
                                }
                            }
                        } else {
                            WalkieTalkieStrip(
                                channel = state.walkieChannel,
                                myRole = state.myRole,
                                isTransmitting = state.isTransmittingLive,
                                micLevel = state.liveMicLevel,
                                liveSpeaker = null,
                                onChannelChange = onWalkieChannelChange,
                                onStartTalk = onStartLiveTalk,
                                onStopTalk = onStopLiveTalk,
                                volume = state.walkieVolume,
                                onVolumeChange = onWalkieVolumeChange,
                                busyByOther = state.busySpeakerFor(state.walkieChannel),
                                showChannelToggle = true
                            )

                            // Clean, spacious primary action bar (NO power-ups crowded next to Chat!)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { showRosterSheet = true },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, palette.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("open_roster_button")
                                ) {
                                    Icon(Icons.Rounded.Group, contentDescription = null, tint = palette.text, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Jugadores", color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                OutlinedButton(
                                    onClick = { pingLinkToShare = onBuildPingLink() },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, palette.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Rounded.ShareLocation, contentDescription = null, tint = palette.text, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Enviar GPS", color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                Surface(
                                    shape = CircleShape,
                                    color = palette.cyan.copy(alpha = 0.18f),
                                    border = BorderStroke(1.dp, palette.cyan.copy(alpha = 0.45f))
                                ) {
                                    IconButton(
                                        onClick = onOpenChat,
                                        modifier = Modifier.testTag("open_chat_button")
                                    ) {
                                        BadgedBox(
                                            badge = {
                                                if (state.unreadChatCount > 0) {
                                                    Badge(containerColor = palette.coral) {
                                                        Text("${state.unreadChatCount.coerceAtMost(99)}", color = Color.White)
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Rounded.Forum,
                                                contentDescription = "Abrir chat de texto y voz",
                                                tint = palette.cyan
                                            )
                                        }
                                    }
                                }
                            }

                            if (me != null && me.role == PlayerRole.HIDER && !me.found) {
                                Button(
                                    onClick = { onMarkFound(me.id, true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.coral, contentColor = Color.White),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("mark_self_found_button")
                                ) {
                                    Icon(Icons.Rounded.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (state.myLocalPlayers.size > 1) "Han encontrado a ${me.name}" else "Me han encontrado",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Roster, Admin Controls & Remote Ping Sheet
    if (showRosterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showRosterSheet = false },
            containerColor = palette.surface,
            contentColor = palette.text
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
                    Text("Control de partida", style = MaterialTheme.typography.headlineSmall, color = palette.text)
                    TextButton(onClick = { showInviteQr = true }) {
                        Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = palette.green, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (match.phase == GamePhase.LOBBY) "QR sala" else "QR reconexión", color = palette.green)
                    }
                }

                if (state.myLocalPlayers.size > 1) {
                    Text("Jugadores en este móvil", style = MaterialTheme.typography.labelLarge, color = palette.cyan)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.myLocalPlayers.forEach { lp ->
                            FilterChip(
                                selected = lp.id == state.effectivePlayerId,
                                onClick = { onSelectLocalPlayer(lp.id) },
                                label = { Text("${lp.name} (${lp.role.label})") }
                            )
                        }
                    }
                }

                match.players.forEach { player ->
                    val shieldedFromHunter = match.stealthZoneActive &&
                        player.inStealthZone &&
                        player.role == PlayerRole.HIDER &&
                        !player.found &&
                        state.myRole == PlayerRole.HUNTER &&
                        match.phase != GamePhase.FINISHED
                    val canShowDist = player.id != state.effectivePlayerId &&
                        myLoc != null &&
                        player.location != null &&
                        !player.locationHidden &&
                        !shieldedFromHunter &&
                        (match.revealActive || match.phase == GamePhase.FINISHED || player.role == PlayerRole.HUNTER || state.myRole == PlayerRole.HIDER)
                    val dist = if (canShowDist) {
                        GeoMath.formatDistance(GeoMath.distanceMeters(myLoc!!, player.location!!))
                    } else null
                    val isMineOnDevice = player.id == state.playerId || player.id.startsWith("${state.playerId}_c")

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surfaceHigh,
                        border = BorderStroke(1.dp, if (isMineOnDevice) palette.cyan.copy(alpha = 0.4f) else palette.outline.copy(alpha = 0.5f)),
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
                                            player.found -> palette.textMuted
                                            player.separatedFromHunters -> palette.amber
                                            player.role == PlayerRole.HUNTER -> palette.coral
                                            player.outOfZone -> palette.amber
                                            else -> palette.green
                                        }
                                    )
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = player.name + if (player.id.startsWith("${state.playerId}_c")) " (este móvil)" else "",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.text
                                )
                                Text(
                                    text = buildString {
                                        append(player.role.label)
                                        if (match.rules.coinsShopEnabled) append(" · ${player.coins} ¢")
                                        if (player.found) append(" · Encontrado")
                                        else if (player.separatedFromHunters) append(" · Separado")
                                        else if (player.outOfZone) append(" · Fuera de zona")
                                        if (dist != null) append(" · $dist")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (player.outOfZone || player.separatedFromHunters) palette.amber else palette.textMuted
                                )
                            }
                            if (player.role == PlayerRole.HIDER && (state.myRole == PlayerRole.HUNTER || isMineOnDevice)) {
                                IconButton(onClick = { onMarkFound(player.id, !player.found) }) {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = if (player.found) "Desmarcar encontrado" else "Marcar encontrado",
                                        tint = if (player.found) palette.green else palette.textMuted
                                    )
                                }
                            }
                        }
                    }
                }

                // Import remote position QR/link
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.bg,
                    border = BorderStroke(1.dp, palette.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Importar posición remota (QR/Enlace)", style = MaterialTheme.typography.titleMedium, color = palette.text)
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
                                Icon(Icons.Rounded.QrCodeScanner, contentDescription = "Escanear QR de posición", tint = palette.green)
                            }
                        }
                        Button(
                            onClick = {
                                if (onImportPingLink(manualPingInput)) manualPingInput = ""
                            },
                            enabled = manualPingInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.green, contentColor = palette.onGreen),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text("Actualizar posición")
                        }
                    }
                }

                if (state.amIAdmin) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onTogglePause, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Icon(
                                if (match.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = null,
                                tint = palette.text,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (match.isPaused) "Reanudar" else "Pausar", color = palette.text)
                        }
                        OutlinedButton(
                            onClick = {
                                showRosterSheet = false
                                onFinishMatch()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("Terminar", color = palette.coral)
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
                    Text("Abandonar partida", color = palette.textMuted)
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
            playerName = me?.name ?: state.playerName.ifBlank { "Jugador" },
            onDismiss = { pingLinkToShare = null }
        )
    }

    if (state.isShopOpen) {
        TacticalShopSheet(
            coins = me?.coins ?: 0,
            myRole = state.myRole,
            shrinkEnabled = match.effectiveShrinkActive,
            playerName = me?.name.orEmpty(),
            onBuy = onBuyShopItem,
            onDismiss = onDismissShop
        )
    }
}

@Composable
private fun SidePowerUpButton(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    accent: Color,
    enabled: Boolean,
    active: Boolean,
    badgeText: String?,
    testTag: String,
    onClick: () -> Unit
) {
    val palette = AppPalette.current
    val bgColor = when {
        active -> accent.copy(alpha = 0.28f)
        enabled -> palette.surface.copy(alpha = if (palette.isDark) 0.90f else 0.96f)
        else -> palette.surface.copy(alpha = 0.65f)
    }
    val borderColor = when {
        active -> accent
        enabled -> accent.copy(alpha = 0.65f)
        else -> palette.outline.copy(alpha = 0.5f)
    }
    val fgColor = if (enabled || active) accent else palette.textMuted

    Box {
        Surface(
            onClick = onClick,
            enabled = enabled || active,
            shape = RoundedCornerShape(16.dp),
            color = bgColor,
            border = BorderStroke(1.2.dp, borderColor),
            shadowElevation = if (enabled || active) 6.dp else 2.dp,
            modifier = Modifier
                .heightIn(min = 52.dp)
                .testTag(testTag)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = fgColor,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = label,
                    fontSize = 10.sp,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    color = fgColor,
                    maxLines = 1
                )
            }
        }
        if (!badgeText.isNullOrBlank()) {
            Surface(
                shape = CircleShape,
                color = if (enabled) accent else palette.outline,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-4).dp)
                    .size(20.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = badgeText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (palette.isDark && enabled) Color(0xFF0A1015) else Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun EventPill(
    text: String,
    color: Color,
    icon: ImageVector? = null,
    filled: Boolean = false
) {
    val palette = AppPalette.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (filled) color else palette.surface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.72f)),
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (filled) Color.White else color,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (filled) Color.White else color,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AlertBanner(
    text: String,
    bg: Color,
    fg: Color,
    icon: ImageVector
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        shadowElevation = 5.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = fg
            )
        }
    }
}
