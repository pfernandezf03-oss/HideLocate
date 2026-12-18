package com.example.data

import android.content.Context
import android.util.Base64
import com.example.R
import com.example.audio.CloudVoiceBurstItem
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
import com.example.model.ShrinkMode
import com.example.model.WinnerTeam
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

data class CloudRoomMeta(
    val snapshot: MatchSnapshot,
    val hostUid: String,
    val memberUids: List<String>,
    val phaseStartMs: Long,
    val pausedAtElapsedMs: Long
)

data class CloudPosition(
    val userId: String,
    val role: PlayerRole,
    val found: Boolean,
    val location: GeoPoint,
    val accuracyMeters: Float,
    val updatedAtMs: Long
)

class CloudMatchRepository(context: Context) {
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(
        context.getString(R.string.firestore_database_id)
    )

    private val roomsCol get() = db.collection("rooms")
    private val usersCol get() = db.collection("users")

    fun currentUserId(): String? = Firebase.auth.currentUser?.uid

    fun requireUserId(): String = Firebase.auth.currentUser?.uid
        ?: throw IllegalStateException("Debes iniciar sesión con Google primero.")

    suspend fun upsertUserProfile(displayName: String): Result<Unit> {
        val uid = currentUserId() ?: return Result.failure(IllegalStateException("Sin sesión"))
        val safeName = displayName.trim().ifBlank { "Jugador" }.take(40)
        val path = "users/$uid"
        return try {
            val docRef = usersCol.document(uid)
            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(
                    mapOf(
                        "displayName" to safeName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "displayName" to safeName,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun createRoom(
        roomCode: String,
        hostName: String,
        hostRole: PlayerRole,
        area: AreaConfig,
        rules: MatchRules,
        initialFix: GeoPoint?,
        initialAccuracy: Float
    ): Result<CloudRoomMeta> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanCode = roomCode.filter { it.isDigit() }.take(5)
        if (cleanCode.length != 5) {
            return Result.failure(IllegalArgumentException("Código de sala inválido"))
        }
        val path = "rooms/$cleanCode"
        return try {
            val roomRef = roomsCol.document(cleanCode)
            val existing = roomRef.get().await()
            if (existing.exists()) {
                return Result.failure(IllegalStateException("Ese código ya está en uso, intenta de nuevo."))
            }

            val roomData = mapOf(
                "hostUid" to uid,
                "memberUids" to listOf(uid),
                "phase" to GamePhase.LOBBY.name,
                "area" to areaToMap(area),
                "rules" to rulesToMap(rules),
                "phaseStartMs" to 0L,
                "pausedAtElapsedMs" to 0L,
                "phaseRemainingSeconds" to rules.hideDurationSeconds.coerceIn(0, 18000),
                "seekingElapsedSeconds" to 0,
                "revealActive" to false,
                "revealRemainingSeconds" to 0,
                "nextRevealInSeconds" to rules.hideDurationSeconds.coerceIn(0, 18000),
                "shrinkProgress" to 0.0,
                "paused" to false,
                "winner" to WinnerTeam.NONE.name,
                "lastAlarmId" to 0L,
                "lastAlarmBy" to "",
                "lastAlarmAtMs" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            // Must write parent room doc FIRST so subcollection security rule sees hostUid & memberUids
            roomRef.set(roomData).await()

            val playerData = mapOf(
                "userId" to uid,
                "name" to hostName.trim().ifBlank { "Admin" }.take(32),
                "role" to hostRole.name,
                "host" to true,
                "found" to false,
                "outOfZone" to false,
                "powerUpUsesLeft" to rules.soundPowerUpUsesPerHunter.coerceIn(0, 15),
                "separatedFromHunters" to false,
                "maxHunterDistanceMeters" to 0.0,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            roomRef.collection("players").document(uid).set(playerData).await()

            if (initialFix != null) {
                writePosition(cleanCode, uid, hostRole, false, initialFix, initialAccuracy)
            }

            val hostPlayer = PlayerState(
                id = uid,
                name = hostName.trim().ifBlank { "Admin" }.take(32),
                role = hostRole,
                isHost = true,
                location = initialFix,
                accuracyMeters = initialAccuracy,
                powerUpUsesLeft = rules.soundPowerUpUsesPerHunter
            )
            Result.success(
                CloudRoomMeta(
                    snapshot = MatchSnapshot(
                        roomCode = cleanCode,
                        hostIp = "NUBE",
                        hostPort = 0,
                        phase = GamePhase.LOBBY,
                        area = area,
                        rules = rules,
                        players = listOf(hostPlayer),
                        phaseRemainingSeconds = rules.hideDurationSeconds
                    ),
                    hostUid = uid,
                    memberUids = listOf(uid),
                    phaseStartMs = 0L,
                    pausedAtElapsedMs = 0L
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinRoomByCode(
        rawCode: String,
        playerName: String,
        desiredRole: PlayerRole,
        initialFix: GeoPoint?,
        initialAccuracy: Float
    ): Result<Pair<CloudRoomMeta, Boolean>> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val code = rawCode.filter { it.isDigit() }.take(5)
        if (code.length != 5) {
            return Result.failure(IllegalArgumentException("Introduce el código numérico de 5 dígitos."))
        }
        val path = "rooms/$code"
        return try {
            val roomRef = roomsCol.document(code)
            val snap = roomRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("No existe la sala $code. Revisa el código con el admin."))
            }
            val meta = parseRoomMeta(code, snap)
                ?: return Result.failure(IllegalStateException("No se pudo leer la sala $code."))

            val alreadyMember = uid in meta.memberUids
            if (!alreadyMember && meta.snapshot.phase != GamePhase.LOBBY) {
                return Result.failure(
                    IllegalStateException("La partida ya ha empezado. No se puede entrar nadie más.")
                )
            }

            if (!alreadyMember) {
                roomRef.update(
                    mapOf(
                        "memberUids" to FieldValue.arrayUnion(uid),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val playerRef = roomRef.collection("players").document(uid)
            val playerSnap = playerRef.get().await()
            val cleanName = playerName.trim().ifBlank { "Jugador" }.take(32)
            val isHost = meta.hostUid == uid

            if (!playerSnap.exists()) {
                playerRef.set(
                    mapOf(
                        "userId" to uid,
                        "name" to cleanName,
                        "role" to desiredRole.name,
                        "host" to isHost,
                        "found" to false,
                        "outOfZone" to false,
                        "powerUpUsesLeft" to meta.snapshot.rules.soundPowerUpUsesPerHunter.coerceIn(0, 15),
                        "separatedFromHunters" to false,
                        "maxHunterDistanceMeters" to 0.0,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else if (meta.snapshot.phase == GamePhase.LOBBY) {
                playerRef.update(
                    mapOf(
                        "name" to cleanName,
                        "role" to desiredRole.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val effectiveRole = if (playerSnap.exists() && meta.snapshot.phase != GamePhase.LOBBY) {
                PlayerRole.entries.firstOrNull { it.name == playerSnap.getString("role") } ?: desiredRole
            } else desiredRole
            val effectiveFound = playerSnap.getBoolean("found") ?: false

            if (initialFix != null) {
                writePosition(code, uid, effectiveRole, effectiveFound, initialFix, initialAccuracy)
            }

            val updatedMeta = if (!alreadyMember) {
                meta.copy(memberUids = meta.memberUids + uid)
            } else meta
            Result.success(updatedMeta to isHost)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun leaveRoom(roomCode: String, isHost: Boolean): Result<Unit> {
        val uid = currentUserId() ?: return Result.success(Unit)
        val path = "rooms/$roomCode"
        return try {
            val roomRef = roomsCol.document(roomCode)
            if (isHost) {
                roomRef.collection("players").document(uid).delete().await()
                roomRef.collection("positions").document(uid).delete().await()
                roomRef.delete().await()
            } else {
                runCatching { roomRef.collection("players").document(uid).delete().await() }
                runCatching { roomRef.collection("positions").document(uid).delete().await() }
                roomRef.update(
                    mapOf(
                        "memberUids" to FieldValue.arrayRemove(uid),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeRoom(roomCode: String): Flow<CloudRoomMeta?> {
        val path = "rooms/$roomCode"
        return roomsCol.document(roomCode)
            .snapshots()
            .map { snap -> if (snap.exists()) parseRoomMeta(roomCode, snap) else null }
            .catch { e ->
                handleFirestoreError(e, OperationType.GET, path)
                emit(null)
            }
    }

    fun observePlayers(roomCode: String): Flow<List<PlayerState>> {
        val path = "rooms/$roomCode/players"
        return roomsCol.document(roomCode)
            .collection("players")
            .snapshots()
            .map { querySnap ->
                querySnap.documents.mapNotNull { parsePlayerDoc(it) }
                    .sortedWith(compareByDescending<PlayerState> { it.isHost }.thenBy { it.name.lowercase() })
            }
            .catch { e ->
                handleFirestoreError(e, OperationType.LIST, path)
                emit(emptyList())
            }
    }

    /**
     * Attaches static-rule-safe snapshot listeners for positions depending on revealActive & viewer role.
     * Avoids Firestore PERMISSION_DENIED on hidden hider coordinates during SEEKING.
     */
    fun listenPositions(
        roomCode: String,
        myUid: String,
        myRole: PlayerRole,
        fullVisibility: Boolean,
        onUpdate: (Map<String, CloudPosition>) -> Unit
    ): List<ListenerRegistration> {
        val col = roomsCol.document(roomCode).collection("positions")
        val merged = mutableMapOf<String, CloudPosition>()
        val registrations = mutableListOf<ListenerRegistration>()

        fun emitAll() {
            onUpdate(merged.toMap())
        }

        if (fullVisibility) {
            registrations += col.addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions")
                    return@addSnapshotListener
                }
                merged.clear()
                snap?.documents?.forEach { doc ->
                    parsePositionDoc(doc)?.let { merged[it.userId] = it }
                }
                emitAll()
            }
        } else {
            val buckets = mutableMapOf<String, List<CloudPosition>>()
            fun rebuild(key: String, list: List<CloudPosition>) {
                buckets[key] = list
                merged.clear()
                buckets.values.flatten().forEach { merged[it.userId] = it }
                emitAll()
            }

            // 1. Always watch own doc
            registrations += col.document(myUid).addSnapshotListener { doc, err ->
                if (err != null) {
                    handleFirestoreError(err, OperationType.GET, "rooms/$roomCode/positions/$myUid")
                    return@addSnapshotListener
                }
                val item = doc?.takeIf { it.exists() }?.let { parsePositionDoc(it) }
                rebuild("self", listOfNotNull(item))
            }
            // 2. Always watch hunters (public to room members)
            registrations += col.whereEqualTo("role", PlayerRole.HUNTER.name)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions?role=HUNTER")
                        return@addSnapshotListener
                    }
                    rebuild("hunters", snap?.documents?.mapNotNull { parsePositionDoc(it) }.orEmpty())
                }
            // 3. Always watch found players (so everyone can see who is heading to meeting zone)
            registrations += col.whereEqualTo("found", true)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions?found=true")
                        return@addSnapshotListener
                    }
                    rebuild("found", snap?.documents?.mapNotNull { parsePositionDoc(it) }.orEmpty())
                }
            // 4. Hiders can always see fellow hiders
            if (myRole == PlayerRole.HIDER) {
                registrations += col.whereEqualTo("role", PlayerRole.HIDER.name)
                    .addSnapshotListener { snap, err ->
                        if (err != null) {
                            handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions?role=HIDER")
                            return@addSnapshotListener
                        }
                        rebuild("hiders", snap?.documents?.mapNotNull { parsePositionDoc(it) }.orEmpty())
                    }
            }
        }
        return registrations
    }

    fun observeChatChannel(
        roomCode: String,
        channel: ChatChannel,
        teamRole: PlayerRole?
    ): Flow<List<ChatMessage>> {
        val col = roomsCol.document(roomCode).collection("messages")
        val query = if (channel == ChatChannel.GENERAL) {
            col.whereEqualTo("channel", ChatChannel.GENERAL.name)
        } else {
            val team = teamRole ?: return flowOf(emptyList())
            col.whereEqualTo("channel", ChatChannel.TEAM.name)
                .whereEqualTo("team", team.name)
        }
        return query.snapshots()
            .map { snap ->
                snap.documents.mapNotNull { parseMessageDoc(it) }
                    .sortedBy { it.timestampMs }
            }
            .catch { e ->
                handleFirestoreError(e, OperationType.LIST, "rooms/$roomCode/messages")
                emit(emptyList())
            }
    }

    fun listenVoiceBursts(
        roomCode: String,
        channel: ChatChannel,
        teamRole: PlayerRole?,
        sinceMs: Long,
        onNewBurst: (CloudVoiceBurstItem) -> Unit
    ): ListenerRegistration? {
        val col = roomsCol.document(roomCode).collection("voiceBursts")
        val query = if (channel == ChatChannel.GENERAL) {
            col.whereEqualTo("channel", ChatChannel.GENERAL.name)
        } else {
            val team = teamRole ?: return null
            col.whereEqualTo("channel", ChatChannel.TEAM.name)
                .whereEqualTo("team", team.name)
        }
        val seenIds = mutableSetOf<String>()
        return query.addSnapshotListener { snap, err ->
            if (err != null) {
                handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/voiceBursts")
                return@addSnapshotListener
            }
            snap?.documentChanges?.forEach { change ->
                if (change.type != com.google.firebase.firestore.DocumentChange.Type.ADDED) return@forEach
                val doc = change.document
                if (!seenIds.add(doc.id)) return@forEach
                val ts = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?.toDate()?.time ?: System.currentTimeMillis()
                if (ts < sinceMs - 2000L) return@forEach

                val senderUid = doc.getString("senderUid").orEmpty()
                val senderName = doc.getString("senderName") ?: "Jugador"
                val roleStr = doc.getString("senderRole") ?: PlayerRole.HIDER.name
                val role = PlayerRole.entries.firstOrNull { it.name == roleStr } ?: PlayerRole.HIDER
                val chStr = doc.getString("channel") ?: ChatChannel.GENERAL.name
                val ch = ChatChannel.entries.firstOrNull { it.name == chStr } ?: ChatChannel.GENERAL
                val audio = doc.getString("audioBase64").orEmpty()
                val duration = (doc.get("durationMs") as? Number)?.toInt() ?: 1200
                if (audio.length >= 64) {
                    onNewBurst(
                        CloudVoiceBurstItem(
                            id = doc.id,
                            senderId = senderUid,
                            senderName = senderName,
                            senderRole = role,
                            channel = ch,
                            audioBase64 = audio,
                            durationMs = duration
                        )
                    )
                }
            }
        }
    }

    suspend fun writePosition(
        roomCode: String,
        playerUid: String,
        role: PlayerRole,
        found: Boolean,
        point: GeoPoint,
        accuracyMeters: Float
    ): Result<Unit> {
        val path = "rooms/$roomCode/positions/$playerUid"
        return try {
            roomsCol.document(roomCode).collection("positions").document(playerUid)
                .set(
                    mapOf(
                        "userId" to playerUid,
                        "role" to role.name,
                        "found" to found,
                        "lat" to point.lat.coerceIn(-90.0, 90.0),
                        "lng" to point.lng.coerceIn(-180.0, 180.0),
                        "accuracyMeters" to accuracyMeters.toDouble().coerceIn(0.0, 5000.0),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateRoomFields(roomCode: String, fields: Map<String, Any>): Result<Unit> {
        val path = "rooms/$roomCode"
        val clean = fields.toMutableMap().apply {
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            roomsCol.document(roomCode).update(clean).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePlayerFields(
        roomCode: String,
        playerUid: String,
        fields: Map<String, Any>
    ): Result<Unit> {
        val path = "rooms/$roomCode/players/$playerUid"
        val clean = fields.toMutableMap().apply {
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            roomsCol.document(roomCode).collection("players").document(playerUid).update(clean).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun removePlayerByHost(roomCode: String, playerUid: String): Result<Unit> {
        val path = "rooms/$roomCode/players/$playerUid"
        return try {
            val roomRef = roomsCol.document(roomCode)
            runCatching { roomRef.collection("players").document(playerUid).delete().await() }
            runCatching { roomRef.collection("positions").document(playerUid).delete().await() }
            roomRef.update(
                mapOf(
                    "memberUids" to FieldValue.arrayRemove(playerUid),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun triggerAlarm(roomCode: String, alarmId: Long, triggeredBy: String): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            roomsCol.document(roomCode).update(
                mapOf(
                    "lastAlarmId" to alarmId,
                    "lastAlarmBy" to triggeredBy.take(40),
                    "lastAlarmAtMs" to System.currentTimeMillis(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendTextMessage(
        roomCode: String,
        channel: ChatChannel,
        senderName: String,
        senderRole: PlayerRole,
        text: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val msgId = "m_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val path = "rooms/$roomCode/messages/$msgId"
        val payload = buildMap<String, Any> {
            put("channel", channel.name)
            if (channel == ChatChannel.TEAM) put("team", senderRole.name)
            put("type", ChatMessageType.TEXT.name)
            put("senderUid", uid)
            put("senderName", senderName.trim().ifBlank { "Jugador" }.take(32))
            put("senderRole", senderRole.name)
            put("text", text.trim().take(320))
            put("audioDurationMs", 0)
            put("createdAt", FieldValue.serverTimestamp())
        }
        return try {
            roomsCol.document(roomCode).collection("messages").document(msgId).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendVoiceMessage(
        roomCode: String,
        channel: ChatChannel,
        senderName: String,
        senderRole: PlayerRole,
        audioBytes: ByteArray,
        durationMs: Int,
        mimeType: String
    ): Result<String> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val encoded = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        if (encoded.length > 695_000) {
            return Result.failure(IllegalArgumentException("Nota de voz demasiado larga."))
        }
        val msgId = "v_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val path = "rooms/$roomCode/messages/$msgId"
        val payload = buildMap<String, Any> {
            put("channel", channel.name)
            if (channel == ChatChannel.TEAM) put("team", senderRole.name)
            put("type", ChatMessageType.VOICE.name)
            put("senderUid", uid)
            put("senderName", senderName.trim().ifBlank { "Jugador" }.take(32))
            put("senderRole", senderRole.name)
            put("text", "")
            put("audioBase64", encoded)
            put("audioDurationMs", durationMs.coerceIn(0, 35_000))
            put("audioMimeType", mimeType.take(40))
            put("createdAt", FieldValue.serverTimestamp())
        }
        return try {
            roomsCol.document(roomCode).collection("messages").document(msgId).set(payload).await()
            Result.success(msgId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun downloadVoiceMessageBytes(
        roomCode: String,
        messageId: String
    ): Result<Pair<ByteArray, String>> {
        val path = "rooms/$roomCode/messages/$messageId"
        return try {
            val snap = roomsCol.document(roomCode).collection("messages").document(messageId).get().await()
            val encoded = snap.getString("audioBase64")
                ?: return Result.failure(IllegalStateException("Audio no disponible"))
            val mime = snap.getString("audioMimeType") ?: "audio/mp4"
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            Result.success(bytes to mime)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun sendVoiceBurst(
        roomCode: String,
        channel: ChatChannel,
        senderName: String,
        senderRole: PlayerRole,
        audioBase64: String,
        durationMs: Int
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val burstId = "wb_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val path = "rooms/$roomCode/voiceBursts/$burstId"
        val payload = buildMap<String, Any> {
            put("channel", channel.name)
            if (channel == ChatChannel.TEAM) put("team", senderRole.name)
            put("senderUid", uid)
            put("senderName", senderName.trim().ifBlank { "Jugador" }.take(32))
            put("senderRole", senderRole.name)
            put("audioBase64", audioBase64)
            put("durationMs", durationMs.coerceIn(100, 15_000))
            put("createdAt", FieldValue.serverTimestamp())
        }
        return try {
            roomsCol.document(roomCode).collection("voiceBursts").document(burstId).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    // ---- Serialization helpers (strict null stripping & safe numeric coercion) ----

    private fun areaToMap(area: AreaConfig): Map<String, Any> = buildMap {
        put("type", area.type.name)
        put("label", area.label.take(36))
        put("centerLat", area.center.lat)
        put("centerLng", area.center.lng)
        put("initialRadiusMeters", area.initialRadiusMeters)
        put("finalRadiusMeters", area.finalRadiusMeters)
        put("polygon", area.polygon.map { mapOf("lat" to it.lat, "lng" to it.lng) })
        put("shrinkEnabled", area.shrinkEnabled)
        put("shrinkMode", area.shrinkMode.name)
        put("customFinalScale", area.customFinalScale)
        if (area.shrinkTarget != null) {
            put("shrinkTargetLat", area.shrinkTarget.lat)
            put("shrinkTargetLng", area.shrinkTarget.lng)
        }
        put("shrinkDurationSeconds", area.shrinkDurationSeconds)
        put("meetingZoneEnabled", area.meetingZoneEnabled)
        if (area.meetingPoint != null) {
            put("meetingLat", area.meetingPoint.lat)
            put("meetingLng", area.meetingPoint.lng)
        }
        put("meetingRadiusMeters", area.meetingRadiusMeters)
        put("meetingLabel", area.meetingLabel.take(36))
    }

    private fun mapToArea(raw: Map<*, *>?): AreaConfig {
        if (raw == null) return AreaConfig()
        val type = AreaType.entries.firstOrNull { it.name == raw["type"] } ?: AreaType.CIRCLE
        val mode = ShrinkMode.entries.firstOrNull { it.name == raw["shrinkMode"] } ?: ShrinkMode.CONTINUOUS
        val centerLat = (raw["centerLat"] as? Number)?.toDouble() ?: 40.4168
        val centerLng = (raw["centerLng"] as? Number)?.toDouble() ?: -3.7038
        val polyRaw = raw["polygon"] as? List<*>
        val poly = polyRaw?.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val lat = (m["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
            val lng = (m["lng"] as? Number)?.toDouble() ?: return@mapNotNull null
            GeoPoint(lat, lng)
        }.orEmpty()
        val stLat = (raw["shrinkTargetLat"] as? Number)?.toDouble()
        val stLng = (raw["shrinkTargetLng"] as? Number)?.toDouble()
        val mtLat = (raw["meetingLat"] as? Number)?.toDouble()
        val mtLng = (raw["meetingLng"] as? Number)?.toDouble()
        return AreaConfig(
            type = type,
            label = (raw["label"] as? String).orEmpty(),
            center = GeoPoint(centerLat, centerLng),
            initialRadiusMeters = (raw["initialRadiusMeters"] as? Number)?.toDouble() ?: 350.0,
            finalRadiusMeters = (raw["finalRadiusMeters"] as? Number)?.toDouble() ?: 60.0,
            polygon = poly,
            shrinkEnabled = (raw["shrinkEnabled"] as? Boolean) ?: (type == AreaType.CIRCLE),
            shrinkMode = mode,
            customFinalScale = ((raw["customFinalScale"] as? Number)?.toDouble() ?: 0.30).coerceIn(0.15, 1.0),
            shrinkTarget = if (stLat != null && stLng != null) GeoPoint(stLat, stLng) else null,
            shrinkDurationSeconds = ((raw["shrinkDurationSeconds"] as? Number)?.toInt() ?: 1800).coerceIn(300, 18000),
            meetingZoneEnabled = (raw["meetingZoneEnabled"] as? Boolean) ?: false,
            meetingPoint = if (mtLat != null && mtLng != null) GeoPoint(mtLat, mtLng) else null,
            meetingRadiusMeters = ((raw["meetingRadiusMeters"] as? Number)?.toDouble() ?: 30.0).coerceIn(10.0, 200.0),
            meetingLabel = (raw["meetingLabel"] as? String)?.ifBlank { "Zona de reunión" } ?: "Zona de reunión"
        )
    }

    private fun rulesToMap(rules: MatchRules): Map<String, Any> = mapOf(
        "hideDurationSeconds" to rules.hideDurationSeconds.coerceIn(30, 3600),
        "matchDurationSeconds" to rules.matchDurationSeconds.coerceIn(180, 18000),
        "revealIntervalSeconds" to rules.revealIntervalSeconds.coerceIn(30, 1800),
        "revealDurationSeconds" to rules.revealDurationSeconds.coerceIn(5, 180),
        "soundPowerUpEnabled" to rules.soundPowerUpEnabled,
        "soundPowerUpUsesPerHunter" to rules.soundPowerUpUsesPerHunter.coerceIn(0, 15),
        "soundPowerUpUnlockAfterSeconds" to rules.soundPowerUpUnlockAfterSeconds.coerceIn(0, 18000),
        "minPlayersPerTeam" to rules.minPlayersPerTeam.coerceAtLeast(0),
        "hunterSeparationEnabled" to rules.hunterSeparationEnabled,
        "maxHunterSeparationMeters" to rules.maxHunterSeparationMeters.coerceIn(10.0, 500.0),
        "briefingEnabled" to rules.briefingEnabled
    )

    private fun mapToRules(raw: Map<*, *>?): MatchRules {
        if (raw == null) return MatchRules()
        return MatchRules(
            hideDurationSeconds = ((raw["hideDurationSeconds"] as? Number)?.toInt() ?: 300).coerceIn(30, 3600),
            matchDurationSeconds = ((raw["matchDurationSeconds"] as? Number)?.toInt() ?: 1800).coerceIn(180, 18000),
            revealIntervalSeconds = ((raw["revealIntervalSeconds"] as? Number)?.toInt() ?: 300).coerceIn(30, 1800),
            revealDurationSeconds = ((raw["revealDurationSeconds"] as? Number)?.toInt() ?: 30).coerceIn(5, 180),
            soundPowerUpEnabled = (raw["soundPowerUpEnabled"] as? Boolean) ?: true,
            soundPowerUpUsesPerHunter = ((raw["soundPowerUpUsesPerHunter"] as? Number)?.toInt() ?: 2).coerceIn(0, 15),
            soundPowerUpUnlockAfterSeconds = ((raw["soundPowerUpUnlockAfterSeconds"] as? Number)?.toInt() ?: 0).coerceIn(0, 18000),
            minPlayersPerTeam = ((raw["minPlayersPerTeam"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
            hunterSeparationEnabled = (raw["hunterSeparationEnabled"] as? Boolean) ?: true,
            maxHunterSeparationMeters = ((raw["maxHunterSeparationMeters"] as? Number)?.toDouble() ?: 50.0).coerceIn(10.0, 500.0),
            briefingEnabled = (raw["briefingEnabled"] as? Boolean) ?: true
        )
    }

    private fun parseRoomMeta(code: String, doc: DocumentSnapshot): CloudRoomMeta? {
        val data = doc.data ?: return null
        val hostUid = data["hostUid"] as? String ?: return null
        val members = (data["memberUids"] as? List<*>)?.filterIsInstance<String>().orEmpty()
        val phase = GamePhase.entries.firstOrNull { it.name == data["phase"] } ?: GamePhase.LOBBY
        val winner = WinnerTeam.entries.firstOrNull { it.name == data["winner"] } ?: WinnerTeam.NONE
        val updatedMs = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: System.currentTimeMillis()
        val snapshot = MatchSnapshot(
            roomCode = code,
            hostIp = "NUBE",
            hostPort = 0,
            phase = phase,
            area = mapToArea(data["area"] as? Map<*, *>),
            rules = mapToRules(data["rules"] as? Map<*, *>),
            players = emptyList(),
            phaseRemainingSeconds = ((data["phaseRemainingSeconds"] as? Number)?.toInt() ?: 300),
            seekingElapsedSeconds = ((data["seekingElapsedSeconds"] as? Number)?.toInt() ?: 0),
            revealActive = (data["revealActive"] as? Boolean) ?: false,
            revealRemainingSeconds = ((data["revealRemainingSeconds"] as? Number)?.toInt() ?: 0),
            nextRevealInSeconds = ((data["nextRevealInSeconds"] as? Number)?.toInt() ?: 0),
            shrinkProgress = ((data["shrinkProgress"] as? Number)?.toDouble() ?: 0.0).coerceIn(0.0, 1.0),
            isPaused = (data["paused"] as? Boolean) ?: false,
            winner = winner,
            lastAlarmId = (data["lastAlarmId"] as? Number)?.toLong() ?: 0L,
            lastAlarmBy = (data["lastAlarmBy"] as? String).orEmpty(),
            lastAlarmAtMs = (data["lastAlarmAtMs"] as? Number)?.toLong() ?: 0L,
            serverTimeMs = updatedMs
        )
        return CloudRoomMeta(
            snapshot = snapshot,
            hostUid = hostUid,
            memberUids = members,
            phaseStartMs = (data["phaseStartMs"] as? Number)?.toLong() ?: 0L,
            pausedAtElapsedMs = (data["pausedAtElapsedMs"] as? Number)?.toLong() ?: 0L
        )
    }

    private fun parsePlayerDoc(doc: DocumentSnapshot): PlayerState? {
        val data = doc.data ?: return null
        val uid = data["userId"] as? String ?: doc.id
        val role = PlayerRole.entries.firstOrNull { it.name == data["role"] } ?: PlayerRole.HIDER
        val updatedMs = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: 0L
        return PlayerState(
            id = uid,
            name = (data["name"] as? String) ?: "Jugador",
            role = role,
            isHost = (data["host"] as? Boolean) ?: false,
            found = (data["found"] as? Boolean) ?: false,
            location = null,
            accuracyMeters = 0f,
            lastUpdatedMs = updatedMs,
            outOfZone = (data["outOfZone"] as? Boolean) ?: false,
            locationHidden = false,
            powerUpUsesLeft = (data["powerUpUsesLeft"] as? Number)?.toInt() ?: 2,
            separatedFromHunters = (data["separatedFromHunters"] as? Boolean) ?: false,
            maxHunterDistanceMeters = (data["maxHunterDistanceMeters"] as? Number)?.toDouble() ?: 0.0
        )
    }

    private fun parsePositionDoc(doc: DocumentSnapshot): CloudPosition? {
        val data = doc.data ?: return null
        val uid = data["userId"] as? String ?: doc.id
        val role = PlayerRole.entries.firstOrNull { it.name == data["role"] } ?: PlayerRole.HIDER
        val lat = (data["lat"] as? Number)?.toDouble() ?: return null
        val lng = (data["lng"] as? Number)?.toDouble() ?: return null
        val updatedMs = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: System.currentTimeMillis()
        return CloudPosition(
            userId = uid,
            role = role,
            found = (data["found"] as? Boolean) ?: false,
            location = GeoPoint(lat, lng),
            accuracyMeters = ((data["accuracyMeters"] as? Number)?.toDouble() ?: 0.0).toFloat(),
            updatedAtMs = updatedMs
        )
    }

    private fun parseMessageDoc(doc: DocumentSnapshot): ChatMessage? {
        val data = doc.data ?: return null
        val channel = ChatChannel.entries.firstOrNull { it.name == data["channel"] } ?: ChatChannel.GENERAL
        val team = PlayerRole.entries.firstOrNull { it.name == data["team"] }
        val type = ChatMessageType.entries.firstOrNull { it.name == data["type"] } ?: ChatMessageType.TEXT
        val senderRole = PlayerRole.entries.firstOrNull { it.name == data["senderRole"] } ?: PlayerRole.HIDER
        val ts = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: System.currentTimeMillis()
        return ChatMessage(
            id = doc.id,
            seq = ts,
            channel = channel,
            team = team,
            type = type,
            senderId = (data["senderUid"] as? String).orEmpty(),
            senderName = (data["senderName"] as? String) ?: "Jugador",
            senderRole = senderRole,
            text = (data["text"] as? String).orEmpty(),
            audioDurationMs = (data["audioDurationMs"] as? Number)?.toInt() ?: 0,
            audioMimeType = (data["audioMimeType"] as? String) ?: "audio/mp4",
            timestampMs = ts
        )
    }
}
