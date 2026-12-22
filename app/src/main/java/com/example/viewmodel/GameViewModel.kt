package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.alarm.AlarmHelper
import com.example.audio.ActiveSpeaker
import com.example.audio.BriefingNarrator
import com.example.audio.CloudWalkieHelper
import com.example.audio.VoiceChatHelper
import com.example.audio.WalkieTalkieEngine
import com.example.data.CloudMatchRepository
import com.example.data.CloudPosition
import com.example.data.CloudRoomEvent
import com.example.data.CloudRoomMeta
import com.example.data.PreferencesStore
import com.example.data.friendlyFirebaseError
import com.example.geo.DeviceFix
import com.example.geo.GeoMath
import com.example.geo.LocationTracker
import com.example.geo.OsmTileCache
import com.example.geo.ProximityCompassSensor
import com.example.geo.StreetAccessibilityAnalyzer
import com.example.geo.StreetAccessibilityResult
import com.example.ui.theme.ThemeMode
import com.example.model.AreaConfig
import com.example.model.AreaType
import com.example.model.ChatChannel
import com.example.model.ChatMessage
import com.example.model.ChatMessageType
import com.example.model.CompassReply
import com.example.model.DecoyBurst
import com.example.model.GamePhase
import com.example.model.GeoPoint
import com.example.model.MapCoin
import com.example.model.MatchRules
import com.example.model.MatchSnapshot
import com.example.model.PlayerRole
import com.example.model.PlayerState
import com.example.model.SavedPolygonPreset
import com.example.model.ShopItemType
import com.example.model.ShrinkDirection
import com.example.model.ShrinkMode
import com.example.model.WinnerTeam
import com.example.network.LocalMatchClient
import com.example.network.LocalMatchServer
import com.example.network.LocalServerCallbacks
import com.example.qr.JoinLinkPayload
import com.example.qr.QrCodeUtil
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

data class DraftRoomConfig(
    val area: AreaConfig = AreaConfig(
        type = AreaType.CIRCLE,
        initialRadiusMeters = 350.0,
        finalRadiusMeters = 60.0,
        shrinkEnabled = true,
        shrinkMode = ShrinkMode.CONTINUOUS,
        customFinalScale = 0.30,
        shrinkDurationSeconds = 1800
    ),
    val rules: MatchRules = MatchRules(),
    val hostRole: PlayerRole = PlayerRole.HUNTER
)

data class AppUiState(
    val playerId: String = "",
    val playerName: String = "",
    val hasLocationPermission: Boolean = false,
    val myFix: DeviceFix? = null,
    val draft: DraftRoomConfig = DraftRoomConfig(),
    val savedPresets: List<SavedPolygonPreset> = emptyList(),
    val match: MatchSnapshot? = null,
    val isHostMode: Boolean = false,
    val isCloudMode: Boolean = true,
    val connectedHostIp: String = "",
    val connectedHostPort: Int = 8765,
    val isCreatingRoom: Boolean = false,
    val isJoining: Boolean = false,
    val joinError: String? = null,
    val pendingJoinPayload: JoinLinkPayload? = null,
    val bannerMessage: String? = null,
    val lastRevealAlertState: Boolean = false,
    val lastProcessedAlarmId: Long = 0L,
    val chatMessages: List<ChatMessage> = emptyList(),
    val unreadChatCount: Int = 0,
    val activeChatChannel: ChatChannel = ChatChannel.GENERAL,
    val isChatOpen: Boolean = false,
    val isRecordingVoice: Boolean = false,
    val recordingElapsedMs: Int = 0,
    val playingAudioMessageId: String? = null,
    val walkieReady: Boolean = false,
    val isTransmittingLive: Boolean = false,
    val liveMicLevel: Float = 0f,
    val liveSpeaker: ActiveSpeaker? = null,
    val walkieChannel: ChatChannel = ChatChannel.GENERAL,
    val walkieVolume: Float = PreferencesStore.DEFAULT_WALKIE_VOLUME,
    val walkieFloorGeneral: ActiveSpeaker? = null,
    val walkieFloorTeam: ActiveSpeaker? = null,
    val voiceAnnouncementsEnabled: Boolean = true,
    val compassActive: Boolean = false,
    val compassRemainingSeconds: Int = 0,
    val compassTargetBearingDeg: Double? = null,
    val compassTargetDistanceMeters: Double? = null,
    val compassAzimuthDeg: Float = 0f,
    val compassSensorAvailable: Boolean = true,
    val amIInStealthZone: Boolean = false,
    val myMultiCloneActiveUntilMs: Long = 0L,
    val isShopOpen: Boolean = false,
    val nearbyCoin: MapCoin? = null,
    val outOfZoneInnerRing: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val activeLocalPlayerId: String = "",
    val streetAccessibility: StreetAccessibilityResult? = null
) {
    val effectivePlayerId: String
        get() {
            val active = activeLocalPlayerId
            if (active.isNotBlank() && match?.players?.any { it.id == active } == true) {
                return active
            }
            return playerId
        }

    val myLocalPlayers: List<PlayerState>
        get() = match?.players?.filter {
            it.id == playerId || it.id.startsWith("${playerId}_c")
        }.orEmpty()

    val myPlayer: PlayerState?
        get() = match?.players?.firstOrNull { it.id == effectivePlayerId }
            ?: match?.players?.firstOrNull { it.id == playerId }

    val amIAdmin: Boolean
        get() = isHostMode

    val myRole: PlayerRole
        get() = myPlayer?.role ?: draft.hostRole

    /**
     * Returns another player currently holding the requested channel's floor lock or speaking on it.
     */
    fun busySpeakerFor(channel: ChatChannel): ActiveSpeaker? {
        val floor = if (channel == ChatChannel.GENERAL) walkieFloorGeneral else walkieFloorTeam
        if (floor != null && floor.senderId != playerId) return floor
        val spk = liveSpeaker
        if (spk != null && spk.senderId != playerId && spk.channel == channel) return spk
        return null
    }

    /**
     * Best live speaker to display in the top HUD banner (prefers active audio, falls back to floor holder).
     */
    val displayActiveSpeaker: ActiveSpeaker?
        get() = liveSpeaker?.takeIf { it.senderId != playerId }
            ?: walkieFloorGeneral?.takeIf { it.senderId != playerId }
            ?: walkieFloorTeam?.takeIf { it.senderId != playerId }
}

class GameViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val prefs = PreferencesStore(appContext)
    val locationTracker = LocationTracker(appContext)
    val tileCache = OsmTileCache(appContext)
    private val cloudRepo = CloudMatchRepository(appContext)
    private val client = LocalMatchClient()
    private val voiceHelper = VoiceChatHelper(appContext)
    private val gameNarrator = BriefingNarrator(context = appContext, scope = viewModelScope) {}
    private val compassSensor = ProximityCompassSensor(appContext)

    private val walkieEngine = WalkieTalkieEngine(viewModelScope) { playerId ->
        _uiState.value.match?.players?.firstOrNull { it.id == playerId }?.role
    }
    private val cloudWalkie = CloudWalkieHelper(
        context = appContext,
        scope = viewModelScope,
        onBurstReady = { channel, audioBase64, durationMs ->
            val st = _uiState.value
            val roomCode = st.match?.roomCode ?: return@CloudWalkieHelper
            if (!st.isCloudMode || roomCode.isBlank()) return@CloudWalkieHelper
            val senderName = st.myPlayer?.name ?: st.playerName.ifBlank { "Jugador" }
            val senderRole = st.myRole
            viewModelScope.launch {
                cloudRepo.sendVoiceBurst(roomCode, channel, senderName, senderRole, audioBase64, durationMs)
                    .onFailure { showBanner("No se pudo enviar el audio por walkie-talkie") }
            }
        }
    )

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    // Local Wi-Fi fallback fields
    private var server: LocalMatchServer? = null
    private var hostTickJob: Job? = null
    private var clientPollJob: Job? = null
    private var bannerJob: Job? = null
    private val hostChatMessages = mutableListOf<ChatMessage>()
    private val hostVoiceBlobs = ConcurrentHashMap<String, Pair<ByteArray, String>>()
    private val hostVoiceOrder = mutableListOf<String>()
    private val chatSeqCounter = AtomicLong(0L)
    private val clientVoiceCache = ConcurrentHashMap<String, Pair<ByteArray, String>>()
    private var lastChatSeqSeen: Long = 0L

    // Cloud Firestore session state
    private var cloudRoomJob: Job? = null
    private var cloudPlayersJob: Job? = null
    private var cloudChatGeneralJob: Job? = null
    private var cloudChatTeamJob: Job? = null
    private var cloudClockJob: Job? = null
    private var walkieLockGeneralJob: Job? = null
    private var walkieLockTeamJob: Job? = null
    private var walkieAcquireJob: Job? = null
    private var walkieRenewJob: Job? = null
    private var saveVolumeJob: Job? = null
    private var pttPressed = false
    private var pttPressToken = 0L
    private var activeHeldWalkieChannel: ChatChannel? = null
    private var activeHeldWalkieRole: PlayerRole? = null
    private var cloudPositionListeners: List<ListenerRegistration> = emptyList()
    private var cloudBurstListeners: List<ListenerRegistration> = emptyList()
    private var cloudDecoyListeners: List<ListenerRegistration> = emptyList()
    private var cloudCoinsListener: ListenerRegistration? = null
    private var compassReplyListener: ListenerRegistration? = null
    private var compassJob: Job? = null
    private var latestDecoyBursts: List<DecoyBurst> = emptyList()
    private var latestMapCoins: List<MapCoin> = emptyList()
    private val claimingCoinIds = mutableSetOf<String>()
    private var lastCoinSpawnMs: Long = 0L
    private var lastOutOfZoneVibrateMs: Long = 0L
    private var lastAnalyzedAreaKey: String? = null
    private var streetAnalysisJob: Job? = null
    private var lastPositionsSubscriptionKey: String? = null
    private var lastBurstSubscriptionKey: String? = null
    private var lastDecoySubscriptionKey: String? = null
    private var latestCloudMeta: CloudRoomMeta? = null
    private var latestCloudPlayers: List<PlayerState> = emptyList()
    private var latestCloudPositions: Map<String, CloudPosition> = emptyMap()
    private var generalCloudMessages: List<ChatMessage> = emptyList()
    private var teamCloudMessages: List<ChatMessage> = emptyList()
    private var lastCloudSeenMessageIds: Set<String> = emptySet()
    private var initializedChatOnce = false
    private var lastCloudLocationPushMs = 0L
    private var lastPushedPoint: GeoPoint? = null
    private var lastPushedRole: PlayerRole? = null
    private var lastPushedFound: Boolean? = null
    private var lastPushedInStealth: Boolean? = null
    private var lastCloudSyncWriteMs = 0L
    private var lastVoiceBurstPruneMs = 0L
    private var lastCloudHostRevealState = false
    private var lastCloudHostStealthState = false
    private var lastCloudHostPhase: GamePhase = GamePhase.LOBBY
    private var cloudSessionStartedMs = 0L
    private var lastMicLevelEmitted = 0f
    private var lastRecordedSecEmitted = -1
    private var lastProcessedCompassRequestId: Long = 0L
    private var myMultiCloneShowUntilMs: Long = 0L
    private var myMultiCloneArmedPendingReveal: Boolean = false
    private var myMultiCloneSawRevealOpen: Boolean = false

    private var phaseStartMs: Long = 0L
    private var pausedAtElapsedMs: Long = 0L
    private var hasInitializedCenterFromGps = false
    private var lastSeparationVibrateMs: Long = 0L

    // Live Hugo narrator transition tracking (prevents duplicate or initial-load announcements)
    private var narratorRoomCode: String? = null
    private var narratorLastPhase: GamePhase? = null
    private var narratorLastRevealActive: Boolean = false
    private var narratorLastFoundIds: Set<String> = emptySet()
    private var narratorLastAlarmId: Long = 0L
    private var narratorLastCompassId: Long = 0L
    private var narratorLastMultiCloneId: Long = 0L
    private var narratorLastStealthActive: Boolean = false
    private var narratorLastAmIInStealth: Boolean = false
    private var narratorLastPowerUpUnlocked: Boolean = false
    private var narratorLastFlashShrinkId: Long = 0L
    private var narratorLastShopEventId: Long = 0L
    private var narratorLastBlackoutActive: Boolean = false
    private var narratorLastShadowActive: Boolean = false

    private val hostCallbacks = object : LocalServerCallbacks {
        override fun getSnapshotForViewer(viewerId: String?): MatchSnapshot =
            _uiState.value.match ?: MatchSnapshot()

        override fun onPlayerJoin(id: String, name: String, role: PlayerRole, roomCode: String): String? {
            val current = _uiState.value.match ?: return "No hay partida activa"
            if (roomCode.isNotBlank() && !roomCode.equals(current.roomCode, ignoreCase = true)) {
                return "Código de sala incorrecto"
            }
            val updatedPlayers = current.players.toMutableList()
            val idx = updatedPlayers.indexOfFirst { it.id == id }
            if (idx >= 0) {
                if (current.phase == GamePhase.LOBBY) {
                    updatedPlayers[idx] = updatedPlayers[idx].copy(name = name, role = role)
                }
            } else {
                if (current.phase != GamePhase.LOBBY) {
                    return "La partida ya ha empezado. No se puede entrar nadie más."
                }
                updatedPlayers.add(
                    PlayerState(
                        id = id,
                        name = name,
                        role = role,
                        isHost = false,
                        powerUpUsesLeft = current.rules.soundPowerUpUsesPerHunter,
                        lastUpdatedMs = System.currentTimeMillis()
                    )
                )
            }
            _uiState.update { state ->
                state.copy(match = state.match?.copy(players = updatedPlayers, serverTimeMs = System.currentTimeMillis()))
            }
            if (idx < 0) showBanner("$name se unió a la sala")
            return null
        }

        override fun onPlayerLocation(id: String, point: GeoPoint, accuracyMeters: Float) {
            updatePlayerLocationInternal(id, point, accuracyMeters)
        }

        override fun onPlayerFound(id: String, found: Boolean) {
            setPlayerFoundInternal(id, found)
        }

        override fun onTriggerAlarm(id: String): Boolean = triggerAlarmInternal(id)

        override fun getChatMessagesForViewer(viewerId: String?, sinceSeq: Long): List<ChatMessage> =
            filterChatForViewer(viewerId, sinceSeq)

        override fun onChatText(senderId: String, channel: ChatChannel, text: String): ChatMessage? =
            appendHostChatText(senderId, channel, text)

        override fun onChatVoice(
            senderId: String,
            channel: ChatChannel,
            audioBytes: ByteArray,
            durationMs: Int,
            mimeType: String
        ): ChatMessage? = appendHostChatVoice(senderId, channel, audioBytes, durationMs, mimeType)

        override fun getVoiceAudioForViewer(messageId: String, viewerId: String?): Pair<ByteArray, String>? {
            val msg = synchronized(hostChatMessages) { hostChatMessages.firstOrNull { it.id == messageId } } ?: return null
            if (msg.channel == ChatChannel.TEAM) {
                val viewerRole = _uiState.value.match?.players?.firstOrNull { it.id == viewerId }?.role
                if (viewerRole == null || viewerRole != msg.team) return null
            }
            return hostVoiceBlobs[messageId]
        }
    }

    init {
        viewModelScope.launch {
            val uid = cloudRepo.currentUserId()
            if (!uid.isNullOrBlank()) {
                _uiState.update { it.copy(playerId = uid) }
            } else {
                val id = prefs.ensurePlayerId()
                _uiState.update { if (it.playerId.isBlank()) it.copy(playerId = id) else it }
            }
        }
        viewModelScope.launch {
            prefs.playerNameFlow.collect { name ->
                if (name.isNotBlank() && _uiState.value.playerName.isBlank()) {
                    _uiState.update { it.copy(playerName = name) }
                }
            }
        }
        viewModelScope.launch {
            prefs.presetsFlow.collect { presets ->
                _uiState.update { it.copy(savedPresets = presets) }
            }
        }
        viewModelScope.launch {
            prefs.walkieVolumeFlow.collect { vol ->
                cloudWalkie.setVolume(vol)
                walkieEngine.setVolume(vol)
                _uiState.update { it.copy(walkieVolume = vol) }
            }
        }
        viewModelScope.launch {
            prefs.themeModeFlow.collect { mode ->
                _uiState.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch {
            locationTracker.currentFix.collect { fix ->
                if (fix != null) {
                    _uiState.update { state ->
                        val nextDraft = if (!hasInitializedCenterFromGps && state.match == null) {
                            hasInitializedCenterFromGps = true
                            state.draft.copy(area = state.draft.area.copy(center = fix.point))
                        } else state.draft
                        state.copy(myFix = fix, draft = nextDraft)
                    }
                    pushMyLocation(fix)
                    evaluateLocalCoinAndZoneProximity(fix.point)
                }
            }
        }
        viewModelScope.launch {
            voiceHelper.isRecording.collect { rec -> _uiState.update { it.copy(isRecordingVoice = rec) } }
        }
        viewModelScope.launch {
            voiceHelper.recordingElapsedMs.collect { ms ->
                val sec = ms / 1000
                if (sec != lastRecordedSecEmitted || ms == 0) {
                    lastRecordedSecEmitted = sec
                    _uiState.update { it.copy(recordingElapsedMs = ms) }
                }
            }
        }
        viewModelScope.launch {
            voiceHelper.playingMessageId.collect { id -> _uiState.update { it.copy(playingAudioMessageId = id) } }
        }
        viewModelScope.launch {
            walkieEngine.isReady.collect { ready ->
                if (!_uiState.value.isCloudMode) _uiState.update { it.copy(walkieReady = ready) }
            }
        }
        viewModelScope.launch {
            walkieEngine.isTransmitting.collect { tx ->
                if (!_uiState.value.isCloudMode) _uiState.update { it.copy(isTransmittingLive = tx) }
            }
        }
        viewModelScope.launch {
            walkieEngine.micLevel.collect { lvl ->
                if (!_uiState.value.isCloudMode && (lvl == 0f || abs(lvl - lastMicLevelEmitted) >= 0.04f)) {
                    lastMicLevelEmitted = lvl
                    _uiState.update { it.copy(liveMicLevel = lvl) }
                }
            }
        }
        viewModelScope.launch {
            walkieEngine.activeSpeaker.collect { spk ->
                if (!_uiState.value.isCloudMode) _uiState.update { it.copy(liveSpeaker = spk) }
            }
        }
        viewModelScope.launch {
            cloudWalkie.isTransmitting.collect { tx ->
                if (_uiState.value.isCloudMode) _uiState.update { it.copy(isTransmittingLive = tx) }
            }
        }
        viewModelScope.launch {
            cloudWalkie.micLevel.collect { lvl ->
                if (_uiState.value.isCloudMode && (lvl == 0f || abs(lvl - lastMicLevelEmitted) >= 0.04f)) {
                    lastMicLevelEmitted = lvl
                    _uiState.update { it.copy(liveMicLevel = lvl) }
                }
            }
        }
        viewModelScope.launch {
            cloudWalkie.activeSpeaker.collect { spk ->
                if (_uiState.value.isCloudMode) _uiState.update { it.copy(liveSpeaker = spk) }
            }
        }
        _uiState.update { it.copy(compassSensorAvailable = compassSensor.isAvailable) }
        viewModelScope.launch {
            compassSensor.azimuthDeg.collect { deg ->
                if (_uiState.value.compassActive && abs(deg - _uiState.value.compassAzimuthDeg) >= 0.8f) {
                    _uiState.update { it.copy(compassAzimuthDeg = deg) }
                }
            }
        }
        viewModelScope.launch {
            _uiState
                .map { it.match }
                .distinctUntilChanged()
                .collect { match ->
                    observeGameEventsForNarration(match)
                }
        }
    }

    fun toggleVoiceAnnouncements() {
        val next = !_uiState.value.voiceAnnouncementsEnabled
        _uiState.update { it.copy(voiceAnnouncementsEnabled = next) }
        if (!next) {
            gameNarrator.stop()
        }
    }

    private fun announceEvent(text: String) {
        val state = _uiState.value
        if (!state.voiceAnnouncementsEnabled) return
        // Avoid talking over active walkie-talkie transmission or incoming live speech
        if (state.isTransmittingLive || state.displayActiveSpeaker != null) return
        gameNarrator.announce(text)
    }

    private fun resetNarratorTracking() {
        narratorRoomCode = null
        narratorLastPhase = null
        narratorLastRevealActive = false
        narratorLastFoundIds = emptySet()
        narratorLastAlarmId = 0L
        narratorLastCompassId = 0L
        narratorLastMultiCloneId = 0L
        narratorLastStealthActive = false
        narratorLastAmIInStealth = false
        narratorLastPowerUpUnlocked = false
        narratorLastFlashShrinkId = 0L
        narratorLastShopEventId = 0L
        narratorLastBlackoutActive = false
        narratorLastShadowActive = false
        gameNarrator.stop()
    }

    private fun observeGameEventsForNarration(match: MatchSnapshot?) {
        if (match == null) {
            if (narratorRoomCode != null) resetNarratorTracking()
            return
        }

        val currentFoundIds = match.players.asSequence().filter { it.found }.map { it.id }.toSet()
        val powerUpUnlocked = match.rules.soundPowerUpEnabled &&
            match.rules.soundPowerUpUsesPerHunter > 0 &&
            match.phase == GamePhase.SEEKING &&
            match.seekingElapsedSeconds >= match.rules.soundPowerUpUnlockAfterSeconds
        val amInStealth = _uiState.value.amIInStealthZone && match.stealthZoneActive
        val blackoutNow = match.isRadarBlackoutActive
        val shadowNow = match.isShadowZoneActive

        // First observation for this room: record baseline silently without spamming old events
        if (narratorRoomCode != match.roomCode) {
            narratorRoomCode = match.roomCode
            narratorLastPhase = match.phase
            narratorLastRevealActive = match.revealActive
            narratorLastFoundIds = currentFoundIds
            narratorLastAlarmId = match.lastAlarmId
            narratorLastCompassId = match.lastCompassId
            narratorLastMultiCloneId = match.lastMultiCloneId
            narratorLastStealthActive = match.stealthZoneActive
            narratorLastAmIInStealth = amInStealth
            narratorLastPowerUpUnlocked = powerUpUnlocked
            narratorLastFlashShrinkId = match.lastFlashShrinkId
            narratorLastShopEventId = match.lastShopEventId
            narratorLastBlackoutActive = blackoutNow
            narratorLastShadowActive = shadowNow
            return
        }

        val prevPhase = narratorLastPhase
        val prevReveal = narratorLastRevealActive
        val prevFound = narratorLastFoundIds
        val prevAlarmId = narratorLastAlarmId
        val prevCompassId = narratorLastCompassId
        val prevMultiCloneId = narratorLastMultiCloneId
        val prevStealthActive = narratorLastStealthActive
        val prevAmInStealth = narratorLastAmIInStealth
        val prevUnlocked = narratorLastPowerUpUnlocked
        val prevFlashShrinkId = narratorLastFlashShrinkId
        val prevShopEventId = narratorLastShopEventId
        val prevBlackout = narratorLastBlackoutActive
        val prevShadow = narratorLastShadowActive

        narratorLastPhase = match.phase
        narratorLastRevealActive = match.revealActive
        narratorLastFoundIds = currentFoundIds
        narratorLastAlarmId = match.lastAlarmId
        narratorLastCompassId = match.lastCompassId
        narratorLastMultiCloneId = match.lastMultiCloneId
        narratorLastStealthActive = match.stealthZoneActive
        narratorLastAmIInStealth = amInStealth
        narratorLastPowerUpUnlocked = powerUpUnlocked
        narratorLastFlashShrinkId = match.lastFlashShrinkId
        narratorLastShopEventId = match.lastShopEventId
        narratorLastBlackoutActive = blackoutNow
        narratorLastShadowActive = shadowNow

        val myId = _uiState.value.playerId
        val myRole = _uiState.value.myRole
        val meetingSuffix = if (match.area.meetingZoneEnabled && match.area.meetingPoint != null) {
            " Dirigíos a la zona de reunión: ${match.area.meetingLabel}."
        } else ""

        // 1. Phase transitions (start hiding, start seeking, finish win/lose)
        if (prevPhase != match.phase) {
            when (match.phase) {
                GamePhase.HIDING -> {
                    val hideMin = (match.rules.hideDurationSeconds / 60).coerceAtLeast(1)
                    val hideText = if (hideMin == 1) "1 minuto" else "$hideMin minutos"
                    announceEvent("¡Comienza la partida! Tenéis $hideText para esconderos.")
                }
                GamePhase.SEEKING -> {
                    val invertedHint = if (match.invertedShrinkActive && match.effectiveShrinkActive) {
                        " ¡Atención: evento de Cierre Invertido! Un círculo interior prohibido se expandirá desde el centro hacia los bordes. Manteneos en el anillo exterior."
                    } else ""
                    val stealthHint = if (match.stealthZoneActive) {
                        " ¡Y ha aparecido el círculo de sigilo! Los escondidos dentro serán invisibles."
                    } else ""
                    announceEvent("Se acabó el tiempo para esconderse. ¡Cazadores, a buscar!$invertedHint$stealthHint")
                }
                GamePhase.FINISHED -> {
                    val winnerText = when {
                        match.winner == WinnerTeam.HIDERS && myRole == PlayerRole.HIDER ->
                            "¡Victoria! Habéis ganado los escondidos."
                        match.winner == WinnerTeam.HUNTERS && myRole == PlayerRole.HUNTER ->
                            "¡Victoria! Habéis ganado los cazadores."
                        match.winner == WinnerTeam.HIDERS ->
                            "Habéis perdido. Ganan los escondidos."
                        match.winner == WinnerTeam.HUNTERS ->
                            "Habéis perdido. Ganan los cazadores."
                        else -> "Partida finalizada."
                    }
                    announceEvent(winnerText + meetingSuffix)
                }
                GamePhase.LOBBY -> Unit
            }
        }

        // 2. Radar location reveal & stealth circle transitions
        if (match.phase == GamePhase.SEEKING && prevReveal != match.revealActive && !blackoutNow) {
            if (match.revealActive) {
                if (match.stealthZoneActive) {
                    announceEvent("¡Radar activo! Y atención: ha aparecido el círculo de sigilo. Quien entre será invisible durante este escaneo.")
                } else {
                    announceEvent("¡Atención! La ubicación de los escondidos se muestra ahora en el radar.")
                }
            } else {
                if (prevStealthActive) {
                    announceEvent("Radar cerrado y el círculo de sigilo se ha desvanecido.")
                } else {
                    announceEvent("Radar cerrado. Los escondidos vuelven a estar ocultos.")
                }
            }
        } else if (match.phase == GamePhase.SEEKING && !prevStealthActive && match.stealthZoneActive && !shadowNow) {
            announceEvent("¡Ha aparecido el círculo de sigilo! Entra para volverte invisible en este radar.")
        }

        // 2b. Local hider stepped into active stealth circle
        if (myRole == PlayerRole.HIDER && !prevAmInStealth && amInStealth && match.phase == GamePhase.SEEKING) {
            announceEvent("Estás dentro del círculo de sigilo. Los cazadores no pueden verte.")
        }

        // 3. Newly caught players
        val newlyCaught = currentFoundIds - prevFound
        if (newlyCaught.isNotEmpty() && match.phase != GamePhase.LOBBY) {
            newlyCaught.forEach { caughtId ->
                val player = match.players.firstOrNull { it.id == caughtId } ?: return@forEach
                if (caughtId == myId) {
                    val meetMe = if (match.area.meetingZoneEnabled && match.area.meetingPoint != null) {
                        " Dirígete a la zona de reunión: ${match.area.meetingLabel}."
                    } else ""
                    announceEvent("¡Te han cazado!$meetMe")
                } else {
                    announceEvent("¡Cazado! Han encontrado a ${player.name}.")
                }
            }
        }

        // 4. Sound alarm power-up used
        if (match.lastAlarmId != 0L && match.lastAlarmId != prevAlarmId) {
            val who = match.lastAlarmBy.ifBlank { "Un cazador" }
            announceEvent("¡Power-up de alarma activado por $who!")
        }

        // 4b. Proximity compass power-up used
        if (match.lastCompassId != 0L && match.lastCompassId != prevCompassId) {
            val who = match.lastCompassBy.ifBlank { "Un cazador" }
            announceEvent("¡Brújula de proximidad activada por $who! Rastreando la señal más cercana.")
        }

        // 4c. GPS multi-clone power-up used
        if (match.lastMultiCloneId != 0L && match.lastMultiCloneId != prevMultiCloneId) {
            if (myRole == PlayerRole.HIDER) {
                announceEvent("¡Multiclón GPS activado! Diez copias falsas se despliegan en la zona segura.")
            } else {
                announceEvent("¡Alerta! Un escondido ha activado un multiclón GPS. Habrá señales falsas en el radar.")
            }
        }

        // 4d. Flash Shrink event (random or shop-triggered)
        if (match.lastFlashShrinkId != 0L && match.lastFlashShrinkId != prevFlashShrinkId && match.phase == GamePhase.SEEKING) {
            val dirText = if (match.invertedShrinkActive) {
                "El círculo interior prohibido se expande de golpe hacia los bordes."
            } else {
                "La zona segura se encoge de golpe hacia el centro."
            }
            val bySuffix = if (match.lastFlashShrinkBy.isNotBlank() && match.lastFlashShrinkBy != "AUTO") {
                " Invocado desde la tienda por ${match.lastFlashShrinkBy}."
            } else ""
            vibratePulse(long = true)
            showBanner("¡CIERRE RELÁMPAGO! $dirText")
            announceEvent("¡Cierre relámpago! $dirText$bySuffix")
        }

        // 4e. Tactical shop event announcements (blackout / shadow zone / generic)
        if (match.lastShopEventId != 0L && match.lastShopEventId != prevShopEventId && match.phase == GamePhase.SEEKING) {
            val who = match.lastShopEventBy.ifBlank { "Un jugador" }
            val label = match.lastShopEventLabel
            if (match.lastShopEventId != match.lastFlashShrinkId) {
                showBanner("$who activó «$label»")
                if (!prevBlackout && blackoutNow) {
                    announceEvent("¡Apagón de radar activado por $who! El radar queda bloqueado durante 45 segundos.")
                } else if (!prevShadow && shadowNow) {
                    announceEvent("¡Zona de sombra invocada por $who! Un círculo de sigilo está activo durante 35 segundos.")
                } else {
                    announceEvent("$who ha invocado $label desde la tienda táctica.")
                }
            }
        } else if (!prevBlackout && blackoutNow && match.phase == GamePhase.SEEKING) {
            announceEvent("¡Apagón de radar activo! Los escondidos no aparecerán temporalmente.")
        }

        // 5. Power-up unlocked
        if (!prevUnlocked && powerUpUnlocked && prevPhase == GamePhase.SEEKING) {
            announceEvent("¡Power-up de alarma sonora desbloqueado!")
        }
    }

    fun onAuthenticatedUser(uid: String, displayName: String?) {
        _uiState.update { state ->
            val name = state.playerName.ifBlank { displayName.orEmpty().trim().take(24) }
            state.copy(playerId = uid, playerName = name)
        }
        viewModelScope.launch {
            val effectiveName = _uiState.value.playerName.ifBlank { displayName.orEmpty().ifBlank { "Jugador" } }
            cloudRepo.upsertUserProfile(effectiveName)
            if (!displayName.isNullOrBlank() && _uiState.value.playerName.isBlank()) {
                prefs.savePlayerName(effectiveName.take(24))
            }
        }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(hasLocationPermission = granted) }
        if (granted) locationTracker.start()
    }

    fun updatePlayerName(name: String) {
        val cleaned = name.take(24)
        _uiState.update { it.copy(playerName = cleaned) }
        viewModelScope.launch { prefs.savePlayerName(cleaned) }
    }

    fun updateDraftAreaType(type: AreaType) {
        _uiState.update { state ->
            val currentArea = state.draft.area
            val shrinkDefault = when (type) {
                AreaType.CITY -> false
                AreaType.CIRCLE -> true
                AreaType.CUSTOM -> currentArea.shrinkEnabled
            }
            state.copy(
                draft = state.draft.copy(
                    area = currentArea.copy(
                        type = type,
                        shrinkEnabled = shrinkDefault,
                        shrinkTarget = if (type == AreaType.CUSTOM) currentArea.shrinkTarget else null
                    )
                )
            )
        }
    }

    fun updateDraftAreaLabel(label: String) {
        _uiState.update { it.copy(draft = it.draft.copy(area = it.draft.area.copy(label = label.take(36)))) }
    }

    fun updateDraftCenter(point: GeoPoint) {
        _uiState.update { it.copy(draft = it.draft.copy(area = it.draft.area.copy(center = point))) }
    }

    fun updateDraftCircleRadii(initialMeters: Double, finalMeters: Double) {
        val init = initialMeters.coerceIn(80.0, 5000.0)
        val fin = finalMeters.coerceIn(20.0, init)
        _uiState.update {
            it.copy(draft = it.draft.copy(area = it.draft.area.copy(initialRadiusMeters = init, finalRadiusMeters = fin)))
        }
    }

    fun addDraftPolygonVertex(point: GeoPoint) {
        _uiState.update { state ->
            val updated = state.draft.area.polygon + point
            val newCenter = if (updated.size >= 3) GeoMath.centroid(updated) else point
            state.copy(draft = state.draft.copy(area = state.draft.area.copy(polygon = updated, center = newCenter)))
        }
    }

    fun undoDraftPolygonVertex() {
        _uiState.update { state ->
            val updated = state.draft.area.polygon.dropLast(1)
            val newCenter = if (updated.isNotEmpty()) GeoMath.centroid(updated) else state.draft.area.center
            state.copy(draft = state.draft.copy(area = state.draft.area.copy(polygon = updated, center = newCenter)))
        }
    }

    fun clearDraftPolygon() {
        _uiState.update { state ->
            state.copy(draft = state.draft.copy(area = state.draft.area.copy(polygon = emptyList(), shrinkTarget = null)))
        }
    }

    fun setDraftShrinkTarget(point: GeoPoint?) {
        _uiState.update { state ->
            state.copy(draft = state.draft.copy(area = state.draft.area.copy(shrinkTarget = point)))
        }
    }

    fun updateDraftShrinkConfig(enabled: Boolean, mode: ShrinkMode, finalScale: Double, durationSeconds: Int) {
        _uiState.update { state ->
            state.copy(
                draft = state.draft.copy(
                    area = state.draft.area.copy(
                        shrinkEnabled = enabled,
                        shrinkMode = mode,
                        customFinalScale = finalScale.coerceIn(0.15, 1.0),
                        shrinkDurationSeconds = durationSeconds.coerceIn(300, 18000)
                    )
                )
            )
        }
    }

    fun updateDraftShrinkDirection(direction: ShrinkDirection) {
        _uiState.update { state ->
            state.copy(
                draft = state.draft.copy(
                    area = state.draft.area.copy(shrinkDirection = direction)
                )
            )
        }
    }

    fun updateDraftHostRole(role: PlayerRole) {
        _uiState.update { it.copy(draft = it.draft.copy(hostRole = role)) }
    }

    fun updateDraftRules(rules: MatchRules) {
        _uiState.update { it.copy(draft = it.draft.copy(rules = rules)) }
    }

    fun updateDraftMeetingZone(enabled: Boolean, point: GeoPoint?, radiusMeters: Double, label: String) {
        _uiState.update { state ->
            val current = state.draft.area
            state.copy(
                draft = state.draft.copy(
                    area = current.copy(
                        meetingZoneEnabled = enabled,
                        meetingPoint = point ?: if (enabled) (state.myFix?.point ?: current.center) else null,
                        meetingRadiusMeters = radiusMeters.coerceIn(10.0, 200.0),
                        meetingLabel = label.take(36)
                    )
                )
            )
        }
    }

    fun saveCurrentPolygonPreset(name: String) {
        val poly = _uiState.value.draft.area.polygon
        if (poly.size < 3) {
            showBanner("Dibuja al menos 3 puntos para guardar el área")
            return
        }
        viewModelScope.launch {
            prefs.savePreset(name.ifBlank { "Área personalizada" }, poly)
            showBanner("Área guardada en este dispositivo")
        }
    }

    fun applyPolygonPreset(preset: SavedPolygonPreset) {
        _uiState.update { state ->
            state.copy(
                draft = state.draft.copy(
                    area = state.draft.area.copy(
                        type = AreaType.CUSTOM,
                        label = preset.name,
                        polygon = preset.points,
                        center = GeoMath.centroid(preset.points),
                        shrinkTarget = null
                    )
                )
            )
        }
        showBanner("Preset «${preset.name}» cargado")
    }

    // -------- Cloud Room Creation (default: works over 4G/5G anywhere!) --------

    fun startHostRoom(onSuccess: () -> Unit = {}) {
        val state = _uiState.value
        val area = state.draft.area
        if (area.type == AreaType.CUSTOM && area.polygon.size < 3) {
            showBanner("Añade al menos 3 puntos en el mapa para el área personalizada")
            return
        }
        val uid = cloudRepo.currentUserId()
        if (uid.isNullOrBlank()) {
            showBanner("Inicia sesión con Google para crear la sala en la nube")
            return
        }
        stopSession()
        _uiState.update { it.copy(isCreatingRoom = true, joinError = null) }

        val resolvedArea = if (area.type == AreaType.CUSTOM && area.polygon.size >= 3) {
            area.copy(center = GeoMath.centroid(area.polygon))
        } else area
        val myName = state.playerName.ifBlank { "Admin" }

        viewModelScope.launch {
            var created: CloudRoomMeta? = null
            var lastError: Throwable? = null
            repeat(3) {
                if (created != null) return@repeat
                val code = generateRoomCode()
                cloudRepo.createRoom(
                    roomCode = code,
                    hostName = myName,
                    hostRole = state.draft.hostRole,
                    area = resolvedArea,
                    rules = state.draft.rules,
                    initialFix = state.myFix?.point,
                    initialAccuracy = state.myFix?.accuracyMeters ?: 0f
                ).fold(
                    onSuccess = { created = it },
                    onFailure = { lastError = it }
                )
            }
            val meta = created
            if (meta == null) {
                _uiState.update { it.copy(isCreatingRoom = false) }
                showBanner(friendlyFirebaseError(lastError, "No se pudo crear la sala. Inténtalo de nuevo."))
                return@launch
            }

            latestCloudMeta = meta
            latestCloudPlayers = meta.snapshot.players
            latestCloudPositions = emptyMap()
            lastCloudLocationPushMs = System.currentTimeMillis()
            lastPushedPoint = state.myFix?.point
            lastPushedRole = state.draft.hostRole
            lastPushedFound = false
            _uiState.update {
                it.copy(
                    playerId = uid,
                    isHostMode = true,
                    isCloudMode = true,
                    isCreatingRoom = false,
                    walkieReady = true,
                    match = meta.snapshot,
                    joinError = null
                )
            }
            startCloudObservers(meta.snapshot.roomCode, uid, isHost = true)
            showBanner("Sala ${meta.snapshot.roomCode} creada en la nube")
            onSuccess()
        }
    }

    fun clearJoinError() {
        if (_uiState.value.joinError != null) {
            _uiState.update { it.copy(joinError = null) }
        }
    }

    fun joinRoomByCode(
        rawCode: String,
        role: PlayerRole,
        extraCompanions: List<Pair<String, PlayerRole>> = emptyList(),
        onSuccess: () -> Unit
    ) {
        val code = rawCode.filter { it.isDigit() }.take(5)
        if (code.length != 5) {
            _uiState.update { it.copy(joinError = "Introduce el código numérico de 5 dígitos") }
            return
        }
        val uid = cloudRepo.currentUserId()
        if (uid.isNullOrBlank()) {
            _uiState.update { it.copy(joinError = "Debes iniciar sesión con Google para unirte.") }
            return
        }
        val state = _uiState.value
        val myName = state.playerName.ifBlank { "Jugador" }
        _uiState.update { it.copy(isJoining = true, joinError = null) }

        viewModelScope.launch {
            cloudRepo.joinRoomByCode(
                rawCode = code,
                playerName = myName,
                desiredRole = role,
                initialFix = state.myFix?.point,
                initialAccuracy = state.myFix?.accuracyMeters ?: 0f
            ).fold(
                onSuccess = { (meta, isHost) ->
                    stopSession()
                    val joinedPlayer = meta.snapshot.players.firstOrNull { it.id == uid }
                    latestCloudMeta = meta
                    latestCloudPlayers = meta.snapshot.players
                    latestCloudPositions = emptyMap()
                    lastCloudLocationPushMs = if (joinedPlayer?.location != null) System.currentTimeMillis() else 0L
                    lastPushedPoint = joinedPlayer?.location
                    lastPushedRole = joinedPlayer?.role
                    lastPushedFound = joinedPlayer?.found
                    _uiState.update {
                        it.copy(
                            playerId = uid,
                            activeLocalPlayerId = uid,
                            isHostMode = isHost,
                            isCloudMode = true,
                            walkieReady = true,
                            match = meta.snapshot,
                            isJoining = false,
                            joinError = null,
                            pendingJoinPayload = null
                        )
                    }
                    startCloudObservers(code, uid, isHost = isHost)
                    if (joinedPlayer?.location == null) {
                        state.myFix?.let { pushMyLocation(it, force = true) }
                    }
                    if (meta.snapshot.phase == GamePhase.LOBBY && extraCompanions.isNotEmpty()) {
                        extraCompanions.take(6).forEach { (compName, compRole) ->
                            addLocalCompanion(compName, compRole)
                        }
                    }
                    onSuccess()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isJoining = false,
                            joinError = friendlyFirebaseError(err, "No se pudo unir a la sala $code")
                        )
                    }
                }
            )
        }
    }

    fun joinRoom(
        rawLinkOrHost: String,
        codeOverride: String,
        role: PlayerRole,
        extraCompanions: List<Pair<String, PlayerRole>> = emptyList(),
        onSuccess: () -> Unit
    ) {
        val parsed = QrCodeUtil.parseJoinLink(rawLinkOrHost)
        if (parsed == null) {
            _uiState.update { it.copy(joinError = "Enlace, código o QR no válido.") }
            return
        }
        val finalCode = codeOverride.trim().uppercase().ifBlank { parsed.roomCode }
        if (parsed.hostIp.equals("NUBE", ignoreCase = true) || parsed.hostIp.isBlank()) {
            joinRoomByCode(finalCode, role, extraCompanions, onSuccess)
            return
        }
        // Optional fallback for manual local Wi-Fi IP link
        val state = _uiState.value
        val myName = state.playerName.ifBlank { "Jugador" }
        _uiState.update { it.copy(isJoining = true, joinError = null) }
        viewModelScope.launch {
            val myId = state.playerId.ifBlank { prefs.ensurePlayerId() }
            val result = client.join(parsed.hostIp, parsed.hostPort, finalCode, myId, myName, role)
            result.fold(
                onSuccess = { snapshot ->
                    stopSession()
                    _uiState.update {
                        it.copy(
                            playerId = myId,
                            isHostMode = false,
                            isCloudMode = false,
                            connectedHostIp = parsed.hostIp,
                            connectedHostPort = parsed.hostPort,
                            match = snapshot,
                            isJoining = false,
                            joinError = null,
                            pendingJoinPayload = null
                        )
                    }
                    startClientPolling()
                    walkieEngine.startAsClient(parsed.hostIp, myId, myName, role)
                    state.myFix?.let { pushMyLocation(it) }
                    onSuccess()
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isJoining = false, joinError = err.message ?: "No se pudo conectar") }
                }
            )
        }
    }

    private fun startCloudObservers(roomCode: String, myUid: String, isHost: Boolean) {
        cancelCloudObservers()
        cloudSessionStartedMs = System.currentTimeMillis()
        lastVoiceBurstPruneMs = cloudSessionStartedMs
        initializedChatOnce = false
        lastCloudSeenMessageIds = emptySet()
        generalCloudMessages = emptyList()
        teamCloudMessages = emptyList()
        latestCloudPositions = emptyMap()
        lastPositionsSubscriptionKey = null
        lastBurstSubscriptionKey = null
        lastCloudHostRevealState = latestCloudMeta?.snapshot?.revealActive ?: false
        lastCloudHostPhase = latestCloudMeta?.snapshot?.phase ?: GamePhase.LOBBY

        cloudRoomJob = viewModelScope.launch {
            cloudRepo.observeRoomEvents(roomCode).collect { event ->
                when (event) {
                    is CloudRoomEvent.TransientError -> {
                        // Never kick players out during temporary 4G/5G/Wi-Fi hiccups
                        return@collect
                    }
                    CloudRoomEvent.Deleted -> {
                        if (_uiState.value.match?.roomCode == roomCode) {
                            showBanner("El administrador cerró la sala")
                            stopSession(remoteDelete = false)
                        }
                        return@collect
                    }
                    is CloudRoomEvent.Updated -> {
                        val meta = event.meta
                        latestCloudMeta = meta
                        phaseStartMs = meta.phaseStartMs
                        pausedAtElapsedMs = meta.pausedAtElapsedMs

                        val prevReveal = _uiState.value.lastRevealAlertState
                        if (meta.snapshot.revealActive && !prevReveal && meta.snapshot.phase == GamePhase.SEEKING) {
                            vibratePulse(long = true)
                            showBanner("¡RADAR ACTIVO! Ubicaciones visibles ${meta.snapshot.revealRemainingSeconds}s")
                        } else if (!meta.snapshot.revealActive && prevReveal && meta.snapshot.phase == GamePhase.SEEKING) {
                            vibratePulse(long = false)
                        }

                        if (meta.snapshot.lastAlarmId > _uiState.value.lastProcessedAlarmId) {
                            handleAlarmIfNeeded(meta.snapshot.lastAlarmId, meta.snapshot.lastAlarmBy)
                        }
                        if (meta.snapshot.lastCompassId > lastProcessedCompassRequestId) {
                            handleIncomingCompassRequest(meta.snapshot)
                        }
                        if (prevReveal != meta.snapshot.revealActive) {
                            _uiState.update { it.copy(lastRevealAlertState = meta.snapshot.revealActive) }
                        }
                        updateLocalStealthAndMultiCloneLifecycle(meta.snapshot)
                        rebuildMergedCloudSnapshot()
                        refreshPositionAndBurstListeners(roomCode, myUid)
                    }
                }
            }
        }

        cloudPlayersJob = viewModelScope.launch {
            cloudRepo.observePlayers(roomCode).collect { players ->
                if (players.isEmpty() && latestCloudPlayers.isNotEmpty()) return@collect
                latestCloudPlayers = players
                rebuildMergedCloudSnapshot()
                refreshPositionAndBurstListeners(roomCode, myUid)
                if (isHost) {
                    checkCloudAllHidersFound(roomCode, players)
                }
            }
        }

        cloudCoinsListener?.remove()
        cloudCoinsListener = cloudRepo.listenCoins(roomCode) { coins ->
            latestMapCoins = coins
            rebuildMergedCloudSnapshot()
            _uiState.value.myFix?.point?.let { evaluateLocalCoinAndZoneProximity(it) }
        }

        cloudChatGeneralJob = viewModelScope.launch {
            cloudRepo.observeChatChannel(roomCode, ChatChannel.GENERAL, null).collect { msgs ->
                generalCloudMessages = msgs
                mergeCloudChatMessages()
            }
        }

        walkieLockGeneralJob = viewModelScope.launch {
            cloudRepo.observeWalkieLock(roomCode, ChatChannel.GENERAL, null).collect { lock ->
                val spk = if (lock != null && !lock.isExpired()) {
                    ActiveSpeaker(
                        senderId = lock.speakerUid,
                        senderName = lock.speakerName,
                        senderRole = lock.speakerRole,
                        channel = ChatChannel.GENERAL,
                        lastPacketMs = lock.updatedAtMs
                    )
                } else null
                _uiState.update { it.copy(walkieFloorGeneral = spk) }
            }
        }

        cloudClockJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                val now = System.currentTimeMillis()
                // Expire stale floor locks client-side if another speaker disconnected abruptly
                val st = _uiState.value
                val staleGen = st.walkieFloorGeneral != null &&
                    (now - st.walkieFloorGeneral.lastPacketMs) > com.example.data.WalkieFloorLock.WALKIE_LEASE_CLIENT_MS
                val staleTeam = st.walkieFloorTeam != null &&
                    (now - st.walkieFloorTeam.lastPacketMs) > com.example.data.WalkieFloorLock.WALKIE_LEASE_CLIENT_MS
                if (staleGen || staleTeam) {
                    _uiState.update {
                        it.copy(
                            walkieFloorGeneral = if (staleGen) null else it.walkieFloorGeneral,
                            walkieFloorTeam = if (staleTeam) null else it.walkieFloorTeam
                        )
                    }
                }
                if (isHost) {
                    tickCloudHostMatch(roomCode)
                    if (now - lastVoiceBurstPruneMs >= 60_000L) {
                        lastVoiceBurstPruneMs = now
                        viewModelScope.launch { cloudRepo.pruneOldVoiceBursts(roomCode) }
                    }
                } else {
                    tickCloudClientDisplay()
                }
            }
        }
    }

    private fun refreshPositionAndBurstListeners(roomCode: String, myUid: String) {
        val meta = latestCloudMeta ?: return
        // Wait until my actual player doc/role is known so we never hit PERMISSION_DENIED on the wrong team channel
        val myConfirmedRole = latestCloudPlayers.firstOrNull { it.id == myUid }?.role ?: return
        val fullVis = meta.snapshot.phase == GamePhase.LOBBY ||
            meta.snapshot.phase == GamePhase.FINISHED ||
            meta.snapshot.revealActive

        val stealthFilter = meta.snapshot.stealthZoneActive && meta.snapshot.revealActive
        val posKey = "$roomCode|$myUid|${myConfirmedRole.name}|$fullVis|$stealthFilter"
        if (posKey != lastPositionsSubscriptionKey) {
            lastPositionsSubscriptionKey = posKey
            cloudPositionListeners.forEach { it.remove() }
            cloudPositionListeners = cloudRepo.listenPositions(
                roomCode = roomCode,
                myUid = myUid,
                myRole = myConfirmedRole,
                fullVisibility = fullVis,
                stealthFilterActive = stealthFilter,
                onUpdate = { map ->
                    latestCloudPositions = map
                    rebuildMergedCloudSnapshot()
                }
            )
        }

        val decoyKey = "$roomCode|${myConfirmedRole.name}|${meta.snapshot.revealActive}"
        if (decoyKey != lastDecoySubscriptionKey) {
            lastDecoySubscriptionKey = decoyKey
            cloudDecoyListeners.forEach { it.remove() }
            cloudDecoyListeners = cloudRepo.listenDecoyBursts(
                roomCode = roomCode,
                myRole = myConfirmedRole,
                revealActive = meta.snapshot.revealActive,
                onBursts = { bursts ->
                    latestDecoyBursts = bursts
                    rebuildMergedCloudSnapshot()
                }
            )
        }

        val burstKey = "$roomCode|${myConfirmedRole.name}"
        if (burstKey != lastBurstSubscriptionKey) {
            lastBurstSubscriptionKey = burstKey
            cloudBurstListeners.forEach { it.remove() }
            val regs = mutableListOf<ListenerRegistration>()
            cloudRepo.listenVoiceBursts(roomCode, ChatChannel.GENERAL, null, cloudSessionStartedMs) { burst ->
                if (burst.senderId != myUid) cloudWalkie.enqueueIncomingBurst(burst)
            }?.let { regs += it }
            cloudRepo.listenVoiceBursts(roomCode, ChatChannel.TEAM, myConfirmedRole, cloudSessionStartedMs) { burst ->
                if (burst.senderId != myUid) cloudWalkie.enqueueIncomingBurst(burst)
            }?.let { regs += it }
            cloudBurstListeners = regs

            cloudChatTeamJob?.cancel()
            cloudChatTeamJob = viewModelScope.launch {
                cloudRepo.observeChatChannel(roomCode, ChatChannel.TEAM, myConfirmedRole).collect { msgs ->
                    teamCloudMessages = msgs
                    mergeCloudChatMessages()
                }
            }

            walkieLockTeamJob?.cancel()
            walkieLockTeamJob = viewModelScope.launch {
                cloudRepo.observeWalkieLock(roomCode, ChatChannel.TEAM, myConfirmedRole).collect { lock ->
                    val spk = if (lock != null && !lock.isExpired()) {
                        ActiveSpeaker(
                            senderId = lock.speakerUid,
                            senderName = lock.speakerName,
                            senderRole = lock.speakerRole,
                            channel = ChatChannel.TEAM,
                            lastPacketMs = lock.updatedAtMs
                        )
                    } else null
                    _uiState.update { it.copy(walkieFloorTeam = spk) }
                }
            }
        }
    }

    private fun mergeCloudChatMessages() {
        val merged = (generalCloudMessages + teamCloudMessages)
            .distinctBy { it.id }
            .sortedBy { it.timestampMs }
            .takeLast(160)
        val newIds = merged.map { it.id }.toSet()
        if (initializedChatOnce && newIds == lastCloudSeenMessageIds) return

        val myUid = _uiState.value.playerId
        val unreadDelta = if (!initializedChatOnce) {
            initializedChatOnce = true
            0
        } else {
            val fresh = merged.count { it.id !in lastCloudSeenMessageIds && it.senderId != myUid }
            if (_uiState.value.isChatOpen) 0 else fresh
        }
        lastCloudSeenMessageIds = newIds
        _uiState.update { state ->
            val nextUnread = if (state.isChatOpen) 0 else state.unreadChatCount + unreadDelta
            if (state.chatMessages == merged && state.unreadChatCount == nextUnread) state
            else state.copy(chatMessages = merged, unreadChatCount = nextUnread)
        }
    }

    private fun rebuildMergedCloudSnapshot() {
        val meta = latestCloudMeta ?: return
        val combinedPlayers = latestCloudPlayers.map { p ->
            val pos = latestCloudPositions[p.id]
            val out = if (pos != null && (meta.snapshot.phase == GamePhase.HIDING || meta.snapshot.phase == GamePhase.SEEKING)) {
                !GeoMath.isInsideArea(pos.location, meta.snapshot.area, meta.snapshot.shrinkProgress, meta.snapshot.invertedShrinkActive)
            } else p.outOfZone
            p.copy(
                location = pos?.location,
                accuracyMeters = pos?.accuracyMeters ?: 0f,
                lastUpdatedMs = pos?.updatedAtMs ?: p.lastUpdatedMs,
                outOfZone = out,
                inStealthZone = pos?.inStealthZone ?: p.inStealthZone
            )
        }
        val evaluated = evaluateHunterSeparation(combinedPlayers, meta.snapshot.rules)
        val myUid = _uiState.value.playerId
        val myUpdated = evaluated.firstOrNull { it.id == myUid }
        val now = System.currentTimeMillis()
        if (myUpdated != null && myUpdated.role == PlayerRole.HUNTER && myUpdated.separatedFromHunters &&
            now - lastSeparationVibrateMs > 8000L
        ) {
            lastSeparationVibrateMs = now
            vibratePulse(long = true)
        }
        val activeDecoys = latestDecoyBursts.filter { burst ->
            if (myUpdated?.role == PlayerRole.HIDER || burst.ownerUid == myUid) true
            else (meta.snapshot.revealActive && burst.armed) || (burst.showNow && burst.activeUntilMs > now)
        }
        _uiState.update { state ->
            val cur = state.match
            val nextMatch = meta.snapshot.copy(
                players = evaluated,
                decoyBursts = activeDecoys,
                mapCoins = latestMapCoins,
                // Keep smoother client-side countdown if in active play
                phaseRemainingSeconds = if (cur != null && cur.phase == meta.snapshot.phase && !meta.snapshot.isPaused && abs(cur.phaseRemainingSeconds - meta.snapshot.phaseRemainingSeconds) <= 2) cur.phaseRemainingSeconds else meta.snapshot.phaseRemainingSeconds,
                seekingElapsedSeconds = if (cur != null && cur.phase == meta.snapshot.phase && !meta.snapshot.isPaused && abs(cur.seekingElapsedSeconds - meta.snapshot.seekingElapsedSeconds) <= 2) cur.seekingElapsedSeconds else meta.snapshot.seekingElapsedSeconds
            )
            if (state.match == nextMatch) state else state.copy(match = nextMatch)
        }
    }

    private fun tickCloudClientDisplay() {
        val meta = latestCloudMeta ?: return
        if (meta.snapshot.isPaused || meta.phaseStartMs <= 0L) return
        val phase = meta.snapshot.phase
        if (phase != GamePhase.HIDING && phase != GamePhase.SEEKING) return
        val now = System.currentTimeMillis()
        val elapsedSec = ((now - meta.phaseStartMs) / 1000L).toInt().coerceAtLeast(0)
        val rules = meta.snapshot.rules
        if (phase == GamePhase.HIDING) {
            val remaining = (rules.hideDurationSeconds - elapsedSec).coerceAtLeast(0)
            _uiState.update { st ->
                val cur = st.match ?: return@update st
                if (cur.phaseRemainingSeconds == remaining && cur.nextRevealInSeconds == remaining) st
                else st.copy(match = cur.copy(phaseRemainingSeconds = remaining, nextRevealInSeconds = remaining))
            }
        } else {
            val totalRemaining = (rules.matchDurationSeconds - elapsedSec).coerceAtLeast(0)
            val cycleIndex = elapsedSec / rules.revealIntervalSeconds.coerceAtLeast(1)
            val cyclePos = elapsedSec % rules.revealIntervalSeconds.coerceAtLeast(1)
            val blackoutActive = meta.snapshot.radarBlackoutUntilMs > now
            val shadowActive = meta.snapshot.shadowZoneUntilMs > now
            val revealActive = !blackoutActive && cyclePos < rules.revealDurationSeconds
            val revealLeft = if (revealActive) rules.revealDurationSeconds - cyclePos else 0
            val nextRevealIn = rules.revealIntervalSeconds - cyclePos
            val stealthActive = shadowActive || (revealActive &&
                meta.snapshot.stealthZonePresent &&
                cycleIndex == meta.snapshot.stealthZoneRevealCycle)
            val baseShrink = if (meta.snapshot.area.shrinkEnabled && meta.snapshot.area.type != AreaType.CITY) {
                min(1.0, elapsedSec.toDouble() / meta.snapshot.area.shrinkDurationSeconds.coerceAtLeast(1))
            } else 0.0
            val shrinkProg = (baseShrink + meta.snapshot.flashShrinkBonusProgress).coerceIn(0.0, 1.0)
            val updatedSnap = meta.snapshot.copy(
                seekingElapsedSeconds = elapsedSec,
                phaseRemainingSeconds = totalRemaining,
                revealActive = revealActive,
                revealRemainingSeconds = revealLeft,
                nextRevealInSeconds = nextRevealIn,
                stealthZoneActive = stealthActive,
                shrinkProgress = shrinkProg
            )
            updateLocalStealthAndMultiCloneLifecycle(updatedSnap)
            _uiState.value.myFix?.point?.let { evaluateLocalCoinAndZoneProximity(it) }
            _uiState.update { st ->
                val cur = st.match ?: return@update st
                if (cur.phaseRemainingSeconds == totalRemaining &&
                    cur.revealActive == revealActive &&
                    cur.revealRemainingSeconds == revealLeft &&
                    cur.nextRevealInSeconds == nextRevealIn &&
                    cur.stealthZoneActive == stealthActive &&
                    abs(cur.shrinkProgress - shrinkProg) < 0.001
                ) st
                else st.copy(
                    match = cur.copy(
                        seekingElapsedSeconds = elapsedSec,
                        phaseRemainingSeconds = totalRemaining,
                        revealActive = revealActive,
                        revealRemainingSeconds = revealLeft,
                        nextRevealInSeconds = nextRevealIn,
                        stealthZoneActive = stealthActive,
                        shrinkProgress = shrinkProg
                    )
                )
            }
        }
    }

    private fun tickCloudHostMatch(roomCode: String) {
        val meta = latestCloudMeta ?: return
        val match = meta.snapshot
        if (match.isPaused || match.phase == GamePhase.LOBBY || match.phase == GamePhase.FINISHED) return
        if (meta.phaseStartMs <= 0L) return

        val now = System.currentTimeMillis()
        val elapsedSec = ((now - meta.phaseStartMs) / 1000L).toInt().coerceAtLeast(0)
        val rules = match.rules

        if (match.phase == GamePhase.HIDING) {
            val remaining = (rules.hideDurationSeconds - elapsedSec).coerceAtLeast(0)
            if (remaining <= 0) {
                phaseStartMs = now
                lastCloudHostPhase = GamePhase.SEEKING
                lastCloudHostRevealState = true
                val stealthAtStart = match.stealthZonePresent && match.stealthZoneRevealCycle == 0
                lastCloudHostStealthState = stealthAtStart
                lastCloudSyncWriteMs = now
                lastCoinSpawnMs = 0L
                viewModelScope.launch {
                    cloudRepo.updateRoomFields(
                        roomCode,
                        mapOf(
                            "phase" to GamePhase.SEEKING.name,
                            "phaseStartMs" to now,
                            "seekingElapsedSeconds" to 0,
                            "phaseRemainingSeconds" to rules.matchDurationSeconds,
                            "revealActive" to true,
                            "revealRemainingSeconds" to rules.revealDurationSeconds,
                            "nextRevealInSeconds" to rules.revealIntervalSeconds,
                            "stealthZoneActive" to stealthAtStart,
                            "shrinkProgress" to 0.0
                        )
                    )
                    if (rules.coinsShopEnabled) {
                        maintainHostCoins(roomCode, match, 0.0, now, forceInitial = true)
                    }
                }
                vibratePulse(long = true)
                showBanner("¡Se acabó el escondite! Ubicaciones visibles ${rules.revealDurationSeconds}s")
            } else {
                _uiState.update { st ->
                    st.copy(match = st.match?.copy(phaseRemainingSeconds = remaining, nextRevealInSeconds = remaining))
                }
                if (now - lastCloudSyncWriteMs >= 10_000L) {
                    lastCloudSyncWriteMs = now
                    viewModelScope.launch {
                        cloudRepo.updateRoomFields(
                            roomCode,
                            mapOf("phaseRemainingSeconds" to remaining, "nextRevealInSeconds" to remaining)
                        )
                    }
                }
            }
        } else if (match.phase == GamePhase.SEEKING) {
            val totalRemaining = (rules.matchDurationSeconds - elapsedSec).coerceAtLeast(0)
            if (totalRemaining <= 0) {
                finishMatch(WinnerTeam.HIDERS)
                showBanner("¡Tiempo cumplido! Ganan los escondidos")
                return
            }

            val shouldAutoFlash = match.effectiveShrinkActive &&
                match.flashShrinkEnabled &&
                match.flashShrinkTriggerAtSec > 0 &&
                elapsedSec >= match.flashShrinkTriggerAtSec &&
                match.lastFlashShrinkId == 0L
            val nextBonus = if (shouldAutoFlash) {
                (match.flashShrinkBonusProgress + 0.22).coerceAtMost(1.0)
            } else match.flashShrinkBonusProgress

            val cycleIndex = elapsedSec / rules.revealIntervalSeconds.coerceAtLeast(1)
            val cyclePos = elapsedSec % rules.revealIntervalSeconds.coerceAtLeast(1)
            val blackoutActive = match.radarBlackoutUntilMs > now
            val shadowActive = match.shadowZoneUntilMs > now
            val revealActive = !blackoutActive && cyclePos < rules.revealDurationSeconds
            val revealLeft = if (revealActive) rules.revealDurationSeconds - cyclePos else 0
            val nextRevealIn = rules.revealIntervalSeconds - cyclePos
            val stealthActive = shadowActive || (revealActive &&
                match.stealthZonePresent &&
                cycleIndex == match.stealthZoneRevealCycle)
            val baseShrink = if (match.effectiveShrinkActive) {
                min(1.0, elapsedSec.toDouble() / match.area.shrinkDurationSeconds.coerceAtLeast(1))
            } else 0.0
            val shrinkProg = (baseShrink + nextBonus).coerceIn(0.0, 1.0)

            val revealChanged = revealActive != lastCloudHostRevealState ||
                stealthActive != lastCloudHostStealthState ||
                lastCloudHostPhase != GamePhase.SEEKING ||
                shouldAutoFlash
            lastCloudHostPhase = GamePhase.SEEKING
            lastCloudHostRevealState = revealActive
            lastCloudHostStealthState = stealthActive

            val updatedSnap = match.copy(
                seekingElapsedSeconds = elapsedSec,
                phaseRemainingSeconds = totalRemaining,
                revealActive = revealActive,
                revealRemainingSeconds = revealLeft,
                nextRevealInSeconds = nextRevealIn,
                stealthZoneActive = stealthActive,
                shrinkProgress = shrinkProg,
                flashShrinkBonusProgress = nextBonus,
                lastFlashShrinkId = if (shouldAutoFlash) now else match.lastFlashShrinkId,
                lastFlashShrinkBy = if (shouldAutoFlash) "AUTO" else match.lastFlashShrinkBy
            )
            updateLocalStealthAndMultiCloneLifecycle(updatedSnap)
            _uiState.value.myFix?.point?.let { evaluateLocalCoinAndZoneProximity(it) }

            if (rules.coinsShopEnabled) {
                maintainHostCoins(roomCode, updatedSnap, shrinkProg, now)
            }

            _uiState.update { st ->
                st.copy(
                    match = st.match?.copy(
                        seekingElapsedSeconds = elapsedSec,
                        phaseRemainingSeconds = totalRemaining,
                        revealActive = revealActive,
                        revealRemainingSeconds = revealLeft,
                        nextRevealInSeconds = nextRevealIn,
                        stealthZoneActive = stealthActive,
                        shrinkProgress = shrinkProg,
                        flashShrinkBonusProgress = nextBonus,
                        lastFlashShrinkId = if (shouldAutoFlash) now else st.match.lastFlashShrinkId,
                        lastFlashShrinkBy = if (shouldAutoFlash) "AUTO" else st.match.lastFlashShrinkBy
                    )
                )
            }

            if (revealChanged || now - lastCloudSyncWriteMs >= 8_000L) {
                lastCloudSyncWriteMs = now
                val payload = mutableMapOf<String, Any>(
                    "seekingElapsedSeconds" to elapsedSec,
                    "phaseRemainingSeconds" to totalRemaining,
                    "revealActive" to revealActive,
                    "revealRemainingSeconds" to revealLeft,
                    "nextRevealInSeconds" to nextRevealIn,
                    "stealthZoneActive" to stealthActive,
                    "shrinkProgress" to shrinkProg
                )
                if (shouldAutoFlash) {
                    payload["flashShrinkBonusProgress"] = nextBonus
                    payload["lastFlashShrinkId"] = now
                    payload["lastFlashShrinkBy"] = "AUTO"
                }
                viewModelScope.launch {
                    cloudRepo.updateRoomFields(roomCode, payload)
                }
            }
        }
    }

    private fun checkCloudAllHidersFound(roomCode: String, players: List<PlayerState>) {
        val meta = latestCloudMeta ?: return
        if (meta.snapshot.phase != GamePhase.SEEKING) return
        val hiders = players.filter { it.role == PlayerRole.HIDER }
        if (hiders.isNotEmpty() && hiders.all { it.found }) {
            finishMatch(WinnerTeam.HUNTERS)
            showBanner("¡Todos los escondidos encontrados! Ganan los cazadores")
        }
    }

    fun togglePlayerRole(playerId: String) {
        val state = _uiState.value
        val match = state.match ?: return
        val isOwnComp = playerId.startsWith("${state.playerId}_c")
        if (!state.isHostMode && !(match.phase == GamePhase.LOBBY && isOwnComp)) return
        val target = match.players.firstOrNull { it.id == playerId } ?: return
        val nextRole = if (target.role == PlayerRole.HIDER) PlayerRole.HUNTER else PlayerRole.HIDER
        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.updatePlayerFields(match.roomCode, playerId, mapOf("role" to nextRole.name))
                if ((playerId == state.playerId || isOwnComp) && state.myFix != null) {
                    cloudRepo.writePosition(
                        match.roomCode, playerId, nextRole, target.found, state.myFix.point, state.myFix.accuracyMeters
                    )
                }
            }
        } else {
            _uiState.update { st ->
                val m = st.match ?: return@update st
                st.copy(match = m.copy(players = m.players.map { if (it.id == playerId) it.copy(role = nextRole) else it }))
            }
            if (playerId == state.playerId) {
                state.myPlayer?.let { walkieEngine.updateIdentity(it.id, it.name, nextRole) }
            }
        }
    }

    fun addManualRemotePlayer(name: String, role: PlayerRole) {
        val state = _uiState.value
        if (!state.isHostMode || state.isCloudMode) return
        val clean = name.trim().take(24)
        if (clean.isBlank()) return
        val id = "rem_${Random.nextInt(10000, 99999)}"
        _uiState.update { st ->
            val match = st.match ?: return@update st
            st.copy(
                match = match.copy(
                    players = match.players + PlayerState(
                        id = id, name = clean, role = role,
                        powerUpUsesLeft = match.rules.soundPowerUpUsesPerHunter
                    )
                )
            )
        }
    }

    fun removePlayer(playerId: String) {
        val state = _uiState.value
        val match = state.match ?: return
        val isOwnComp = playerId.startsWith("${state.playerId}_c")
        if (!state.isHostMode && !isOwnComp) return
        val target = match.players.firstOrNull { it.id == playerId } ?: return
        if (target.isHost) return
        if (state.activeLocalPlayerId == playerId) {
            _uiState.update { it.copy(activeLocalPlayerId = it.playerId) }
        }
        if (state.isCloudMode) {
            viewModelScope.launch {
                if (isOwnComp) cloudRepo.removeCompanionPlayer(match.roomCode, playerId)
                else cloudRepo.removePlayerByHost(match.roomCode, playerId)
            }
        } else {
            _uiState.update { st ->
                st.copy(match = st.match?.copy(players = st.match.players.filterNot { it.id == playerId }))
            }
        }
    }

    fun addLocalCompanion(name: String, role: PlayerRole) {
        val state = _uiState.value
        val match = state.match ?: return
        if (match.phase != GamePhase.LOBBY) {
            showBanner("Solo puedes añadir jugadores en este móvil en la sala de espera.")
            return
        }
        val clean = name.trim().take(24)
        if (clean.isBlank()) {
            showBanner("Escribe un nombre para el jugador.")
            return
        }
        val existingCompanions = match.players.filter { it.id.startsWith("${state.playerId}_c") }
        if (existingCompanions.size >= 6) {
            showBanner("Máximo 6 jugadores adicionales en el mismo móvil.")
            return
        }
        var nextIdx = 1
        val used = existingCompanions.map { it.id }.toSet()
        while ("${state.playerId}_c$nextIdx" in used) nextIdx++
        val compId = "${state.playerId}_c$nextIdx"

        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.addCompanionPlayer(match.roomCode, compId, clean, role, match.rules)
                    .onSuccess {
                        showBanner("$clean añadido a este móvil (${role.label})")
                        state.myFix?.let { fix -> pushMyLocation(fix, force = true) }
                    }
                    .onFailure {
                        showBanner("No se pudo añadir el jugador a este móvil.")
                    }
            }
        } else {
            _uiState.update { st ->
                val cur = st.match ?: return@update st
                st.copy(
                    match = cur.copy(
                        players = cur.players + PlayerState(
                            id = compId,
                            name = clean,
                            role = role,
                            powerUpUsesLeft = cur.rules.soundPowerUpUsesPerHunter,
                            compassUsesLeft = cur.rules.compassPowerUpUsesPerHunter,
                            multiCloneUsesLeft = cur.rules.multiCloneUsesPerHider
                        )
                    )
                )
            }
            showBanner("$clean añadido a este móvil (${role.label})")
        }
    }

    fun selectActiveLocalPlayer(playerId: String) {
        val state = _uiState.value
        val valid = playerId == state.playerId || playerId.startsWith("${state.playerId}_c")
        if (!valid) return
        if (state.match?.players?.any { it.id == playerId } != true) return
        _uiState.update { it.copy(activeLocalPlayerId = playerId) }
    }

    fun setThemeMode(mode: ThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
        viewModelScope.launch { prefs.saveThemeMode(mode) }
    }

    fun toggleThemeMode() {
        val next = when (_uiState.value.themeMode) {
            ThemeMode.DARK -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.DARK
            ThemeMode.SYSTEM -> ThemeMode.LIGHT
        }
        setThemeMode(next)
    }

    fun ensureStreetAccessibilityAnalyzed(area: AreaConfig, force: Boolean = false) {
        if (area.type == AreaType.CITY || !area.shrinkEnabled) return
        val key = "${area.type.name}_${(area.center.lat * 1000).toInt()}_${(area.center.lng * 1000).toInt()}_${area.initialRadiusMeters.toInt()}_${area.polygon.size}"
        if (!force && lastAnalyzedAreaKey == key && _uiState.value.streetAccessibility != null) return
        val cached = StreetAccessibilityAnalyzer.getCached(area)
        if (cached != null) {
            lastAnalyzedAreaKey = key
            _uiState.update { it.copy(streetAccessibility = cached) }
            return
        }
        lastAnalyzedAreaKey = key
        streetAnalysisJob?.cancel()
        streetAnalysisJob = viewModelScope.launch {
            val result = StreetAccessibilityAnalyzer.analyzeArea(area)
            _uiState.update { it.copy(streetAccessibility = result) }
        }
    }

    fun updateRoomBriefingEnabled(enabled: Boolean) {
        val state = _uiState.value
        val match = state.match ?: return
        if (!state.isHostMode) return
        val updatedRules = match.rules.copy(briefingEnabled = enabled)
        _uiState.update { st ->
            st.copy(
                draft = st.draft.copy(rules = st.draft.rules.copy(briefingEnabled = enabled)),
                match = st.match?.copy(rules = updatedRules)
            )
        }
        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.updateRoomFields(
                    match.roomCode,
                    mapOf("rules.briefingEnabled" to enabled)
                )
            }
        }
    }

    fun startMatch(): Boolean {
        val state = _uiState.value
        val match = state.match ?: return false
        if (!state.isHostMode) return false
        if (match.players.isEmpty()) return false
        val now = System.currentTimeMillis()
        phaseStartMs = now
        pausedAtElapsedMs = 0L
        lastCloudHostPhase = GamePhase.HIDING
        lastCloudHostRevealState = false
        lastCloudHostStealthState = false
        lastCloudSyncWriteMs = now
        myMultiCloneShowUntilMs = 0L
        myMultiCloneArmedPendingReveal = false
        myMultiCloneSawRevealOpen = false
        latestDecoyBursts = emptyList()
        latestMapCoins = emptyList()
        claimingCoinIds.clear()
        lastCoinSpawnMs = 0L
        dismissProximityCompass()

        // Roll Inverted Shrink (only for shrink-enabled CIRCLE/CUSTOM modes: RANDOM = 1 in 5)
        val canShrink = match.area.shrinkEnabled && match.area.type != AreaType.CITY
        val invertedActive = canShrink && when (match.area.shrinkDirection) {
            ShrinkDirection.INVERTED -> true
            ShrinkDirection.NORMAL -> false
            ShrinkDirection.RANDOM -> Random.nextInt(5) == 0
        }
        // Roll Flash Shrink event (1 in 4 matches in shrink-enabled modes)
        val flashEnabled = canShrink && Random.nextInt(4) == 0
        val flashTriggerSec = if (flashEnabled) {
            val minSec = (match.rules.matchDurationSeconds * 0.22).toInt().coerceAtLeast(30)
            val maxSec = (match.rules.matchDurationSeconds * 0.70).toInt().coerceAtLeast(minSec + 10)
            Random.nextInt(minSec, maxSec + 1)
        } else -1

        // Roll 1-in-3 chance for a random Stealth Circle appearing on 1 random radar cycle
        val stealthPresent = Random.nextInt(3) == 0
        val stealthCenter = if (stealthPresent) {
            GeoMath.randomPointInsideArea(match.area, rawShrinkProgress = 0.0, marginFactor = 0.72, invertedShrink = invertedActive)
        } else null
        val stealthRadius = if (stealthPresent) {
            (GeoMath.approximateActiveRadiusMeters(match.area, 0.0) * 0.16).coerceIn(25.0, 50.0)
        } else 35.0
        val totalCycles = (match.rules.matchDurationSeconds / match.rules.revealIntervalSeconds.coerceAtLeast(1)).coerceAtLeast(1)
        val stealthCycle = if (stealthPresent) Random.nextInt(totalCycles) else -1

        if (state.isCloudMode) {
            val roomFields = mapOf<String, Any>(
                "phase" to GamePhase.HIDING.name,
                "phaseStartMs" to now,
                "pausedAtElapsedMs" to 0L,
                "phaseRemainingSeconds" to match.rules.hideDurationSeconds,
                "seekingElapsedSeconds" to 0,
                "revealActive" to false,
                "revealRemainingSeconds" to 0,
                "nextRevealInSeconds" to match.rules.hideDurationSeconds,
                "shrinkProgress" to 0.0,
                "paused" to false,
                "winner" to WinnerTeam.NONE.name,
                "lastAlarmId" to 0L,
                "lastAlarmBy" to "",
                "lastAlarmAtMs" to 0L,
                "lastCompassId" to 0L,
                "lastCompassBy" to "",
                "lastCompassUid" to "",
                "lastCompassLat" to 0.0,
                "lastCompassLng" to 0.0,
                "lastCompassExpiresAtMs" to 0L,
                "stealthZonePresent" to stealthPresent,
                "stealthZoneLat" to (stealthCenter?.lat ?: 0.0),
                "stealthZoneLng" to (stealthCenter?.lng ?: 0.0),
                "stealthZoneRadiusMeters" to stealthRadius,
                "stealthZoneRevealCycle" to stealthCycle,
                "stealthZoneActive" to false,
                "lastMultiCloneId" to 0L,
                "lastMultiCloneAtMs" to 0L,
                "invertedShrinkActive" to invertedActive,
                "flashShrinkEnabled" to flashEnabled,
                "flashShrinkTriggerAtSec" to flashTriggerSec,
                "flashShrinkBonusProgress" to 0.0,
                "lastFlashShrinkId" to 0L,
                "lastFlashShrinkBy" to "",
                "radarBlackoutUntilMs" to 0L,
                "shadowZoneUntilMs" to 0L,
                "lastShopEventId" to 0L,
                "lastShopEventBy" to "",
                "lastShopEventLabel" to ""
            )
            lastPushedFound = false
            lastPushedInStealth = false
            lastProcessedCompassRequestId = 0L
            _uiState.update {
                it.copy(
                    lastProcessedAlarmId = 0L,
                    lastRevealAlertState = false,
                    amIInStealthZone = false,
                    myMultiCloneActiveUntilMs = 0L,
                    isShopOpen = false,
                    nearbyCoin = null,
                    outOfZoneInnerRing = false
                )
            }
            viewModelScope.launch {
                cloudRepo.resetMatchAtomic(
                    roomCode = match.roomCode,
                    roomFields = roomFields,
                    playerIds = match.players.map { it.id },
                    powerUpUsesPerHunter = match.rules.soundPowerUpUsesPerHunter,
                    compassUsesPerHunter = match.rules.compassPowerUpUsesPerHunter,
                    multiCloneUsesPerHider = match.rules.multiCloneUsesPerHider
                ).onFailure { err ->
                    showBanner(friendlyFirebaseError(err, "No se pudo iniciar la partida"))
                }
            }
            vibratePulse(long = true)
            return true
        }

        _uiState.update {
            it.copy(
                lastProcessedAlarmId = 0L,
                amIInStealthZone = false,
                myMultiCloneActiveUntilMs = 0L,
                isShopOpen = false,
                nearbyCoin = null,
                outOfZoneInnerRing = false,
                match = match.copy(
                    phase = GamePhase.HIDING,
                    phaseRemainingSeconds = match.rules.hideDurationSeconds,
                    seekingElapsedSeconds = 0,
                    revealActive = false,
                    revealRemainingSeconds = 0,
                    nextRevealInSeconds = match.rules.hideDurationSeconds,
                    shrinkProgress = 0.0,
                    isPaused = false,
                    winner = WinnerTeam.NONE,
                    lastAlarmId = 0L,
                    lastAlarmBy = "",
                    lastAlarmAtMs = 0L,
                    lastCompassId = 0L,
                    lastCompassBy = "",
                    lastCompassUid = "",
                    lastCompassLat = 0.0,
                    lastCompassLng = 0.0,
                    lastCompassExpiresAtMs = 0L,
                    stealthZonePresent = stealthPresent,
                    stealthZoneCenter = stealthCenter,
                    stealthZoneRadiusMeters = stealthRadius,
                    stealthZoneRevealCycle = stealthCycle,
                    stealthZoneActive = false,
                    lastMultiCloneId = 0L,
                    lastMultiCloneAtMs = 0L,
                    invertedShrinkActive = invertedActive,
                    flashShrinkEnabled = flashEnabled,
                    flashShrinkTriggerAtSec = flashTriggerSec,
                    flashShrinkBonusProgress = 0.0,
                    lastFlashShrinkId = 0L,
                    lastFlashShrinkBy = "",
                    radarBlackoutUntilMs = 0L,
                    shadowZoneUntilMs = 0L,
                    lastShopEventId = 0L,
                    lastShopEventBy = "",
                    lastShopEventLabel = "",
                    mapCoins = emptyList(),
                    decoyBursts = emptyList(),
                    players = match.players.map { p ->
                        p.copy(
                            found = false,
                            outOfZone = false,
                            inStealthZone = false,
                            multiCloneArmed = false,
                            coins = 0,
                            separatedFromHunters = false,
                            maxHunterDistanceMeters = 0.0,
                            powerUpUsesLeft = match.rules.soundPowerUpUsesPerHunter,
                            compassUsesLeft = match.rules.compassPowerUpUsesPerHunter,
                            multiCloneUsesLeft = match.rules.multiCloneUsesPerHider
                        )
                    }
                )
            )
        }
        vibratePulse(long = true)
        startHostTicker()
        return true
    }

    fun triggerSoundAlarmPowerUp() {
        val state = _uiState.value
        val match = state.match ?: return
        if (!match.rules.soundPowerUpEnabled || match.phase != GamePhase.SEEKING) return
        if (state.isCloudMode) {
            if (match.seekingElapsedSeconds < match.rules.soundPowerUpUnlockAfterSeconds) {
                val left = match.rules.soundPowerUpUnlockAfterSeconds - match.seekingElapsedSeconds
                showBanner("Alarma disponible en ${GeoMath.formatClock(left)}")
                return
            }
            val me = state.myPlayer ?: return
            if (me.role != PlayerRole.HUNTER || me.powerUpUsesLeft <= 0) return
            val newAlarmId = max(match.lastAlarmId + 1L, System.currentTimeMillis())
            viewModelScope.launch {
                cloudRepo.updatePlayerFields(
                    match.roomCode, me.id,
                    mapOf("powerUpUsesLeft" to (me.powerUpUsesLeft - 1).coerceAtLeast(0))
                )
                cloudRepo.triggerAlarm(match.roomCode, newAlarmId, me.name)
                    .onFailure { err -> showBanner(friendlyFirebaseError(err, "No se pudo activar la alarma")) }
            }
            showBanner("¡Alarma sonora enviada a los escondidos!")
        } else if (state.isHostMode) {
            triggerAlarmInternal(state.effectivePlayerId)
        } else {
            viewModelScope.launch {
                client.triggerSoundAlarm(state.connectedHostIp, state.connectedHostPort, state.effectivePlayerId)
                    .onFailure { showBanner(it.message ?: "No se pudo activar la alarma") }
            }
        }
    }

    private fun triggerAlarmInternal(callerId: String): Boolean {
        val state = _uiState.value
        val match = state.match ?: return false
        if (!match.rules.soundPowerUpEnabled || match.phase != GamePhase.SEEKING) return false
        if (match.seekingElapsedSeconds < match.rules.soundPowerUpUnlockAfterSeconds) {
            val left = match.rules.soundPowerUpUnlockAfterSeconds - match.seekingElapsedSeconds
            showBanner("Alarma disponible en ${GeoMath.formatClock(left)}")
            return false
        }
        val caller = match.players.firstOrNull { it.id == callerId } ?: return false
        if (caller.role != PlayerRole.HUNTER || caller.powerUpUsesLeft <= 0) return false
        val now = System.currentTimeMillis()
        val newAlarmId = max(match.lastAlarmId + 1L, now)
        _uiState.update {
            it.copy(
                match = match.copy(
                    players = match.players.map { p ->
                        if (p.id == callerId) p.copy(powerUpUsesLeft = (p.powerUpUsesLeft - 1).coerceAtLeast(0)) else p
                    },
                    lastAlarmId = newAlarmId,
                    lastAlarmBy = caller.name,
                    lastAlarmAtMs = now,
                    serverTimeMs = now
                )
            )
        }
        showBanner("¡Alarma sonora activada por ${caller.name}!")
        handleAlarmIfNeeded(newAlarmId, caller.name)
        return true
    }

    private fun handleAlarmIfNeeded(alarmId: Long, triggeredBy: String) {
        if (alarmId <= 0L || alarmId <= _uiState.value.lastProcessedAlarmId) return
        _uiState.update { it.copy(lastProcessedAlarmId = alarmId) }
        val me = _uiState.value.myPlayer
        if (me != null && me.role == PlayerRole.HIDER && !me.found) {
            AlarmHelper.triggerLoudAlarm(appContext, triggeredBy, viewModelScope)
            showBanner("¡ALARMA SONORA! Activada por $triggeredBy")
        }
    }

    // -------- New Power-Ups: Proximity Compass, Stealth Circle & GPS Multi-Clone --------

    fun triggerProximityCompass() {
        val state = _uiState.value
        val match = state.match ?: return
        val me = state.myPlayer ?: return
        if (me.role != PlayerRole.HUNTER) return
        if (!match.rules.compassPowerUpEnabled || match.phase != GamePhase.SEEKING) return
        if (!match.isCompassWindowOpen) {
            showBanner("La brújula solo puede usarse antes de los 2/3 de la partida")
            announceEvent("La brújula de proximidad ya está bloqueada. Solo funciona antes de dos tercios de la partida.")
            return
        }
        if (me.compassUsesLeft <= 0) {
            showBanner("No te quedan usos de la brújula")
            return
        }
        val myPoint = state.myFix?.point ?: me.location
        if (myPoint == null) {
            showBanner("Esperando señal GPS para usar la brújula")
            return
        }

        val durationSec = match.rules.compassDurationSeconds.coerceIn(10, 60)
        compassSensor.start()
        val requestId = max(match.lastCompassId + 1L, System.currentTimeMillis())
        lastProcessedCompassRequestId = requestId

        _uiState.update {
            it.copy(
                compassActive = true,
                compassRemainingSeconds = durationSec,
                compassTargetBearingDeg = null,
                compassTargetDistanceMeters = null,
                compassSensorAvailable = compassSensor.isAvailable
            )
        }

        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.updatePlayerFields(
                    match.roomCode, me.id,
                    mapOf("compassUsesLeft" to (me.compassUsesLeft - 1).coerceAtLeast(0))
                )
                cloudRepo.triggerCompass(match.roomCode, requestId, me.name, myPoint, durationSec)
                    .onFailure { err ->
                        dismissProximityCompass()
                        showBanner(friendlyFirebaseError(err, "No se pudo activar la brújula"))
                    }
            }
            compassReplyListener?.remove()
            compassReplyListener = cloudRepo.listenCompassReplies(match.roomCode, requestId) { replies ->
                val closest = replies.minByOrNull { it.distanceMeters }
                if (closest != null) {
                    _uiState.update {
                        it.copy(
                            compassTargetBearingDeg = closest.bearingDeg,
                            compassTargetDistanceMeters = closest.distanceMeters
                        )
                    }
                }
            }
        } else {
            // Local Wi-Fi / single-device fallback computes nearest non-stealth active hider directly
            val targets = match.players.filter {
                it.role == PlayerRole.HIDER && !it.found && it.location != null &&
                    !(match.stealthZoneActive && it.inStealthZone)
            }
            val closest = targets.minByOrNull { GeoMath.distanceMeters(myPoint, it.location!!) }
            if (closest?.location != null) {
                _uiState.update {
                    it.copy(
                        compassTargetBearingDeg = GeoMath.bearingDegrees(myPoint, closest.location),
                        compassTargetDistanceMeters = GeoMath.distanceMeters(myPoint, closest.location),
                        match = match.copy(
                            lastCompassId = requestId,
                            lastCompassBy = me.name,
                            players = match.players.map { p ->
                                if (p.id == me.id) p.copy(compassUsesLeft = (p.compassUsesLeft - 1).coerceAtLeast(0)) else p
                            }
                        )
                    )
                }
            }
        }

        compassJob?.cancel()
        compassJob = viewModelScope.launch {
            var left = durationSec
            while (left > 0 && isActive) {
                delay(1000L)
                left--
                _uiState.update { it.copy(compassRemainingSeconds = left) }
            }
            dismissProximityCompass()
        }
        showBanner("Brújula activada · gira el móvil para encontrar la señal")
    }

    fun dismissProximityCompass() {
        compassJob?.cancel()
        compassJob = null
        compassReplyListener?.remove()
        compassReplyListener = null
        compassSensor.stop()
        _uiState.update {
            it.copy(
                compassActive = false,
                compassRemainingSeconds = 0,
                compassTargetBearingDeg = null,
                compassTargetDistanceMeters = null
            )
        }
    }

    private fun handleIncomingCompassRequest(match: MatchSnapshot) {
        val reqId = match.lastCompassId
        if (reqId <= 0L || reqId <= lastProcessedCompassRequestId) return
        lastProcessedCompassRequestId = reqId

        val state = _uiState.value
        val me = state.myPlayer ?: return
        if (!state.isCloudMode || me.role != PlayerRole.HIDER || me.found) return
        if (System.currentTimeMillis() > match.lastCompassExpiresAtMs) return
        // Stealth circle shields hiders from the proximity compass too!
        if (state.amIInStealthZone && match.stealthZoneActive) return
        val myPoint = state.myFix?.point ?: return
        val hunterPoint = GeoPoint(match.lastCompassLat, match.lastCompassLng)
        val bearing = GeoMath.bearingDegrees(hunterPoint, myPoint)
        val distance = GeoMath.distanceMeters(hunterPoint, myPoint)
        viewModelScope.launch {
            cloudRepo.writeCompassReply(match.roomCode, reqId, bearing, distance)
        }
        showBanner("¡Un cazador usó la brújula de proximidad!")
    }

    fun triggerMultiClonePowerUp() {
        val state = _uiState.value
        val match = state.match ?: return
        val me = state.myPlayer ?: return
        if (me.role != PlayerRole.HIDER || me.found) return
        if (!match.rules.multiCloneEnabled || match.phase != GamePhase.SEEKING) return
        if (match.seekingElapsedSeconds < match.rules.multiCloneUnlockAfterSeconds) {
            val left = match.rules.multiCloneUnlockAfterSeconds - match.seekingElapsedSeconds
            showBanner("Multiclón GPS disponible en ${GeoMath.formatClock(left)}")
            return
        }
        if (me.multiCloneUsesLeft <= 0) {
            showBanner("No te quedan usos del Multiclón GPS")
            return
        }

        val myPoint = state.myFix?.point ?: me.location
        val decoys = GeoMath.generateSeparatedDecoyPoints(
            area = match.area,
            rawShrinkProgress = match.shrinkProgress,
            count = 10,
            excludePoint = myPoint,
            invertedShrink = match.invertedShrinkActive
        )
        val now = System.currentTimeMillis()
        val midScan = match.revealActive
        val activeUntil = if (midScan) now + 18_000L else 0L
        myMultiCloneShowUntilMs = activeUntil
        myMultiCloneArmedPendingReveal = !midScan
        myMultiCloneSawRevealOpen = midScan

        val cloneEventId = max(match.lastMultiCloneId + 1L, now)
        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.writeDecoyBurst(
                    roomCode = match.roomCode,
                    ownerName = me.name,
                    armed = !midScan,
                    showNow = midScan,
                    activeUntilMs = activeUntil,
                    points = decoys
                ).onSuccess {
                    cloudRepo.updatePlayerFields(
                        match.roomCode, me.id,
                        mapOf(
                            "multiCloneUsesLeft" to (me.multiCloneUsesLeft - 1).coerceAtLeast(0),
                            "multiCloneArmed" to !midScan
                        )
                    )
                    cloudRepo.triggerMultiCloneAnnouncement(match.roomCode, cloneEventId)
                }.onFailure { err ->
                    myMultiCloneShowUntilMs = 0L
                    myMultiCloneArmedPendingReveal = false
                    showBanner(friendlyFirebaseError(err, "No se pudo activar el Multiclón GPS"))
                }
            }
        } else {
            val burst = DecoyBurst(me.id, me.name, armed = !midScan, showNow = midScan, activeUntilMs = activeUntil, points = decoys)
            latestDecoyBursts = (latestDecoyBursts.filterNot { it.ownerUid == me.id } + burst)
            _uiState.update { st ->
                val cur = st.match ?: return@update st
                st.copy(
                    match = cur.copy(
                        lastMultiCloneId = cloneEventId,
                        lastMultiCloneAtMs = now,
                        decoyBursts = latestDecoyBursts,
                        players = cur.players.map { p ->
                            if (p.id == me.id) p.copy(
                                multiCloneUsesLeft = (p.multiCloneUsesLeft - 1).coerceAtLeast(0),
                                multiCloneArmed = !midScan
                            ) else p
                        }
                    )
                )
            }
        }
        _uiState.update { it.copy(myMultiCloneActiveUntilMs = activeUntil) }
        if (midScan) {
            showBanner("¡Multiclón activo! 10 señuelos visibles durante 18s")
        } else {
            showBanner("Multiclón armado · 10 copias aparecerán en el próximo radar")
        }
        vibratePulse(long = false)
    }

    private fun updateLocalStealthAndMultiCloneLifecycle(match: MatchSnapshot) {
        val state = _uiState.value
        val myFix = state.myFix
        val me = state.myPlayer
        val insideStealth = match.phase == GamePhase.SEEKING &&
            match.stealthZoneActive &&
            match.stealthZoneCenter != null &&
            myFix != null &&
            GeoMath.distanceMeters(myFix.point, match.stealthZoneCenter) <= match.stealthZoneRadiusMeters

        if (insideStealth != state.amIInStealthZone) {
            _uiState.update { it.copy(amIInStealthZone = insideStealth) }
            if (state.isCloudMode && me != null && me.role == PlayerRole.HIDER && myFix != null) {
                pushMyLocation(myFix, force = true)
            }
        }

        // Expire mid-scan 18s decoy burst or armed decoy burst once its radar closes
        val now = System.currentTimeMillis()
        val expiredNowBurst = myMultiCloneShowUntilMs in 1..now
        if (myMultiCloneArmedPendingReveal && match.revealActive) {
            myMultiCloneSawRevealOpen = true
        }
        val finishedArmedReveal = myMultiCloneArmedPendingReveal && myMultiCloneSawRevealOpen && !match.revealActive
        if (expiredNowBurst || finishedArmedReveal) {
            myMultiCloneShowUntilMs = 0L
            myMultiCloneArmedPendingReveal = false
            myMultiCloneSawRevealOpen = false
            _uiState.update { it.copy(myMultiCloneActiveUntilMs = 0L) }
            if (state.isCloudMode && match.roomCode.isNotBlank() && me != null) {
                viewModelScope.launch {
                    cloudRepo.deleteMyDecoyBurst(match.roomCode)
                    cloudRepo.updatePlayerFields(match.roomCode, me.id, mapOf("multiCloneArmed" to false))
                }
            } else if (me != null) {
                latestDecoyBursts = latestDecoyBursts.filterNot { it.ownerUid == me.id }
                _uiState.update { st ->
                    val cur = st.match ?: return@update st
                    st.copy(
                        match = cur.copy(
                            decoyBursts = latestDecoyBursts,
                            players = cur.players.map { if (it.id == me.id) it.copy(multiCloneArmed = false) else it }
                        )
                    )
                }
            }
        }
    }

    fun togglePauseMatch() {
        val state = _uiState.value
        val match = state.match ?: return
        if (!state.isHostMode) return
        if (match.phase != GamePhase.HIDING && match.phase != GamePhase.SEEKING) return
        val now = System.currentTimeMillis()
        if (state.isCloudMode) {
            if (match.isPaused) {
                val resumedStart = now - pausedAtElapsedMs
                phaseStartMs = resumedStart
                viewModelScope.launch {
                    cloudRepo.updateRoomFields(match.roomCode, mapOf("paused" to false, "phaseStartMs" to resumedStart))
                }
            } else {
                val elapsed = (now - phaseStartMs).coerceAtLeast(0L)
                pausedAtElapsedMs = elapsed
                viewModelScope.launch {
                    cloudRepo.updateRoomFields(match.roomCode, mapOf("paused" to true, "pausedAtElapsedMs" to elapsed))
                }
            }
            return
        }
        if (match.isPaused) {
            phaseStartMs = now - pausedAtElapsedMs
            _uiState.update { it.copy(match = match.copy(isPaused = false)) }
        } else {
            pausedAtElapsedMs = now - phaseStartMs
            _uiState.update { it.copy(match = match.copy(isPaused = true)) }
        }
    }

    fun finishMatch(winner: WinnerTeam = WinnerTeam.HIDERS) {
        val state = _uiState.value
        if (!state.isHostMode) return
        val match = state.match ?: return
        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.updateRoomFields(
                    match.roomCode,
                    mapOf(
                        "phase" to GamePhase.FINISHED.name,
                        "revealActive" to true,
                        "winner" to winner.name,
                        "paused" to false
                    )
                )
            }
            vibratePulse(long = true)
            return
        }
        hostTickJob?.cancel()
        _uiState.update { st ->
            st.copy(
                match = st.match?.copy(
                    phase = GamePhase.FINISHED,
                    revealActive = true,
                    winner = winner,
                    isPaused = false
                )
            )
        }
        vibratePulse(long = true)
    }

    fun restartLobby() {
        val state = _uiState.value
        if (!state.isHostMode) return
        val match = state.match ?: return
        if (state.isCloudMode) {
            lastCloudHostPhase = GamePhase.LOBBY
            lastCloudHostRevealState = false
            lastCloudHostStealthState = false
            lastPushedFound = false
            lastPushedInStealth = false
            lastCloudLocationPushMs = 0L
            lastProcessedCompassRequestId = 0L
            myMultiCloneShowUntilMs = 0L
            myMultiCloneArmedPendingReveal = false
            myMultiCloneSawRevealOpen = false
            latestDecoyBursts = emptyList()
            latestMapCoins = emptyList()
            claimingCoinIds.clear()
            lastCoinSpawnMs = 0L
            dismissProximityCompass()
            val roomFields = mapOf<String, Any>(
                "phase" to GamePhase.LOBBY.name,
                "phaseStartMs" to 0L,
                "pausedAtElapsedMs" to 0L,
                "phaseRemainingSeconds" to match.rules.hideDurationSeconds,
                "seekingElapsedSeconds" to 0,
                "revealActive" to false,
                "revealRemainingSeconds" to 0,
                "nextRevealInSeconds" to match.rules.hideDurationSeconds,
                "shrinkProgress" to 0.0,
                "paused" to false,
                "winner" to WinnerTeam.NONE.name,
                "lastAlarmId" to 0L,
                "lastAlarmBy" to "",
                "lastAlarmAtMs" to 0L,
                "lastCompassId" to 0L,
                "lastCompassBy" to "",
                "lastCompassUid" to "",
                "lastCompassLat" to 0.0,
                "lastCompassLng" to 0.0,
                "lastCompassExpiresAtMs" to 0L,
                "stealthZonePresent" to false,
                "stealthZoneLat" to 0.0,
                "stealthZoneLng" to 0.0,
                "stealthZoneRadiusMeters" to 35.0,
                "stealthZoneRevealCycle" to -1,
                "stealthZoneActive" to false,
                "lastMultiCloneId" to 0L,
                "lastMultiCloneAtMs" to 0L,
                "invertedShrinkActive" to false,
                "flashShrinkEnabled" to false,
                "flashShrinkTriggerAtSec" to -1,
                "flashShrinkBonusProgress" to 0.0,
                "lastFlashShrinkId" to 0L,
                "lastFlashShrinkBy" to "",
                "radarBlackoutUntilMs" to 0L,
                "shadowZoneUntilMs" to 0L,
                "lastShopEventId" to 0L,
                "lastShopEventBy" to "",
                "lastShopEventLabel" to ""
            )
            _uiState.update {
                it.copy(
                    lastProcessedAlarmId = 0L,
                    lastRevealAlertState = false,
                    amIInStealthZone = false,
                    myMultiCloneActiveUntilMs = 0L,
                    isShopOpen = false,
                    nearbyCoin = null,
                    outOfZoneInnerRing = false
                )
            }
            viewModelScope.launch {
                cloudRepo.resetMatchAtomic(
                    roomCode = match.roomCode,
                    roomFields = roomFields,
                    playerIds = match.players.map { it.id },
                    powerUpUsesPerHunter = match.rules.soundPowerUpUsesPerHunter,
                    compassUsesPerHunter = match.rules.compassPowerUpUsesPerHunter,
                    multiCloneUsesPerHider = match.rules.multiCloneUsesPerHider
                ).onFailure { err ->
                    showBanner(friendlyFirebaseError(err, "No se pudo reiniciar la sala"))
                }
                cloudRepo.clearAllVoiceBursts(match.roomCode)
            }
            return
        }
        hostTickJob?.cancel()
        dismissProximityCompass()
        latestDecoyBursts = emptyList()
        latestMapCoins = emptyList()
        claimingCoinIds.clear()
        lastCoinSpawnMs = 0L
        _uiState.update { st ->
            val m = st.match ?: return@update st
            st.copy(
                lastProcessedAlarmId = 0L,
                amIInStealthZone = false,
                myMultiCloneActiveUntilMs = 0L,
                isShopOpen = false,
                nearbyCoin = null,
                outOfZoneInnerRing = false,
                match = m.copy(
                    phase = GamePhase.LOBBY,
                    phaseRemainingSeconds = m.rules.hideDurationSeconds,
                    seekingElapsedSeconds = 0,
                    revealActive = false,
                    revealRemainingSeconds = 0,
                    shrinkProgress = 0.0,
                    isPaused = false,
                    winner = WinnerTeam.NONE,
                    lastAlarmId = 0L,
                    lastAlarmBy = "",
                    lastAlarmAtMs = 0L,
                    lastCompassId = 0L,
                    lastCompassBy = "",
                    lastCompassUid = "",
                    lastCompassLat = 0.0,
                    lastCompassLng = 0.0,
                    lastCompassExpiresAtMs = 0L,
                    stealthZonePresent = false,
                    stealthZoneCenter = null,
                    stealthZoneRevealCycle = -1,
                    stealthZoneActive = false,
                    lastMultiCloneId = 0L,
                    lastMultiCloneAtMs = 0L,
                    invertedShrinkActive = false,
                    flashShrinkEnabled = false,
                    flashShrinkTriggerAtSec = -1,
                    flashShrinkBonusProgress = 0.0,
                    lastFlashShrinkId = 0L,
                    lastFlashShrinkBy = "",
                    radarBlackoutUntilMs = 0L,
                    shadowZoneUntilMs = 0L,
                    lastShopEventId = 0L,
                    lastShopEventBy = "",
                    lastShopEventLabel = "",
                    mapCoins = emptyList(),
                    decoyBursts = emptyList(),
                    players = m.players.map { p ->
                        p.copy(
                            found = false, outOfZone = false, inStealthZone = false, multiCloneArmed = false,
                            coins = 0, separatedFromHunters = false, maxHunterDistanceMeters = 0.0,
                            powerUpUsesLeft = m.rules.soundPowerUpUsesPerHunter,
                            compassUsesLeft = m.rules.compassPowerUpUsesPerHunter,
                            multiCloneUsesLeft = m.rules.multiCloneUsesPerHider
                        )
                    }
                )
            )
        }
    }

    fun markPlayerFound(playerId: String, found: Boolean) {
        val state = _uiState.value
        val match = state.match ?: return
        val isOwnComp = playerId.startsWith("${state.playerId}_c")
        if (state.isCloudMode) {
            if (playerId != state.playerId && !isOwnComp && !state.isHostMode) {
                showBanner("Pide al jugador que pulse «¡Me encontraron!» o al admin")
                return
            }
            viewModelScope.launch {
                cloudRepo.updatePlayerFields(match.roomCode, playerId, mapOf("found" to found))
                val target = match.players.firstOrNull { it.id == playerId }
                val loc = if (playerId == state.playerId || isOwnComp) state.myFix?.point ?: target?.location else target?.location
                val acc = if (playerId == state.playerId || isOwnComp) state.myFix?.accuracyMeters ?: 0f else target?.accuracyMeters ?: 0f
                if (target != null && loc != null) {
                    cloudRepo.writePosition(match.roomCode, playerId, target.role, found, loc, acc)
                }
            }
            return
        }
        if (state.isHostMode) {
            setPlayerFoundInternal(playerId, found)
        } else {
            viewModelScope.launch {
                client.setFound(state.connectedHostIp, state.connectedHostPort, playerId, found)
            }
        }
    }

    private fun setPlayerFoundInternal(playerId: String, found: Boolean) {
        _uiState.update { state ->
            val match = state.match ?: return@update state
            val updated = match.players.map { p -> if (p.id == playerId) p.copy(found = found) else p }
            val remainingHiders = updated.count { it.role == PlayerRole.HIDER && !it.found }
            val hasAnyHider = updated.any { it.role == PlayerRole.HIDER }
            val shouldEnd = match.phase == GamePhase.SEEKING && hasAnyHider && remainingHiders == 0
            if (shouldEnd) {
                hostTickJob?.cancel()
                vibratePulse(long = true)
            }
            state.copy(
                match = match.copy(
                    players = updated,
                    phase = if (shouldEnd) GamePhase.FINISHED else match.phase,
                    winner = if (shouldEnd) WinnerTeam.HUNTERS else match.winner,
                    revealActive = if (shouldEnd) true else match.revealActive,
                    serverTimeMs = System.currentTimeMillis()
                )
            )
        }
    }

    private fun updatePlayerLocationInternal(playerId: String, point: GeoPoint, accuracyMeters: Float) {
        _uiState.update { state ->
            val match = state.match ?: return@update state
            val out = if (match.phase == GamePhase.SEEKING || match.phase == GamePhase.HIDING) {
                !GeoMath.isInsideArea(point, match.area, match.shrinkProgress, match.invertedShrinkActive)
            } else false
            val withLocations = match.players.map { p ->
                if (p.id == playerId) p.copy(
                    location = point, accuracyMeters = accuracyMeters,
                    lastUpdatedMs = System.currentTimeMillis(), outOfZone = out
                ) else p
            }
            val evaluated = evaluateHunterSeparation(withLocations, match.rules)
            state.copy(match = match.copy(players = evaluated, serverTimeMs = System.currentTimeMillis()))
        }
    }

    private fun evaluateHunterSeparation(players: List<PlayerState>, rules: MatchRules): List<PlayerState> {
        if (!rules.hunterSeparationEnabled) {
            return players.map { it.copy(separatedFromHunters = false, maxHunterDistanceMeters = 0.0) }
        }
        val locatedHunters = players.filter { it.role == PlayerRole.HUNTER && it.location != null }
        if (locatedHunters.size < 2) {
            return players.map { it.copy(separatedFromHunters = false, maxHunterDistanceMeters = 0.0) }
        }
        return players.map { p ->
            if (p.role != PlayerRole.HUNTER || p.location == null) {
                p.copy(separatedFromHunters = false, maxHunterDistanceMeters = 0.0)
            } else {
                val maxDist = locatedHunters
                    .filter { it.id != p.id }
                    .maxOfOrNull { other -> GeoMath.distanceMeters(p.location, other.location!!) } ?: 0.0
                p.copy(
                    separatedFromHunters = maxDist > rules.maxHunterSeparationMeters,
                    maxHunterDistanceMeters = maxDist
                )
            }
        }
    }

    private fun startHostTicker() {
        hostTickJob?.cancel()
        hostTickJob = viewModelScope.launch {
            while (isActive) {
                delay(500L)
                tickHostMatch()
            }
        }
    }

    private fun tickHostMatch() {
        val state = _uiState.value
        val match = state.match ?: return
        if (match.isPaused || match.phase == GamePhase.LOBBY || match.phase == GamePhase.FINISHED) return
        val now = System.currentTimeMillis()
        val elapsedSec = ((now - phaseStartMs) / 1000L).toInt().coerceAtLeast(0)
        val rules = match.rules
        if (match.phase == GamePhase.HIDING) {
            val remaining = (rules.hideDurationSeconds - elapsedSec).coerceAtLeast(0)
            if (remaining <= 0) {
                phaseStartMs = now
                _uiState.update {
                    it.copy(
                        match = match.copy(
                            phase = GamePhase.SEEKING,
                            seekingElapsedSeconds = 0,
                            phaseRemainingSeconds = rules.matchDurationSeconds,
                            revealActive = true,
                            revealRemainingSeconds = rules.revealDurationSeconds,
                            nextRevealInSeconds = rules.revealIntervalSeconds,
                            shrinkProgress = 0.0,
                            serverTimeMs = now
                        )
                    )
                }
                vibratePulse(long = true)
                showBanner("¡Se acabó el escondite! Ubicaciones visibles ${rules.revealDurationSeconds}s")
            } else {
                _uiState.update {
                    it.copy(match = match.copy(phaseRemainingSeconds = remaining, nextRevealInSeconds = remaining, serverTimeMs = now))
                }
            }
        } else if (match.phase == GamePhase.SEEKING) {
            val totalRemaining = (rules.matchDurationSeconds - elapsedSec).coerceAtLeast(0)
            if (totalRemaining <= 0) {
                finishMatch(WinnerTeam.HIDERS)
                return
            }
            val shouldAutoFlash = match.effectiveShrinkActive &&
                match.flashShrinkEnabled &&
                match.flashShrinkTriggerAtSec > 0 &&
                elapsedSec >= match.flashShrinkTriggerAtSec &&
                match.lastFlashShrinkId == 0L
            val nextBonus = if (shouldAutoFlash) {
                (match.flashShrinkBonusProgress + 0.22).coerceAtMost(1.0)
            } else match.flashShrinkBonusProgress
            val cycleIndex = elapsedSec / rules.revealIntervalSeconds.coerceAtLeast(1)
            val cyclePos = elapsedSec % rules.revealIntervalSeconds.coerceAtLeast(1)
            val blackoutActive = match.radarBlackoutUntilMs > now
            val shadowActive = match.shadowZoneUntilMs > now
            val revealActive = !blackoutActive && cyclePos < rules.revealDurationSeconds
            val revealLeft = if (revealActive) rules.revealDurationSeconds - cyclePos else 0
            val nextRevealIn = rules.revealIntervalSeconds - cyclePos
            val stealthActive = shadowActive || (revealActive &&
                match.stealthZonePresent &&
                cycleIndex == match.stealthZoneRevealCycle)
            val baseShrink = if (match.effectiveShrinkActive) {
                min(1.0, elapsedSec.toDouble() / match.area.shrinkDurationSeconds.coerceAtLeast(1))
            } else 0.0
            val shrinkProg = (baseShrink + nextBonus).coerceIn(0.0, 1.0)
            val updatedZone = match.players.map { p ->
                val inStealth = stealthActive && match.stealthZoneCenter != null && p.location != null &&
                    GeoMath.distanceMeters(p.location, match.stealthZoneCenter) <= match.stealthZoneRadiusMeters
                p.copy(
                    outOfZone = p.location?.let {
                        !GeoMath.isInsideArea(it, match.area, shrinkProg, match.invertedShrinkActive)
                    } ?: false,
                    inStealthZone = inStealth
                )
            }
            val updatedPlayers = evaluateHunterSeparation(updatedZone, rules)
            val nextSnap = match.copy(
                seekingElapsedSeconds = elapsedSec,
                phaseRemainingSeconds = totalRemaining,
                revealActive = revealActive,
                revealRemainingSeconds = revealLeft,
                nextRevealInSeconds = nextRevealIn,
                stealthZoneActive = stealthActive,
                shrinkProgress = shrinkProg,
                flashShrinkBonusProgress = nextBonus,
                lastFlashShrinkId = if (shouldAutoFlash) now else match.lastFlashShrinkId,
                lastFlashShrinkBy = if (shouldAutoFlash) "AUTO" else match.lastFlashShrinkBy,
                players = updatedPlayers,
                decoyBursts = latestDecoyBursts,
                mapCoins = latestMapCoins,
                serverTimeMs = now
            )
            updateLocalStealthAndMultiCloneLifecycle(nextSnap)
            _uiState.value.myFix?.point?.let { evaluateLocalCoinAndZoneProximity(it) }
            _uiState.update {
                it.copy(
                    lastRevealAlertState = revealActive,
                    match = nextSnap
                )
            }
        }
    }

    private fun startClientPolling() {
        clientPollJob?.cancel()
        clientPollJob = viewModelScope.launch {
            while (isActive) {
                val st = _uiState.value
                if (st.isHostMode || st.isCloudMode || st.connectedHostIp.isBlank()) break
                client.fetchState(st.connectedHostIp, st.connectedHostPort, st.playerId).onSuccess { snapshot ->
                    val prevReveal = _uiState.value.lastRevealAlertState
                    if (snapshot.revealActive && !prevReveal) vibratePulse(long = true)
                    _uiState.update {
                        it.copy(match = snapshot, lastRevealAlertState = snapshot.revealActive, joinError = null)
                    }
                    if (snapshot.lastAlarmId > _uiState.value.lastProcessedAlarmId) {
                        handleAlarmIfNeeded(snapshot.lastAlarmId, snapshot.lastAlarmBy)
                    }
                }
                client.fetchChatMessages(st.connectedHostIp, st.connectedHostPort, st.playerId, lastChatSeqSeen)
                    .onSuccess { if (it.isNotEmpty()) mergeIncomingClientMessages(it) }
                delay(2000L)
            }
        }
    }

    private fun pushMyLocation(fix: DeviceFix, force: Boolean = false) {
        val state = _uiState.value
        val match = state.match ?: return
        if (state.isCloudMode) {
            val now = System.currentTimeMillis()
            val me = state.myPlayer
            val role = me?.role ?: state.draft.hostRole
            val found = me?.found ?: false
            val inStealth = role == PlayerRole.HIDER &&
                match.phase == GamePhase.SEEKING &&
                match.stealthZoneActive &&
                match.stealthZoneCenter != null &&
                GeoMath.distanceMeters(fix.point, match.stealthZoneCenter) <= match.stealthZoneRadiusMeters
            val prevPt = lastPushedPoint
            val stateChanged = role != lastPushedRole || found != lastPushedFound || inStealth != lastPushedInStealth
            val movedMeters = if (prevPt != null) GeoMath.distanceMeters(prevPt, fix.point) else Double.MAX_VALUE
            val elapsedMs = now - lastCloudLocationPushMs

            if (!force && !stateChanged) {
                if (elapsedMs < 3000L) return
                if (movedMeters < 3.0 && elapsedMs < 12_000L) return
            }
            lastCloudLocationPushMs = now
            lastPushedPoint = fix.point
            lastPushedRole = role
            lastPushedFound = found
            lastPushedInStealth = inStealth
            if (state.amIInStealthZone != inStealth) {
                _uiState.update { it.copy(amIInStealthZone = inStealth) }
            }
            viewModelScope.launch {
                cloudRepo.writePosition(
                    roomCode = match.roomCode,
                    playerUid = state.playerId,
                    role = role,
                    found = found,
                    point = fix.point,
                    accuracyMeters = fix.accuracyMeters,
                    inStealthZone = inStealth
                )
                // Mirror device GPS fix to all local companion players sharing this phone
                val companions = match.players.filter { it.id.startsWith("${state.playerId}_c") }
                companions.forEach { comp ->
                    val compStealth = comp.role == PlayerRole.HIDER &&
                        match.phase == GamePhase.SEEKING &&
                        match.stealthZoneActive &&
                        match.stealthZoneCenter != null &&
                        GeoMath.distanceMeters(fix.point, match.stealthZoneCenter) <= match.stealthZoneRadiusMeters
                    cloudRepo.writePosition(
                        roomCode = match.roomCode,
                        playerUid = comp.id,
                        role = comp.role,
                        found = comp.found,
                        point = fix.point,
                        accuracyMeters = fix.accuracyMeters,
                        inStealthZone = compStealth
                    )
                }
            }
            return
        }
        if (state.isHostMode) {
            updatePlayerLocationInternal(state.playerId, fix.point, fix.accuracyMeters)
            match.players.filter { it.id.startsWith("${state.playerId}_c") }.forEach { comp ->
                updatePlayerLocationInternal(comp.id, fix.point, fix.accuracyMeters)
            }
        } else if (state.connectedHostIp.isNotBlank()) {
            viewModelScope.launch {
                client.sendLocation(state.connectedHostIp, state.connectedHostPort, state.playerId, fix.point, fix.accuracyMeters)
                match.players.filter { it.id.startsWith("${state.playerId}_c") }.forEach { comp ->
                    client.sendLocation(state.connectedHostIp, state.connectedHostPort, comp.id, fix.point, fix.accuracyMeters)
                }
            }
        }
    }

    fun handleIncomingDeepLink(rawUri: String): String? {
        val ping = QrCodeUtil.parsePingLink(rawUri)
        if (ping != null) {
            importPingLink(rawUri)
            return "ping"
        }
        val join = QrCodeUtil.parseJoinLink(rawUri)
        if (join != null) {
            _uiState.update { it.copy(pendingJoinPayload = join, joinError = null) }
            return "join"
        }
        return null
    }

    fun clearPendingJoinPayload() {
        _uiState.update { it.copy(pendingJoinPayload = null) }
    }

    fun buildMyPingLink(): String? {
        val state = _uiState.value
        val fix = state.myFix ?: return null
        val code = state.match?.roomCode ?: "SOLO"
        val name = state.playerName.ifBlank { "Jugador" }
        return QrCodeUtil.buildPingLink(code, state.playerId, name, fix.point, fix.accuracyMeters)
    }

    fun importPingLink(raw: String): Boolean {
        val ping = QrCodeUtil.parsePingLink(raw)
        if (ping == null) {
            showBanner("Enlace o QR de posición no válido")
            return false
        }
        val currentMatch = _uiState.value.match ?: return false
        val players = currentMatch.players.toMutableList()
        val idx = players.indexOfFirst { it.id == ping.playerId || it.name.equals(ping.playerName, ignoreCase = true) }
        val outOfZone = !GeoMath.isInsideArea(ping.point, currentMatch.area, currentMatch.shrinkProgress, currentMatch.invertedShrinkActive)
        if (idx >= 0) {
            players[idx] = players[idx].copy(
                location = ping.point, accuracyMeters = ping.accuracyMeters,
                lastUpdatedMs = ping.timestampMs, outOfZone = outOfZone
            )
        } else {
            players.add(
                PlayerState(
                    id = ping.playerId, name = ping.playerName, role = PlayerRole.HIDER,
                    location = ping.point, accuracyMeters = ping.accuracyMeters,
                    lastUpdatedMs = ping.timestampMs, outOfZone = outOfZone
                )
            )
        }
        _uiState.update { it.copy(match = currentMatch.copy(players = players, serverTimeMs = System.currentTimeMillis())) }
        showBanner("Posición de ${ping.playerName} actualizada en el radar")
        vibratePulse(long = false)
        return true
    }

    // -------- Chat & Live Walkie-Talkie (Cloud + Local fallback) --------

    fun setChatOpen(open: Boolean) {
        _uiState.update { state ->
            state.copy(isChatOpen = open, unreadChatCount = if (open) 0 else state.unreadChatCount)
        }
        if (!open) voiceHelper.cancelRecording()
    }

    fun setActiveChatChannel(channel: ChatChannel) {
        _uiState.update { it.copy(activeChatChannel = channel, walkieChannel = channel) }
    }

    fun setWalkieChannel(channel: ChatChannel) {
        _uiState.update { it.copy(walkieChannel = channel) }
    }

    fun setWalkieVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, PreferencesStore.MAX_WALKIE_VOLUME)
        cloudWalkie.setVolume(clamped)
        walkieEngine.setVolume(clamped)
        _uiState.update { it.copy(walkieVolume = clamped) }
        saveVolumeJob?.cancel()
        saveVolumeJob = viewModelScope.launch {
            delay(180L)
            prefs.saveWalkieVolume(clamped)
        }
    }

    fun startLiveWalkie(channel: ChatChannel = _uiState.value.walkieChannel): Boolean {
        val state = _uiState.value
        val match = state.match ?: return false
        _uiState.update { it.copy(walkieChannel = channel) }

        val busy = state.busySpeakerFor(channel)
        if (busy != null) {
            showBanner("Canal ocupado por ${busy.senderName}. Espera a que termine.")
            return false
        }

        if (state.isCloudMode) {
            val myRole = state.myPlayer?.role ?: state.myRole
            val myName = state.myPlayer?.name ?: state.playerName.ifBlank { "Jugador" }
            val roomCode = match.roomCode

            pttPressed = true
            val token = ++pttPressToken
            walkieAcquireJob?.cancel()
            walkieRenewJob?.cancel()
            walkieAcquireJob = viewModelScope.launch {
                val res = cloudRepo.acquireWalkieLock(roomCode, channel, myRole, myName)
                res.fold(
                    onSuccess = {
                        if (!pttPressed || pttPressToken != token) {
                            // User already released button while acquiring lock
                            cloudRepo.releaseWalkieLock(roomCode, channel, myRole)
                            return@fold
                        }
                        activeHeldWalkieChannel = channel
                        activeHeldWalkieRole = myRole
                        val ok = cloudWalkie.startTransmitting(channel)
                        if (!ok) {
                            activeHeldWalkieChannel = null
                            activeHeldWalkieRole = null
                            pttPressed = false
                            cloudRepo.releaseWalkieLock(roomCode, channel, myRole)
                            showBanner("No se pudo activar el micrófono")
                            return@fold
                        }
                        walkieRenewJob?.cancel()
                        walkieRenewJob = viewModelScope.launch {
                            while (isActive && pttPressed && pttPressToken == token) {
                                delay(5000L)
                                if (pttPressed && pttPressToken == token) {
                                    cloudRepo.renewWalkieLock(roomCode, channel, myRole, myName)
                                }
                            }
                        }
                    },
                    onFailure = { err ->
                        if (pttPressed && pttPressToken == token) {
                            pttPressed = false
                            showBanner(friendlyFirebaseError(err, "Canal ocupado por otro jugador"))
                        }
                    }
                )
            }
            return true
        }
        val me = state.myPlayer
        walkieEngine.updateIdentity(state.playerId, me?.name ?: state.playerName.ifBlank { "Jugador" }, state.myRole)
        val ok = walkieEngine.startTransmitting(channel)
        if (!ok) showBanner("Canal ocupado o micrófono no disponible")
        return ok
    }

    fun stopLiveWalkie() {
        pttPressed = false
        pttPressToken++
        walkieAcquireJob?.cancel()
        walkieAcquireJob = null
        walkieRenewJob?.cancel()
        walkieRenewJob = null

        if (_uiState.value.isCloudMode) {
            cloudWalkie.stopTransmitting()
            val heldCh = activeHeldWalkieChannel
            val heldRole = activeHeldWalkieRole
            val roomCode = _uiState.value.match?.roomCode
            activeHeldWalkieChannel = null
            activeHeldWalkieRole = null
            if (heldCh != null && heldRole != null && !roomCode.isNullOrBlank()) {
                viewModelScope.launch {
                    cloudRepo.releaseWalkieLock(roomCode, heldCh, heldRole)
                }
            }
        } else {
            walkieEngine.stopTransmitting()
        }
    }

    fun sendChatText(rawText: String) {
        val text = rawText.trim().take(320)
        if (text.isEmpty()) return
        val state = _uiState.value
        val match = state.match ?: return
        val channel = state.activeChatChannel
        if (state.isCloudMode) {
            val senderName = state.myPlayer?.name ?: state.playerName.ifBlank { "Jugador" }
            viewModelScope.launch {
                cloudRepo.sendTextMessage(match.roomCode, channel, senderName, state.myRole, text)
                    .onFailure { showBanner("No se pudo enviar el mensaje") }
            }
            return
        }
        if (state.isHostMode) {
            appendHostChatText(state.playerId, channel, text)
        } else {
            viewModelScope.launch {
                client.sendChatText(state.connectedHostIp, state.connectedHostPort, state.playerId, channel, text)
                    .onSuccess { msg -> mergeIncomingClientMessages(listOf(msg)) }
                    .onFailure { showBanner(it.message ?: "No se pudo enviar el mensaje") }
            }
        }
    }

    fun startVoiceRecording(): Boolean {
        val started = voiceHelper.startRecording(viewModelScope) { autoAudio ->
            submitRecordedVoice(autoAudio.bytes, autoAudio.durationMs, autoAudio.mimeType)
        }
        if (!started) showBanner("No se pudo iniciar la grabación de audio")
        return started
    }

    fun stopAndSendVoiceRecording() {
        val audio = voiceHelper.stopRecording() ?: return
        submitRecordedVoice(audio.bytes, audio.durationMs, audio.mimeType)
    }

    fun cancelVoiceRecording() {
        voiceHelper.cancelRecording()
    }

    private fun submitRecordedVoice(bytes: ByteArray, durationMs: Int, mimeType: String) {
        val state = _uiState.value
        val match = state.match ?: return
        val channel = state.activeChatChannel
        if (state.isCloudMode) {
            val senderName = state.myPlayer?.name ?: state.playerName.ifBlank { "Jugador" }
            viewModelScope.launch {
                cloudRepo.sendVoiceMessage(match.roomCode, channel, senderName, state.myRole, bytes, durationMs, mimeType)
                    .onSuccess { msgId -> clientVoiceCache[msgId] = bytes to mimeType }
                    .onFailure { showBanner(it.message ?: "No se pudo enviar la nota de voz") }
            }
            return
        }
        if (state.isHostMode) {
            appendHostChatVoice(state.playerId, channel, bytes, durationMs, mimeType)
        } else {
            viewModelScope.launch {
                client.sendChatVoice(state.connectedHostIp, state.connectedHostPort, state.playerId, channel, bytes, durationMs, mimeType)
                    .onSuccess { msg ->
                        clientVoiceCache[msg.id] = bytes to mimeType
                        mergeIncomingClientMessages(listOf(msg))
                    }
                    .onFailure { showBanner(it.message ?: "No se pudo enviar la nota de voz") }
            }
        }
    }

    fun togglePlayVoiceMessage(message: ChatMessage) {
        if (message.type != ChatMessageType.VOICE) return
        if (_uiState.value.playingAudioMessageId == message.id) {
            voiceHelper.stopPlayback()
            return
        }
        val state = _uiState.value
        val local = if (state.isCloudMode || !state.isHostMode) clientVoiceCache[message.id] else hostVoiceBlobs[message.id]
        if (local != null) {
            voiceHelper.playAudioBytes(message.id, local.first, local.second)
            return
        }
        if (state.isCloudMode) {
            val roomCode = state.match?.roomCode ?: return
            viewModelScope.launch {
                cloudRepo.downloadVoiceMessageBytes(roomCode, message.id)
                    .onSuccess { pair ->
                        clientVoiceCache[message.id] = pair
                        voiceHelper.playAudioBytes(message.id, pair.first, pair.second)
                    }
                    .onFailure { showBanner("Audio no disponible") }
            }
            return
        }
        if (!state.isHostMode && state.connectedHostIp.isNotBlank()) {
            viewModelScope.launch {
                client.downloadVoiceAudio(state.connectedHostIp, state.connectedHostPort, message.id, state.playerId)
                    .onSuccess { pair ->
                        clientVoiceCache[message.id] = pair
                        voiceHelper.playAudioBytes(message.id, pair.first, pair.second)
                    }
                    .onFailure { showBanner("Audio no disponible") }
            }
        }
    }

    private fun filterChatForViewer(viewerId: String?, sinceSeq: Long): List<ChatMessage> {
        val viewerRole = _uiState.value.match?.players?.firstOrNull { it.id == viewerId }?.role
        return synchronized(hostChatMessages) {
            hostChatMessages.filter { msg ->
                msg.seq > sinceSeq && (msg.channel == ChatChannel.GENERAL || (viewerRole != null && msg.team == viewerRole))
            }
        }
    }

    private fun appendHostChatText(senderId: String, channel: ChatChannel, text: String): ChatMessage? {
        val sender = _uiState.value.match?.players?.firstOrNull { it.id == senderId } ?: return null
        val msg = ChatMessage(
            id = "m_${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}",
            seq = chatSeqCounter.incrementAndGet(),
            channel = channel,
            team = if (channel == ChatChannel.TEAM) sender.role else null,
            type = ChatMessageType.TEXT,
            senderId = sender.id, senderName = sender.name, senderRole = sender.role,
            text = text.take(320), timestampMs = System.currentTimeMillis()
        )
        addHostChatMessage(msg)
        return msg
    }

    private fun appendHostChatVoice(
        senderId: String,
        channel: ChatChannel,
        audioBytes: ByteArray,
        durationMs: Int,
        mimeType: String
    ): ChatMessage? {
        val sender = _uiState.value.match?.players?.firstOrNull { it.id == senderId } ?: return null
        val msgId = "v_${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}"
        synchronized(hostVoiceOrder) {
            hostVoiceBlobs[msgId] = audioBytes to mimeType
            hostVoiceOrder.add(msgId)
            while (hostVoiceOrder.size > 40) hostVoiceBlobs.remove(hostVoiceOrder.removeAt(0))
        }
        val msg = ChatMessage(
            id = msgId, seq = chatSeqCounter.incrementAndGet(), channel = channel,
            team = if (channel == ChatChannel.TEAM) sender.role else null,
            type = ChatMessageType.VOICE,
            senderId = sender.id, senderName = sender.name, senderRole = sender.role,
            audioDurationMs = durationMs, audioMimeType = mimeType,
            timestampMs = System.currentTimeMillis()
        )
        addHostChatMessage(msg)
        return msg
    }

    private fun addHostChatMessage(msg: ChatMessage) {
        synchronized(hostChatMessages) {
            hostChatMessages.add(msg)
            while (hostChatMessages.size > 200) hostChatMessages.removeAt(0)
        }
        _uiState.update { state ->
            val visibleToMe = msg.channel == ChatChannel.GENERAL || msg.team == state.myRole
            if (!visibleToMe) return@update state
            val incUnread = if (!state.isChatOpen && msg.senderId != state.playerId) 1 else 0
            state.copy(
                chatMessages = (state.chatMessages + msg).takeLast(200),
                unreadChatCount = state.unreadChatCount + incUnread
            )
        }
    }

    private fun mergeIncomingClientMessages(incoming: List<ChatMessage>) {
        _uiState.update { state ->
            val existingIds = state.chatMessages.map { it.id }.toSet()
            val fresh = incoming.filter { it.id !in existingIds }
            if (fresh.isEmpty()) return@update state
            fresh.maxOfOrNull { it.seq }?.let { if (it > lastChatSeqSeen) lastChatSeqSeen = it }
            val unreadDelta = if (state.isChatOpen) 0 else fresh.count { it.senderId != state.playerId }
            state.copy(
                chatMessages = (state.chatMessages + fresh).sortedBy { it.timestampMs }.takeLast(200),
                unreadChatCount = state.unreadChatCount + unreadDelta
            )
        }
    }

    private fun cancelCloudObservers() {
        cloudRoomJob?.cancel(); cloudRoomJob = null
        cloudPlayersJob?.cancel(); cloudPlayersJob = null
        cloudChatGeneralJob?.cancel(); cloudChatGeneralJob = null
        cloudChatTeamJob?.cancel(); cloudChatTeamJob = null
        cloudClockJob?.cancel(); cloudClockJob = null
        walkieLockGeneralJob?.cancel(); walkieLockGeneralJob = null
        walkieLockTeamJob?.cancel(); walkieLockTeamJob = null
        walkieAcquireJob?.cancel(); walkieAcquireJob = null
        walkieRenewJob?.cancel(); walkieRenewJob = null
        cloudPositionListeners.forEach { it.remove() }
        cloudPositionListeners = emptyList()
        cloudBurstListeners.forEach { it.remove() }
        cloudBurstListeners = emptyList()
        cloudDecoyListeners.forEach { it.remove() }
        cloudDecoyListeners = emptyList()
        cloudCoinsListener?.remove()
        cloudCoinsListener = null
        compassReplyListener?.remove()
        compassReplyListener = null
    }

    fun stopSession(remoteDelete: Boolean = true) {
        val currentState = _uiState.value
        val activeCode = currentState.match?.roomCode
        val wasCloud = currentState.isCloudMode
        val wasHost = currentState.isHostMode
        val heldCh = activeHeldWalkieChannel
        val heldRole = activeHeldWalkieRole
        pttPressed = false
        pttPressToken++
        activeHeldWalkieChannel = null
        activeHeldWalkieRole = null

        cancelCloudObservers()
        hostTickJob?.cancel(); hostTickJob = null
        clientPollJob?.cancel(); clientPollJob = null
        voiceHelper.release()
        walkieEngine.stop()
        cloudWalkie.release()
        server?.stop(); server = null

        if (wasCloud && !activeCode.isNullOrBlank()) {
            if (heldCh != null && heldRole != null) {
                viewModelScope.launch {
                    cloudRepo.releaseWalkieLock(activeCode, heldCh, heldRole)
                }
            }
            if (remoteDelete) {
                viewModelScope.launch {
                    cloudRepo.leaveRoom(activeCode, isHost = wasHost)
                }
            }
        }

        synchronized(hostChatMessages) { hostChatMessages.clear() }
        synchronized(hostVoiceOrder) {
            hostVoiceOrder.clear()
            hostVoiceBlobs.clear()
        }
        clientVoiceCache.clear()
        chatSeqCounter.set(0L)
        lastChatSeqSeen = 0L
        latestCloudMeta = null
        latestCloudPlayers = emptyList()
        latestCloudPositions = emptyMap()
        generalCloudMessages = emptyList()
        teamCloudMessages = emptyList()
        lastCloudSeenMessageIds = emptySet()
        initializedChatOnce = false
        lastPositionsSubscriptionKey = null
        lastBurstSubscriptionKey = null
        lastDecoySubscriptionKey = null
        latestDecoyBursts = emptyList()
        latestMapCoins = emptyList()
        claimingCoinIds.clear()
        lastCoinSpawnMs = 0L
        lastCloudLocationPushMs = 0L
        lastCloudSyncWriteMs = 0L
        lastVoiceBurstPruneMs = 0L
        lastPushedPoint = null
        lastPushedRole = null
        lastPushedFound = null
        lastPushedInStealth = null
        lastCloudHostRevealState = false
        lastCloudHostStealthState = false
        lastCloudHostPhase = GamePhase.LOBBY
        lastProcessedCompassRequestId = 0L
        myMultiCloneShowUntilMs = 0L
        myMultiCloneArmedPendingReveal = false
        myMultiCloneSawRevealOpen = false
        cloudSessionStartedMs = 0L
        lastMicLevelEmitted = 0f
        lastRecordedSecEmitted = -1
        dismissProximityCompass()
        resetNarratorTracking()

        _uiState.update {
            it.copy(
                match = null,
                isHostMode = false,
                isCloudMode = true,
                connectedHostIp = "",
                joinError = null,
                lastRevealAlertState = false,
                lastProcessedAlarmId = 0L,
                chatMessages = emptyList(),
                unreadChatCount = 0,
                isChatOpen = false,
                walkieReady = false,
                isTransmittingLive = false,
                liveMicLevel = 0f,
                liveSpeaker = null,
                walkieFloorGeneral = null,
                walkieFloorTeam = null,
                amIInStealthZone = false,
                myMultiCloneActiveUntilMs = 0L,
                isShopOpen = false,
                nearbyCoin = null,
                outOfZoneInnerRing = false
            )
        }
    }

    // -------- Map Coins & Tactical In-Match Shop --------

    fun setShopOpen(open: Boolean) {
        _uiState.update { it.copy(isShopOpen = open) }
    }

    fun collectNearbyCoin() {
        val coin = _uiState.value.nearbyCoin ?: return
        claimCoinInternal(coin)
    }

    fun buyShopItem(item: ShopItemType) {
        val state = _uiState.value
        val match = state.match ?: return
        val me = state.myPlayer ?: return
        if (!match.rules.coinsShopEnabled || match.phase != GamePhase.SEEKING) return
        if (item.roleFilter != null && item.roleFilter != me.role) {
            showBanner("Este objeto solo está disponible para ${item.roleFilter.label.lowercase()}s")
            return
        }
        if (item == ShopItemType.FLASH_SHRINK && !match.effectiveShrinkActive) {
            showBanner("Cierre Relámpago solo está disponible con cierre de zona activo")
            return
        }
        if (me.coins < item.cost) {
            showBanner("Necesitas ${item.cost} monedas (tienes ${me.coins})")
            return
        }
        val shadowCenter = if (item == ShopItemType.SHADOW_ZONE) {
            state.myFix?.point ?: GeoMath.randomPointInsideArea(
                match.area, match.shrinkProgress, marginFactor = 0.78, invertedShrink = match.invertedShrinkActive
            )
        } else null
        val shadowRadius = (GeoMath.approximateActiveRadiusMeters(match.area, match.shrinkProgress) * 0.16)
            .coerceIn(25.0, 55.0)

        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.purchaseShopEventTransaction(
                    roomCode = match.roomCode,
                    playerUid = me.id,
                    playerName = me.name,
                    item = item,
                    shadowCenter = shadowCenter,
                    shadowRadiusMeters = shadowRadius,
                    isHider = me.role == PlayerRole.HIDER
                ).onSuccess {
                    _uiState.update { it.copy(isShopOpen = false) }
                    vibratePulse(long = true)
                    if (item == ShopItemType.RECHARGE_POWERUP) {
                        showBanner("¡Power-up recargado (+1 uso)!")
                        announceEvent("Has recargado un uso adicional de tu power-up.")
                    } else {
                        showBanner("Has activado «${item.title}»")
                    }
                }.onFailure { err ->
                    showBanner(friendlyFirebaseError(err, err.message ?: "No se pudo completar la compra"))
                }
            }
        } else {
            val now = System.currentTimeMillis()
            _uiState.update { st ->
                val cur = st.match ?: return@update st
                st.copy(
                    isShopOpen = false,
                    match = cur.copy(
                        flashShrinkBonusProgress = if (item == ShopItemType.FLASH_SHRINK) (cur.flashShrinkBonusProgress + 0.20).coerceAtMost(1.0) else cur.flashShrinkBonusProgress,
                        lastFlashShrinkId = if (item == ShopItemType.FLASH_SHRINK) now else cur.lastFlashShrinkId,
                        lastFlashShrinkBy = if (item == ShopItemType.FLASH_SHRINK) me.name else cur.lastFlashShrinkBy,
                        radarBlackoutUntilMs = if (item == ShopItemType.RADAR_BLACKOUT) now + 45_000L else cur.radarBlackoutUntilMs,
                        revealActive = if (item == ShopItemType.RADAR_BLACKOUT) false else cur.revealActive,
                        shadowZoneUntilMs = if (item == ShopItemType.SHADOW_ZONE) now + 35_000L else cur.shadowZoneUntilMs,
                        stealthZonePresent = if (item == ShopItemType.SHADOW_ZONE) true else cur.stealthZonePresent,
                        stealthZoneCenter = if (item == ShopItemType.SHADOW_ZONE) shadowCenter else cur.stealthZoneCenter,
                        stealthZoneRadiusMeters = if (item == ShopItemType.SHADOW_ZONE) shadowRadius else cur.stealthZoneRadiusMeters,
                        stealthZoneActive = if (item == ShopItemType.SHADOW_ZONE) true else cur.stealthZoneActive,
                        lastShopEventId = now,
                        lastShopEventBy = me.name,
                        lastShopEventLabel = item.title,
                        players = cur.players.map { p ->
                            if (p.id != me.id) p
                            else if (item == ShopItemType.RECHARGE_POWERUP) {
                                if (p.role == PlayerRole.HIDER) p.copy(coins = p.coins - item.cost, multiCloneUsesLeft = (p.multiCloneUsesLeft + 1).coerceAtMost(5))
                                else p.copy(coins = p.coins - item.cost, powerUpUsesLeft = (p.powerUpUsesLeft + 1).coerceAtMost(15), compassUsesLeft = (p.compassUsesLeft + 1).coerceAtMost(15))
                            } else p.copy(coins = p.coins - item.cost)
                        }
                    )
                )
            }
            vibratePulse(long = true)
        }
    }

    private fun claimCoinInternal(coin: MapCoin) {
        val state = _uiState.value
        val match = state.match ?: return
        val me = state.myPlayer ?: return
        if (!claimingCoinIds.add(coin.id)) return
        if (state.isCloudMode) {
            viewModelScope.launch {
                try {
                    cloudRepo.claimCoinTransaction(match.roomCode, coin.id, me.id).onSuccess { gained ->
                        if (gained > 0) {
                            vibratePulse(long = false)
                            showBanner("+$gained moneda recogida · ¡Úsala en la tienda!")
                            announceEvent("Has recogido una moneda táctica.")
                        }
                    }
                } finally {
                    claimingCoinIds.remove(coin.id)
                }
            }
        } else {
            latestMapCoins = latestMapCoins.filterNot { it.id == coin.id }
            claimingCoinIds.remove(coin.id)
            _uiState.update { st ->
                val cur = st.match ?: return@update st
                st.copy(
                    nearbyCoin = null,
                    match = cur.copy(
                        mapCoins = latestMapCoins,
                        players = cur.players.map { if (it.id == me.id) it.copy(coins = it.coins + coin.value) else it }
                    )
                )
            }
            vibratePulse(long = false)
            showBanner("+${coin.value} moneda recogida")
        }
    }

    private fun evaluateLocalCoinAndZoneProximity(myPoint: GeoPoint) {
        val state = _uiState.value
        val match = state.match ?: return
        val maxInnerOverride = state.streetAccessibility?.takeIf { it.verifiedFromOsm }?.safeMaxInnerRadiusMeters
        val activePlay = match.phase == GamePhase.HIDING || match.phase == GamePhase.SEEKING
        if (activePlay && (match.invertedShrinkActive || match.rules.coinsShopEnabled)) {
            ensureStreetAccessibilityAnalyzed(match.area)
        }
        val innerHit = activePlay && GeoMath.isInsideInnerForbiddenRing(
            myPoint, match.area, match.shrinkProgress, match.invertedShrinkActive, maxInnerOverride
        )
        val outsideAny = activePlay && !GeoMath.isInsideArea(
            myPoint, match.area, match.shrinkProgress, match.invertedShrinkActive, maxInnerOverride
        )
        val now = System.currentTimeMillis()
        if (outsideAny && now - lastOutOfZoneVibrateMs > 6_000L) {
            lastOutOfZoneVibrateMs = now
            vibratePulse(long = true)
        }

        var closestCoin: MapCoin? = null
        if (match.rules.coinsShopEnabled && match.phase == GamePhase.SEEKING && match.mapCoins.isNotEmpty()) {
            val ranked = match.mapCoins.minByOrNull { GeoMath.distanceMeters(myPoint, it.location) }
            if (ranked != null) {
                val dist = GeoMath.distanceMeters(myPoint, ranked.location)
                if (dist <= 15.0) {
                    claimCoinInternal(ranked)
                } else if (dist <= 25.0) {
                    closestCoin = ranked
                }
            }
        }

        if (state.outOfZoneInnerRing != innerHit || state.nearbyCoin?.id != closestCoin?.id) {
            _uiState.update { it.copy(outOfZoneInnerRing = innerHit, nearbyCoin = closestCoin) }
        }
    }

    private fun maintainHostCoins(
        roomCode: String,
        match: MatchSnapshot,
        shrinkProg: Double,
        nowMs: Long,
        forceInitial: Boolean = false
    ) {
        val maxCoins = 3
        val spawnIntervalMs = 75_000L
        val streetInfo = _uiState.value.streetAccessibility?.takeIf { it.verifiedFromOsm }
        val maxInnerOverride = streetInfo?.safeMaxInnerRadiusMeters
        ensureStreetAccessibilityAnalyzed(match.area)

        // Remove any existing coins that fell outside the shrinking zone or into the expanding inner ring
        val invalid = latestMapCoins.filter {
            !GeoMath.isInsideArea(it.location, match.area, shrinkProg, match.invertedShrinkActive, maxInnerOverride)
        }
        if (invalid.isNotEmpty()) {
            invalid.forEach { coin ->
                viewModelScope.launch { cloudRepo.deleteCoin(roomCode, coin.id) }
            }
        }

        val validCoins = latestMapCoins.filterNot { it in invalid }
        val shouldSpawnInitial = forceInitial && validCoins.isEmpty()
        val shouldSpawnPeriodic = validCoins.size < maxCoins && (nowMs - lastCoinSpawnMs >= spawnIntervalMs)
        if (!shouldSpawnInitial && !shouldSpawnPeriodic) return

        val toSpawn = if (shouldSpawnInitial) 2 else 1
        lastCoinSpawnMs = nowMs
        val occupied = validCoins.map { it.location }.toMutableList()
        repeat(toSpawn) { idx ->
            val point = StreetAccessibilityAnalyzer.pickAccessiblePoint(
                area = match.area,
                rawShrinkProgress = shrinkProg,
                invertedShrink = match.invertedShrinkActive,
                existing = occupied,
                minSeparationMeters = 40.0,
                cached = streetInfo
            ) ?: GeoMath.generateSpacedCoinPoint(
                area = match.area,
                rawShrinkProgress = shrinkProg,
                invertedShrink = match.invertedShrinkActive,
                existingCoins = occupied
            )
            occupied.add(point)
            val coin = MapCoin(
                id = "coin_${nowMs}_$idx",
                location = point,
                value = 1,
                spawnedAtMs = nowMs
            )
            viewModelScope.launch { cloudRepo.spawnCoin(roomCode, coin) }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    private fun showBanner(message: String) {
        bannerJob?.cancel()
        _uiState.update { it.copy(bannerMessage = message) }
        bannerJob = viewModelScope.launch {
            delay(3600L)
            _uiState.update { it.copy(bannerMessage = null) }
        }
    }

    private fun vibratePulse(long: Boolean) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                val duration = if (long) 280L else 90L
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(duration)
                }
            }
        }
    }

    private fun generateRoomCode(): String = Random.nextInt(10000, 100000).toString()

    override fun onCleared() {
        super.onCleared()
        cancelCloudObservers()
        dismissProximityCompass()
        voiceHelper.release()
        walkieEngine.stop()
        cloudWalkie.release()
        gameNarrator.release()
        locationTracker.stop()
        stopSession(remoteDelete = false)
    }
}
