package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.data.configureAppCheck
import com.example.model.GamePhase
import com.example.ui.components.ChatBottomSheet
import com.example.ui.components.QrScannerScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BriefingVideoScreen
import com.example.ui.screens.CreateRoomScreen
import com.example.ui.screens.GameScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.JoinScreen
import com.example.ui.screens.LobbyScreen
import com.example.ui.screens.signOutWithCredentialClear
import androidx.compose.foundation.isSystemInDarkTheme
import com.example.ui.theme.AppPalette
import com.example.ui.theme.EsconditeTheme
import com.example.ui.theme.LightCanvasBg
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ThemeMode
import com.example.viewmodel.GameViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

private const val ROUTE_HOME = "home"
private const val ROUTE_CREATE = "create_room"
private const val ROUTE_LOBBY = "lobby"
private const val ROUTE_BRIEFING = "briefing"
private const val ROUTE_JOIN = "join"
private const val ROUTE_GAME = "game"
private const val ROUTE_SCAN_JOIN = "scan_join"
private const val ROUTE_SCAN_PING = "scan_ping"

class MainActivity : ComponentActivity() {
    private val gameViewModel: GameViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(ObsidianBg.toArgb())
        )
        handleIntent(intent)
        setContent {
            val appState by gameViewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (appState.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(isDark) {
                if (isDark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
                        navigationBarStyle = SystemBarStyle.dark(ObsidianBg.toArgb())
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb()),
                        navigationBarStyle = SystemBarStyle.light(LightCanvasBg.toArgb(), LightCanvasBg.toArgb())
                    )
                }
            }
            EsconditeTheme(themeMode = appState.themeMode) {
                AuthGatedRoot(viewModel = gameViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.dataString ?: return
        gameViewModel.handleIncomingDeepLink(data)
    }
}

@Composable
private fun AuthGatedRoot(viewModel: GameViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onSignedIn = { displayName ->
                val signedIn = Firebase.auth.currentUser
                currentUser = signedIn
                if (signedIn != null) {
                    viewModel.onAuthenticatedUser(signedIn.uid, displayName)
                }
            }
        )
    } else {
        LaunchedEffect(user.uid) {
            viewModel.onAuthenticatedUser(user.uid, user.displayName)
        }
        key(user.uid) {
            EsconditeApp(
                viewModel = viewModel,
                onSignOut = {
                    scope.launch {
                        viewModel.stopSession()
                        signOutWithCredentialClear(context)
                    }
                }
            )
        }
    }
}

@Composable
private fun EsconditeApp(
    viewModel: GameViewModel,
    onSignOut: () -> Unit
) {
    val navController = rememberNavController()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.containsKey(Manifest.permission.ACCESS_FINE_LOCATION) ||
            perms.containsKey(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            viewModel.onLocationPermissionResult(granted)
        }
    }

    LaunchedEffect(Unit) {
        val ctx = viewModel.getApplication<android.app.Application>()
        val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val permissionsToRequest = buildList {
            if (!fine && !coarse) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                val notif = ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                if (!notif) add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (fine || coarse) {
            viewModel.onLocationPermissionResult(true)
        }
        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }

    // Automatically route when a deep-link join payload arrives
    LaunchedEffect(state.pendingJoinPayload) {
        if (state.pendingJoinPayload != null && state.match == null) {
            navController.navigate(ROUTE_JOIN) { launchSingleTop = true }
        }
    }

    // Track why briefing screen was opened: "preview", "host_start", or "guest_auto"
    var briefingMode by remember { mutableStateOf("preview") }
    var hostStartedFromBriefing by remember { mutableStateOf(false) }

    // Auto-return home cleanly if the room was closed remotely (never leave a blank screen)
    LaunchedEffect(state.match) {
        val currentRoute = navController.currentBackStackEntry?.destination?.route
        if (state.match == null && (currentRoute == ROUTE_LOBBY || currentRoute == ROUTE_GAME || currentRoute == ROUTE_BRIEFING)) {
            hostStartedFromBriefing = false
            briefingMode = "preview"
            navController.navigate(ROUTE_HOME) {
                popUpTo(ROUTE_HOME) { inclusive = true }
            }
        }
    }

    // Automatically transition Lobby <-> Briefing / Game when phase updates (both Host & Client!)
    val matchPhase = state.match?.phase
    LaunchedEffect(matchPhase) {
        val currentRoute = navController.currentBackStackEntry?.destination?.route
        if ((matchPhase == GamePhase.HIDING || matchPhase == GamePhase.SEEKING || matchPhase == GamePhase.FINISHED) &&
            currentRoute == ROUTE_LOBBY
        ) {
            val shouldPlayBriefing = state.match?.rules?.briefingEnabled == true &&
                matchPhase == GamePhase.HIDING &&
                !hostStartedFromBriefing
            hostStartedFromBriefing = false
            if (shouldPlayBriefing) {
                briefingMode = "guest_auto"
                navController.navigate(ROUTE_BRIEFING) {
                    popUpTo(ROUTE_LOBBY) { inclusive = true }
                }
            } else {
                navController.navigate(ROUTE_GAME) {
                    popUpTo(ROUTE_LOBBY) { inclusive = true }
                }
            }
        } else if (matchPhase == GamePhase.LOBBY && (currentRoute == ROUTE_GAME || (currentRoute == ROUTE_BRIEFING && briefingMode == "guest_auto"))) {
            hostStartedFromBriefing = false
            briefingMode = "preview"
            navController.navigate(ROUTE_LOBBY) {
                popUpTo(currentRoute) { inclusive = true }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = ROUTE_HOME,
            enterTransition = { fadeIn(tween(180)) },
            exitTransition = { fadeOut(tween(140)) }
        ) {
            composable(ROUTE_HOME) {
                HomeScreen(
                    state = state,
                    onNameChange = viewModel::updatePlayerName,
                    onRequestLocation = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    },
                    onCreateMatchClick = { preselectedType ->
                        if (preselectedType != null) viewModel.updateDraftAreaType(preselectedType)
                        navController.navigate(ROUTE_CREATE)
                    },
                    onJoinMatchClick = {
                        navController.navigate(ROUTE_JOIN)
                    },
                    onSignOut = onSignOut,
                    onThemeModeChange = viewModel::setThemeMode
                )
            }

            composable(ROUTE_CREATE) {
                CreateRoomScreen(
                    state = state,
                    tileCache = viewModel.tileCache,
                    onBack = { navController.popBackStack() },
                    onAreaTypeChange = viewModel::updateDraftAreaType,
                    onAreaLabelChange = viewModel::updateDraftAreaLabel,
                    onCenterChange = viewModel::updateDraftCenter,
                    onCircleRadiiChange = viewModel::updateDraftCircleRadii,
                    onAddPolygonPoint = viewModel::addDraftPolygonVertex,
                    onUndoPolygonPoint = viewModel::undoDraftPolygonVertex,
                    onClearPolygon = viewModel::clearDraftPolygon,
                    onSetShrinkTarget = viewModel::setDraftShrinkTarget,
                    onShrinkConfigChange = viewModel::updateDraftShrinkConfig,
                    onShrinkDirectionChange = viewModel::updateDraftShrinkDirection,
                    onHostRoleChange = viewModel::updateDraftHostRole,
                    onRulesChange = viewModel::updateDraftRules,
                    onMeetingZoneChange = viewModel::updateDraftMeetingZone,
                    onSavePreset = viewModel::saveCurrentPolygonPreset,
                    onLoadPreset = viewModel::applyPolygonPreset,
                    onLaunchRoom = {
                        viewModel.startHostRoom {
                            navController.navigate(ROUTE_LOBBY) {
                                popUpTo(ROUTE_HOME)
                            }
                        }
                    }
                )
            }

            composable(ROUTE_LOBBY) {
                LobbyScreen(
                    state = state,
                    onLeave = {
                        hostStartedFromBriefing = false
                        briefingMode = "preview"
                        viewModel.stopSession()
                        navController.navigate(ROUTE_HOME) {
                            popUpTo(ROUTE_HOME) { inclusive = true }
                        }
                    },
                    onToggleRole = viewModel::togglePlayerRole,
                    onAddManualPlayer = viewModel::addManualRemotePlayer,
                    onAddLocalCompanion = viewModel::addLocalCompanion,
                    onRemovePlayer = viewModel::removePlayer,
                    onOpenChat = { viewModel.setChatOpen(true) },
                    onToggleBriefing = viewModel::updateRoomBriefingEnabled,
                    onPreviewBriefing = {
                        briefingMode = "preview"
                        navController.navigate(ROUTE_BRIEFING)
                    },
                    onStartMatch = {
                        if (state.match?.rules?.briefingEnabled == true) {
                            briefingMode = "host_start"
                            navController.navigate(ROUTE_BRIEFING)
                        } else {
                            hostStartedFromBriefing = true
                            viewModel.startMatch()
                        }
                    }
                )
            }

            composable(ROUTE_BRIEFING) {
                val match = state.match
                if (match != null) {
                    val primaryLabel = when (briefingMode) {
                        "host_start" -> "¡Empezar partida!"
                        "guest_auto" -> "Ir al juego"
                        else -> "Listo"
                    }
                    val secondaryLabel = when (briefingMode) {
                        "guest_auto" -> "Omitir"
                        else -> "Volver"
                    }
                    BriefingVideoScreen(
                        match = match,
                        primaryActionLabel = primaryLabel,
                        secondaryActionLabel = secondaryLabel,
                        onPrimaryAction = {
                            when (briefingMode) {
                                "host_start" -> {
                                    hostStartedFromBriefing = true
                                    viewModel.startMatch()
                                    navController.navigate(ROUTE_GAME) {
                                        popUpTo(ROUTE_LOBBY) { inclusive = true }
                                    }
                                }
                                "guest_auto" -> {
                                    navController.navigate(ROUTE_GAME) {
                                        popUpTo(ROUTE_BRIEFING) { inclusive = true }
                                    }
                                }
                                else -> {
                                    navController.popBackStack()
                                }
                            }
                        },
                        onBack = {
                            if (briefingMode == "guest_auto") {
                                navController.navigate(ROUTE_GAME) {
                                    popUpTo(ROUTE_BRIEFING) { inclusive = true }
                                }
                            } else {
                                navController.popBackStack()
                            }
                        }
                    )
                }
            }

            composable(ROUTE_JOIN) {
                JoinScreen(
                    state = state,
                    onBack = { navController.popBackStack() },
                    onOpenScanner = { navController.navigate(ROUTE_SCAN_JOIN) },
                    onJoinByCode = { code, role, extras ->
                        viewModel.joinRoomByCode(code, role, extras) {
                            val target = if (viewModel.uiState.value.match?.phase == GamePhase.LOBBY) {
                                ROUTE_LOBBY
                            } else {
                                ROUTE_GAME
                            }
                            navController.navigate(target) {
                                popUpTo(ROUTE_HOME)
                            }
                        }
                    },
                    onJoin = { link, code, role, extras ->
                        viewModel.joinRoom(link, code, role, extras) {
                            val target = if (viewModel.uiState.value.match?.phase == GamePhase.LOBBY) {
                                ROUTE_LOBBY
                            } else {
                                ROUTE_GAME
                            }
                            navController.navigate(target) {
                                popUpTo(ROUTE_HOME)
                            }
                        }
                    },
                    onClearPending = viewModel::clearPendingJoinPayload,
                    onClearError = viewModel::clearJoinError
                )
            }

            composable(ROUTE_SCAN_JOIN) {
                QrScannerScreen(
                    title = "Escanear QR de sala",
                    onResult = { raw ->
                        viewModel.handleIncomingDeepLink(raw)
                        navController.popBackStack()
                    },
                    onClose = { navController.popBackStack() }
                )
            }

            composable(ROUTE_SCAN_PING) {
                QrScannerScreen(
                    title = "Escanear QR de posición",
                    onResult = { raw ->
                        viewModel.importPingLink(raw)
                        navController.popBackStack()
                    },
                    onClose = { navController.popBackStack() }
                )
            }

            composable(ROUTE_GAME) {
                GameScreen(
                    state = state,
                    tileCache = viewModel.tileCache,
                    onMarkFound = viewModel::markPlayerFound,
                    onTriggerSoundAlarm = viewModel::triggerSoundAlarmPowerUp,
                    onOpenChat = { viewModel.setChatOpen(true) },
                    onWalkieChannelChange = viewModel::setWalkieChannel,
                    onStartLiveTalk = { ch -> viewModel.startLiveWalkie(ch) },
                    onStopLiveTalk = viewModel::stopLiveWalkie,
                    onTogglePause = viewModel::togglePauseMatch,
                    onFinishMatch = { viewModel.finishMatch() },
                    onRestartLobby = {
                        hostStartedFromBriefing = false
                        briefingMode = "preview"
                        viewModel.restartLobby()
                    },
                    onLeave = {
                        hostStartedFromBriefing = false
                        briefingMode = "preview"
                        viewModel.stopSession()
                        navController.navigate(ROUTE_HOME) {
                            popUpTo(ROUTE_HOME) { inclusive = true }
                        }
                    },
                    onBuildPingLink = viewModel::buildMyPingLink,
                    onImportPingLink = viewModel::importPingLink,
                    onScanPingQr = { navController.navigate(ROUTE_SCAN_PING) },
                    onToggleVoiceAnnouncements = viewModel::toggleVoiceAnnouncements,
                    onWalkieVolumeChange = viewModel::setWalkieVolume,
                    onTriggerCompass = viewModel::triggerProximityCompass,
                    onDismissCompass = viewModel::dismissProximityCompass,
                    onTriggerMultiClone = viewModel::triggerMultiClonePowerUp,
                    onOpenShop = { viewModel.setShopOpen(true) },
                    onDismissShop = { viewModel.setShopOpen(false) },
                    onBuyShopItem = viewModel::buyShopItem,
                    onCollectNearbyCoin = viewModel::collectNearbyCoin,
                    onToggleTheme = viewModel::toggleThemeMode,
                    onSelectLocalPlayer = viewModel::selectActiveLocalPlayer
                )
            }
        }

        // Transient floating toast/event banner
        val palette = AppPalette.current
        AnimatedVisibility(
            visible = !state.bannerMessage.isNullOrBlank(),
            enter = slideInVertically { -it },
            exit = slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surfaceHigh,
                border = androidx.compose.foundation.BorderStroke(1.dp, palette.green),
                tonalElevation = 8.dp,
                shadowElevation = 6.dp,
                onClick = viewModel::dismissBanner,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = state.bannerMessage.orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.text,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                )
            }
        }

        if (state.isChatOpen && state.match != null) {
            ChatBottomSheet(
                messages = state.chatMessages,
                activeChannel = state.activeChatChannel,
                myPlayerId = state.playerId,
                myRole = state.myRole,
                isRecording = state.isRecordingVoice,
                recordingElapsedMs = state.recordingElapsedMs,
                playingMessageId = state.playingAudioMessageId,
                isTransmittingLive = state.isTransmittingLive,
                liveMicLevel = state.liveMicLevel,
                liveSpeaker = state.displayActiveSpeaker,
                walkieVolume = state.walkieVolume,
                busyByOther = state.busySpeakerFor(state.activeChatChannel),
                onWalkieVolumeChange = viewModel::setWalkieVolume,
                onSelectChannel = viewModel::setActiveChatChannel,
                onSendText = viewModel::sendChatText,
                onStartLiveTalk = { ch -> viewModel.startLiveWalkie(ch) },
                onStopLiveTalk = viewModel::stopLiveWalkie,
                onStartVoice = { viewModel.startVoiceRecording() },
                onStopAndSendVoice = viewModel::stopAndSendVoiceRecording,
                onCancelVoice = viewModel::cancelVoiceRecording,
                onTogglePlayVoice = viewModel::togglePlayVoiceMessage,
                onDismiss = { viewModel.setChatOpen(false) }
            )
        }
    }
}

