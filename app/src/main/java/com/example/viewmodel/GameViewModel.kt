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
import com.example.data.CloudRoomMeta
import com.example.data.PreferencesStore
import com.example.geo.DeviceFix
import com.example.geo.GeoMath
import com.example.geo.LocationTracker
import com.example.geo.OsmTileCache
import com.example.model.AreaConfig
import com.example.model.AreaType
import com.example.model.ChatChannel
import com.example.model.ChatMessage
import com.example.model.ChatMessageType
import com.example.model.GamePhase
import com.example.model.GeoPoint
import com.example.model.MatchRules
import com.example.model.MatchSnapshot
import com.example.model.PlayerRole
import com.example.model.PlayerState
import com.example.model.SavedPolygonPreset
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
    val voiceAnnouncementsEnabled: Boolean = true
) {
    val myPlayer: PlayerState?
        get() = match?.players?.firstOrNull { it.id == playerId }

    val amIAdmin: Boolean
        get() = isHostMode

    val myRole: PlayerRole
        get() = myPlayer?.role ?: draft.hostRole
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
    private var cloudPositionListeners: List<ListenerRegistration> = emptyList()
    private var cloudBurstListeners: List<ListenerRegistration> = emptyList()
    private var lastPositionsSubscriptionKey: String? = null
    private var lastBurstSubscriptionKey: String? = null
    private var latestCloudMeta: CloudRoomMeta? = null
    private var latestCloudPlayers: List<PlayerState> = emptyList()
    private var latestCloudPositions: Map<String, CloudPosition> = emptyMap()
    private var generalCloudMessages: List<ChatMessage> = emptyList()
    private var teamCloudMessages: List<ChatMessage> = emptyList()
    private var lastCloudSeenMessageIds: Set<String> = emptySet()
    private var initializedChatOnce = false
    private var lastCloudLocationPushMs = 0L
    private var lastCloudSyncWriteMs = 0L
    private var lastCloudHostRevealState = false
    private var lastCloudHostPhase: GamePhase = GamePhase.LOBBY
    private var cloudSessionStartedMs = 0L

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
    private var narratorLastPowerUpUnlocked: Boolean = false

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
                }
            }
        }
        viewModelScope.launch {
            voiceHelper.isRecording.collect { rec -> _uiState.update { it.copy(isRecordingVoice = rec) } }
        }
        viewModelScope.launch {
            voiceHelper.recordingElapsedMs.collect { ms -> _uiState.update { it.copy(recordingElapsedMs = ms) } }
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
                if (!_uiState.value.isCloudMode) _uiState.update { it.copy(liveMicLevel = lvl) }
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
                if (_uiState.value.isCloudMode) _uiState.update { it.copy(liveMicLevel = lvl) }
            }
        }
        viewModelScope.launch {
            cloudWalkie.activeSpeaker.collect { spk ->
                if (_uiState.value.isCloudMode) _uiState.update { it.copy(liveSpeaker = spk) }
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
        if (state.isTransmittingLive || state.liveSpeaker != null) return
        gameNarrator.announce(text)
    }

    private fun resetNarratorTracking() {
        narratorRoomCode = null
        narratorLastPhase = null
        narratorLastRevealActive = false
        narratorLastFoundIds = emptySet()
        narratorLastAlarmId = 0L
        narratorLastPowerUpUnlocked = false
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

        // First observation for this room: record baseline silently without spamming old events
        if (narratorRoomCode != match.roomCode) {
            narratorRoomCode = match.roomCode
            narratorLastPhase = match.phase
            narratorLastRevealActive = match.revealActive
            narratorLastFoundIds = currentFoundIds
            narratorLastAlarmId = match.lastAlarmId
            narratorLastPowerUpUnlocked = powerUpUnlocked
            return
        }

        val prevPhase = narratorLastPhase
        val prevReveal = narratorLastRevealActive
        val prevFound = narratorLastFoundIds
        val prevAlarmId = narratorLastAlarmId
        val prevUnlocked = narratorLastPowerUpUnlocked

        narratorLastPhase = match.phase
        narratorLastRevealActive = match.revealActive
        narratorLastFoundIds = currentFoundIds
        narratorLastAlarmId = match.lastAlarmId
        narratorLastPowerUpUnlocked = powerUpUnlocked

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
                    announceEvent("Se acabó el tiempo para esconderse. ¡Cazadores, a buscar!")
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

        // 2. Radar location reveal transitions
        if (match.phase == GamePhase.SEEKING && prevReveal != match.revealActive) {
            if (match.revealActive) {
                announceEvent("¡Atención! La ubicación de los escondidos se muestra ahora en el radar.")
            } else {
                announceEvent("Radar cerrado. Los escondidos vuelven a estar ocultos.")
            }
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
                showBanner(lastError?.message ?: "No se pudo crear la sala en la nube")
                return@launch
            }

            latestCloudMeta = meta
            latestCloudPlayers = meta.snapshot.players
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

    fun joinRoomByCode(rawCode: String, role: PlayerRole, onSuccess: () -> Unit) {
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
                    latestCloudMeta = meta
                    _uiState.update {
                        it.copy(
                            playerId = uid,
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
                    state.myFix?.let { pushMyLocation(it, force = true) }
                    onSuccess()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isJoining = false,
                            joinError = err.message ?: "No se pudo unir a la sala $code"
                        )
                    }
                }
            )
        }
    }

    fun joinRoom(rawLinkOrHost: String, codeOverride: String, role: PlayerRole, onSuccess: () -> Unit) {
        val parsed = QrCodeUtil.parseJoinLink(rawLinkOrHost)
        if (parsed == null) {
            _uiState.update { it.copy(joinError = "Enlace, código o QR no válido.") }
            return
        }
        val finalCode = codeOverride.trim().uppercase().ifBlank { parsed.roomCode }
        if (parsed.hostIp.equals("NUBE", ignoreCase = true) || parsed.hostIp.isBlank()) {
            joinRoomByCode(finalCode, role, onSuccess)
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
        initializedChatOnce = false
        lastCloudSeenMessageIds = emptySet()
        generalCloudMessages = emptyList()
        teamCloudMessages = emptyList()
        latestCloudPositions = emptyMap()
        lastPositionsSubscriptionKey = null
        lastBurstSubscriptionKey = null
        lastCloudHostRevealState = false
        lastCloudHostPhase = latestCloudMeta?.snapshot?.phase ?: GamePhase.LOBBY

        cloudRoomJob = viewModelScope.launch {
            cloudRepo.observeRoom(roomCode).collect { meta ->
                if (meta == null) {
                    if (_uiState.value.match?.roomCode == roomCode) {
                        showBanner("El administrador cerró la sala")
                        stopSession(remoteDelete = false)
                    }
                    return@collect
                }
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
                _uiState.update { it.copy(lastRevealAlertState = meta.snapshot.revealActive) }
                rebuildMergedCloudSnapshot()
                refreshPositionAndBurstListeners(roomCode, myUid)
            }
        }

        cloudPlayersJob = viewModelScope.launch {
            cloudRepo.observePlayers(roomCode).collect { players ->
                latestCloudPlayers = players
                rebuildMergedCloudSnapshot()
                refreshPositionAndBurstListeners(roomCode, myUid)
                if (isHost) {
                    checkCloudAllHidersFound(roomCode, players)
                }
            }
        }

        cloudChatGeneralJob = viewModelScope.launch {
            cloudRepo.observeChatChannel(roomCode, ChatChannel.GENERAL, null).collect { msgs ->
                generalCloudMessages = msgs
                mergeCloudChatMessages()
            }
        }

        cloudClockJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                if (isHost) {
                    tickCloudHostMatch(roomCode)
                } else {
                    tickCloudClientDisplay()
                }
            }
        }
    }

    private fun refreshPositionAndBurstListeners(roomCode: String, myUid: String) {
        val meta = latestCloudMeta ?: return
        val myRole = latestCloudPlayers.firstOrNull { it.id == myUid }?.role ?: _uiState.value.draft.hostRole
        val fullVis = meta.snapshot.phase == GamePhase.LOBBY ||
            meta.snapshot.phase == GamePhase.FINISHED ||
            meta.snapshot.revealActive

        val posKey = "$roomCode|$myUid|${myRole.name}|$fullVis"
        if (posKey != lastPositionsSubscriptionKey) {
            lastPositionsSubscriptionKey = posKey
            cloudPositionListeners.forEach { it.remove() }
            cloudPositionListeners = cloudRepo.listenPositions(
                roomCode = roomCode,
                myUid = myUid,
                myRole = myRole,
                fullVisibility = fullVis,
                onUpdate = { map ->
                    latestCloudPositions = map
                    rebuildMergedCloudSnapshot()
                }
            )
        }

        val burstKey = "$roomCode|${myRole.name}"
        if (burstKey != lastBurstSubscriptionKey) {
            lastBurstSubscriptionKey = burstKey
            cloudBurstListeners.forEach { it.remove() }
            val regs = mutableListOf<ListenerRegistration>()
            cloudRepo.listenVoiceBursts(roomCode, ChatChannel.GENERAL, null, cloudSessionStartedMs) { burst ->
                if (burst.senderId != myUid) cloudWalkie.enqueueIncomingBurst(burst)
            }?.let { regs += it }
            cloudRepo.listenVoiceBursts(roomCode, ChatChannel.TEAM, myRole, cloudSessionStartedMs) { burst ->
                if (burst.senderId != myUid) cloudWalkie.enqueueIncomingBurst(burst)
            }?.let { regs += it }
            cloudBurstListeners = regs

            cloudChatTeamJob?.cancel()
            cloudChatTeamJob = viewModelScope.launch {
                cloudRepo.observeChatChannel(roomCode, ChatChannel.TEAM, myRole).collect { msgs ->
                    teamCloudMessages = msgs
                    mergeCloudChatMessages()
                }
            }
        }
    }

    private fun mergeCloudChatMessages() {
        val merged = (generalCloudMessages + teamCloudMessages)
            .distinctBy { it.id }
            .sortedBy { it.timestampMs }
            .takeLast(200)
        val myUid = _uiState.value.playerId
        val unreadDelta = if (!initializedChatOnce) {
            initializedChatOnce = true
            0
        } else {
            val fresh = merged.filter { it.id !in lastCloudSeenMessageIds && it.senderId != myUid }
            if (_uiState.value.isChatOpen) 0 else fresh.size
        }
        lastCloudSeenMessageIds = merged.map { it.id }.toSet()
        _uiState.update { state ->
            state.copy(
                chatMessages = merged,
                unreadChatCount = if (state.isChatOpen) 0 else state.unreadChatCount + unreadDelta
            )
        }
    }

    private fun rebuildMergedCloudSnapshot() {
        val meta = latestCloudMeta ?: return
        val combinedPlayers = latestCloudPlayers.map { p ->
            val pos = latestCloudPositions[p.id]
            val out = if (pos != null && (meta.snapshot.phase == GamePhase.HIDING || meta.snapshot.phase == GamePhase.SEEKING)) {
                !GeoMath.isInsideArea(pos.location, meta.snapshot.area, meta.snapshot.shrinkProgress)
            } else p.outOfZone
            p.copy(
                location = pos?.location,
                accuracyMeters = pos?.accuracyMeters ?: 0f,
                lastUpdatedMs = pos?.updatedAtMs ?: p.lastUpdatedMs,
                outOfZone = out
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
        _uiState.update { state ->
            state.copy(
                match = meta.snapshot.copy(
                    players = evaluated,
                    serverTimeMs = now
                )
            )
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
                st.copy(match = st.match?.copy(phaseRemainingSeconds = remaining, nextRevealInSeconds = remaining))
            }
        } else {
            val totalRemaining = (rules.matchDurationSeconds - elapsedSec).coerceAtLeast(0)
            val cyclePos = elapsedSec % rules.revealIntervalSeconds
            val revealActive = cyclePos < rules.revealDurationSeconds
            val revealLeft = if (revealActive) rules.revealDurationSeconds - cyclePos else 0
            val nextRevealIn = rules.revealIntervalSeconds - cyclePos
            val shrinkProg = if (meta.snapshot.area.shrinkEnabled && meta.snapshot.area.type != AreaType.CITY) {
                min(1.0, elapsedSec.toDouble() / meta.snapshot.area.shrinkDurationSeconds.coerceAtLeast(1))
            } else 0.0
            _uiState.update { st ->
                st.copy(
                    match = st.match?.copy(
                        seekingElapsedSeconds = elapsedSec,
                        phaseRemainingSeconds = totalRemaining,
                        revealActive = revealActive,
                        revealRemainingSeconds = revealLeft,
                        nextRevealInSeconds = nextRevealIn,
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
                lastCloudSyncWriteMs = now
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
                            "shrinkProgress" to 0.0
                        )
                    )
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

            val cyclePos = elapsedSec % rules.revealIntervalSeconds
            val revealActive = cyclePos < rules.revealDurationSeconds
            val revealLeft = if (revealActive) rules.revealDurationSeconds - cyclePos else 0
            val nextRevealIn = rules.revealIntervalSeconds - cyclePos
            val shrinkProg = if (match.area.shrinkEnabled && match.area.type != AreaType.CITY) {
                min(1.0, elapsedSec.toDouble() / match.area.shrinkDurationSeconds.coerceAtLeast(1))
            } else 0.0

            val revealChanged = revealActive != lastCloudHostRevealState || lastCloudHostPhase != GamePhase.SEEKING
            lastCloudHostPhase = GamePhase.SEEKING
            lastCloudHostRevealState = revealActive

            _uiState.update { st ->
                st.copy(
                    match = st.match?.copy(
                        seekingElapsedSeconds = elapsedSec,
                        phaseRemainingSeconds = totalRemaining,
                        revealActive = revealActive,
                        revealRemainingSeconds = revealLeft,
                        nextRevealInSeconds = nextRevealIn,
                        shrinkProgress = shrinkProg
                    )
                )
            }

            if (revealChanged || now - lastCloudSyncWriteMs >= 8_000L) {
                lastCloudSyncWriteMs = now
                viewModelScope.launch {
                    cloudRepo.updateRoomFields(
                        roomCode,
                        mapOf(
                            "seekingElapsedSeconds" to elapsedSec,
                            "phaseRemainingSeconds" to totalRemaining,
                            "revealActive" to revealActive,
                            "revealRemainingSeconds" to revealLeft,
                            "nextRevealInSeconds" to nextRevealIn,
                            "shrinkProgress" to shrinkProg
                        )
                    )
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
        if (!state.isHostMode) return
        val match = state.match ?: return
        val target = match.players.firstOrNull { it.id == playerId } ?: return
        val nextRole = if (target.role == PlayerRole.HIDER) PlayerRole.HUNTER else PlayerRole.HIDER
        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.updatePlayerFields(match.roomCode, playerId, mapOf("role" to nextRole.name))
                if (playerId == state.playerId && state.myFix != null) {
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
            state.myPlayer?.let { walkieEngine.updateIdentity(it.id, it.name, it.role) }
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
        if (!state.isHostMode) return
        val match = state.match ?: return
        val target = match.players.firstOrNull { it.id == playerId } ?: return
        if (target.isHost) return
        if (state.isCloudMode) {
            viewModelScope.launch { cloudRepo.removePlayerByHost(match.roomCode, playerId) }
        } else {
            _uiState.update { st ->
                st.copy(match = st.match?.copy(players = st.match.players.filterNot { it.id == playerId }))
            }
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
        lastCloudSyncWriteMs = now

        if (state.isCloudMode) {
            viewModelScope.launch {
                cloudRepo.updateRoomFields(
                    match.roomCode,
                    mapOf(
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
                        "lastAlarmAtMs" to 0L
                    )
                )
                match.players.forEach { p ->
                    cloudRepo.updatePlayerFields(
                        match.roomCode, p.id,
                        mapOf(
                            "found" to false,
                            "separatedFromHunters" to false,
                            "maxHunterDistanceMeters" to 0.0,
                            "powerUpUsesLeft" to match.rules.soundPowerUpUsesPerHunter.coerceIn(0, 15)
                        )
                    )
                }
            }
            _uiState.update { it.copy(lastProcessedAlarmId = 0L) }
            vibratePulse(long = true)
            return true
        }

        _uiState.update {
            it.copy(
                lastProcessedAlarmId = 0L,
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
                    players = match.players.map { p ->
                        p.copy(
                            found = false,
                            separatedFromHunters = false,
                            maxHunterDistanceMeters = 0.0,
                            powerUpUsesLeft = match.rules.soundPowerUpUsesPerHunter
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
                    .onFailure { showBanner("No se pudo activar la alarma") }
            }
            showBanner("¡Alarma sonora enviada a los escondidos!")
        } else if (state.isHostMode) {
            triggerAlarmInternal(state.playerId)
        } else {
            viewModelScope.launch {
                client.triggerSoundAlarm(state.connectedHostIp, state.connectedHostPort, state.playerId)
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
            viewModelScope.launch {
                cloudRepo.updateRoomFields(
                    match.roomCode,
                    mapOf(
                        "phase" to GamePhase.LOBBY.name,
                        "phaseStartMs" to 0L,
                        "pausedAtElapsedMs" to 0L,
                        "phaseRemainingSeconds" to match.rules.hideDurationSeconds,
                        "seekingElapsedSeconds" to 0,
                        "revealActive" to false,
                        "revealRemainingSeconds" to 0,
                        "shrinkProgress" to 0.0,
                        "paused" to false,
                        "winner" to WinnerTeam.NONE.name,
                        "lastAlarmId" to 0L,
                        "lastAlarmBy" to "",
                        "lastAlarmAtMs" to 0L
                    )
                )
                match.players.forEach { p ->
                    cloudRepo.updatePlayerFields(
                        match.roomCode, p.id,
                        mapOf(
                            "found" to false,
                            "outOfZone" to false,
                            "separatedFromHunters" to false,
                            "maxHunterDistanceMeters" to 0.0,
                            "powerUpUsesLeft" to match.rules.soundPowerUpUsesPerHunter.coerceIn(0, 15)
                        )
                    )
                }
            }
            _uiState.update { it.copy(lastProcessedAlarmId = 0L) }
            return
        }
        hostTickJob?.cancel()
        _uiState.update { st ->
            val m = st.match ?: return@update st
            st.copy(
                lastProcessedAlarmId = 0L,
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
                    players = m.players.map { p ->
                        p.copy(
                            found = false, outOfZone = false,
                            separatedFromHunters = false, maxHunterDistanceMeters = 0.0,
                            powerUpUsesLeft = m.rules.soundPowerUpUsesPerHunter
                        )
                    }
                )
            )
        }
    }

    fun markPlayerFound(playerId: String, found: Boolean) {
        val state = _uiState.value
        val match = state.match ?: return
        if (state.isCloudMode) {
            if (playerId != state.playerId && !state.isHostMode) {
                showBanner("Pide al jugador que pulse «¡Me encontraron!» o al admin")
                return
            }
            viewModelScope.launch {
                cloudRepo.updatePlayerFields(match.roomCode, playerId, mapOf("found" to found))
                val target = match.players.firstOrNull { it.id == playerId }
                val loc = if (playerId == state.playerId) state.myFix?.point ?: target?.location else target?.location
                val acc = if (playerId == state.playerId) state.myFix?.accuracyMeters ?: 0f else target?.accuracyMeters ?: 0f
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
                !GeoMath.isInsideArea(point, match.area, match.shrinkProgress)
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
            val cyclePos = elapsedSec % rules.revealIntervalSeconds
            val revealActive = cyclePos < rules.revealDurationSeconds
            val revealLeft = if (revealActive) rules.revealDurationSeconds - cyclePos else 0
            val nextRevealIn = rules.revealIntervalSeconds - cyclePos
            val shrinkProg = if (match.area.shrinkEnabled && match.area.type != AreaType.CITY) {
                min(1.0, elapsedSec.toDouble() / match.area.shrinkDurationSeconds.coerceAtLeast(1))
            } else 0.0
            val updatedZone = match.players.map { p ->
                p.copy(outOfZone = p.location?.let { !GeoMath.isInsideArea(it, match.area, shrinkProg) } ?: false)
            }
            val updatedPlayers = evaluateHunterSeparation(updatedZone, rules)
            _uiState.update {
                it.copy(
                    lastRevealAlertState = revealActive,
                    match = match.copy(
                        seekingElapsedSeconds = elapsedSec,
                        phaseRemainingSeconds = totalRemaining,
                        revealActive = revealActive,
                        revealRemainingSeconds = revealLeft,
                        nextRevealInSeconds = nextRevealIn,
                        shrinkProgress = shrinkProg,
                        players = updatedPlayers,
                        serverTimeMs = now
                    )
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
            if (!force && now - lastCloudLocationPushMs < 2500L) return
            lastCloudLocationPushMs = now
            val me = state.myPlayer
            viewModelScope.launch {
                cloudRepo.writePosition(
                    roomCode = match.roomCode,
                    playerUid = state.playerId,
                    role = me?.role ?: state.draft.hostRole,
                    found = me?.found ?: false,
                    point = fix.point,
                    accuracyMeters = fix.accuracyMeters
                )
            }
            return
        }
        if (state.isHostMode) {
            updatePlayerLocationInternal(state.playerId, fix.point, fix.accuracyMeters)
        } else if (state.connectedHostIp.isNotBlank()) {
            viewModelScope.launch {
                client.sendLocation(state.connectedHostIp, state.connectedHostPort, state.playerId, fix.point, fix.accuracyMeters)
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
        val outOfZone = !GeoMath.isInsideArea(ping.point, currentMatch.area, currentMatch.shrinkProgress)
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

    fun startLiveWalkie(channel: ChatChannel = _uiState.value.walkieChannel): Boolean {
        val state = _uiState.value
        if (state.match == null) return false
        _uiState.update { it.copy(walkieChannel = channel) }
        if (state.isCloudMode) {
            val ok = cloudWalkie.startTransmitting(channel)
            if (!ok) showBanner("No se pudo activar el micrófono")
            return ok
        }
        val me = state.myPlayer
        walkieEngine.updateIdentity(state.playerId, me?.name ?: state.playerName.ifBlank { "Jugador" }, state.myRole)
        val ok = walkieEngine.startTransmitting(channel)
        if (!ok) showBanner("No se pudo activar el micrófono en vivo")
        return ok
    }

    fun stopLiveWalkie() {
        if (_uiState.value.isCloudMode) {
            cloudWalkie.stopTransmitting()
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
        cloudPositionListeners.forEach { it.remove() }
        cloudPositionListeners = emptyList()
        cloudBurstListeners.forEach { it.remove() }
        cloudBurstListeners = emptyList()
    }

    fun stopSession(remoteDelete: Boolean = true) {
        val currentState = _uiState.value
        val activeCode = currentState.match?.roomCode
        val wasCloud = currentState.isCloudMode
        val wasHost = currentState.isHostMode

        cancelCloudObservers()
        hostTickJob?.cancel(); hostTickJob = null
        clientPollJob?.cancel(); clientPollJob = null
        voiceHelper.release()
        walkieEngine.stop()
        cloudWalkie.release()
        server?.stop(); server = null

        if (remoteDelete && wasCloud && !activeCode.isNullOrBlank()) {
            viewModelScope.launch {
                cloudRepo.leaveRoom(activeCode, isHost = wasHost)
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
        resetNarratorTracking()

        _uiState.update {
            it.copy(
                match = null,
                isHostMode = false,
                isCloudMode = true,
                connectedHostIp = "",
                joinError = null,
                lastRevealAlertState = false,
                chatMessages = emptyList(),
                unreadChatCount = 0,
                isChatOpen = false,
                walkieReady = false,
                isTransmittingLive = false,
                liveMicLevel = 0f,
                liveSpeaker = null
            )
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
        voiceHelper.release()
        walkieEngine.stop()
        cloudWalkie.release()
        gameNarrator.release()
        locationTracker.stop()
        stopSession(remoteDelete = false)
    }
}
