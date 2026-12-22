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
import com.example.model.CompassReply
import com.example.model.DecoyBurst
import com.example.model.GamePhase
import com.example.model.GeoPoint
import com.example.model.MapCoin
import com.example.model.MatchRules
import com.example.model.MatchSnapshot
import com.example.model.PlayerRole
import com.example.model.PlayerState
import com.example.model.ShopItemType
import com.example.model.ShrinkDirection
import com.example.model.ShrinkMode
import com.example.model.WinnerTeam
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

sealed class CloudRoomEvent {
    data class Updated(val meta: CloudRoomMeta) : CloudRoomEvent()
    data object Deleted : CloudRoomEvent()
    data class TransientError(val error: Throwable) : CloudRoomEvent()
}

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
    val inStealthZone: Boolean = false,
    val location: GeoPoint,
    val accuracyMeters: Float,
    val updatedAtMs: Long
)

data class WalkieFloorLock(
    val channel: ChatChannel,
    val speakerUid: String,
    val speakerName: String,
    val speakerRole: PlayerRole,
    val updatedAtMs: Long
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        speakerUid.isBlank() || (nowMs - updatedAtMs) > WALKIE_LEASE_CLIENT_MS

    companion object {
        const val WALKIE_LEASE_CLIENT_MS = 12_500L
    }
}

class CloudMatchRepository(context: Context) {
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(
        context.getString(R.string.firestore_database_id)
    )

    private val roomsCol get() = db.collection("rooms")
    private val usersCol get() = db.collection("users")

    fun currentUserId(): String? = Firebase.auth.currentUser?.uid

    fun requireUserId(): String = Firebase.auth.currentUser?.uid
        ?: throw IllegalStateException("Debes iniciar sesión con Google primero.")

    private suspend fun <T> withTransientRetry(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFirestoreError(e)) throw e
            delay(450L)
            block()
        }
    }

    suspend fun upsertUserProfile(displayName: String): Result<Unit> {
        val uid = currentUserId() ?: return Result.failure(IllegalStateException("Sin sesión"))
        val safeName = displayName.trim().ifBlank { "Jugador" }.take(40)
        val path = "users/$uid"
        return try {
            withTransientRetry {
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
            val existing = withTransientRetry { roomRef.get(Source.SERVER).await() }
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
                "lastShopEventLabel" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            // Must write parent room doc FIRST so subcollection security rule sees hostUid & memberUids
            withTransientRetry { roomRef.set(roomData).await() }

            val batch = db.batch()
            val playerData = mapOf(
                "userId" to uid,
                "name" to hostName.trim().ifBlank { "Admin" }.take(32),
                "role" to hostRole.name,
                "host" to true,
                "found" to false,
                "outOfZone" to false,
                "powerUpUsesLeft" to rules.soundPowerUpUsesPerHunter.coerceIn(0, 15),
                "compassUsesLeft" to rules.compassPowerUpUsesPerHunter.coerceIn(0, 15),
                "multiCloneUsesLeft" to rules.multiCloneUsesPerHider.coerceIn(0, 5),
                "multiCloneArmed" to false,
                "inStealthZone" to false,
                "coins" to 0,
                "separatedFromHunters" to false,
                "maxHunterDistanceMeters" to 0.0,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            batch.set(roomRef.collection("players").document(uid), playerData)

            if (initialFix != null) {
                batch.set(
                    roomRef.collection("positions").document(uid),
                    mapOf(
                        "userId" to uid,
                        "role" to hostRole.name,
                        "found" to false,
                        "inStealthZone" to false,
                        "lat" to initialFix.lat.coerceIn(-90.0, 90.0),
                        "lng" to initialFix.lng.coerceIn(-180.0, 180.0),
                        "accuracyMeters" to initialAccuracy.toDouble().coerceIn(0.0, 5000.0),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                )
            }
            withTransientRetry { batch.commit().await() }

            val hostPlayer = PlayerState(
                id = uid,
                name = hostName.trim().ifBlank { "Admin" }.take(32),
                role = hostRole,
                isHost = true,
                location = initialFix,
                accuracyMeters = initialAccuracy,
                powerUpUsesLeft = rules.soundPowerUpUsesPerHunter,
                compassUsesLeft = rules.compassPowerUpUsesPerHunter,
                multiCloneUsesLeft = rules.multiCloneUsesPerHider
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
            val snap = withTransientRetry { roomRef.get(Source.SERVER).await() }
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
                withTransientRetry {
                    roomRef.update(
                        mapOf(
                            "memberUids" to FieldValue.arrayUnion(uid),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }

            val playerRef = roomRef.collection("players").document(uid)
            val playerSnap = withTransientRetry { playerRef.get(Source.SERVER).await() }
            val cleanName = playerName.trim().ifBlank { "Jugador" }.take(32)
            val isHost = meta.hostUid == uid

            val effectiveRole = if (playerSnap.exists() && meta.snapshot.phase != GamePhase.LOBBY) {
                PlayerRole.entries.firstOrNull { it.name == playerSnap.getString("role") } ?: desiredRole
            } else desiredRole
            val effectiveFound = playerSnap.getBoolean("found") ?: false
            val effectivePowerUps = (playerSnap.get("powerUpUsesLeft") as? Number)?.toInt()
                ?: meta.snapshot.rules.soundPowerUpUsesPerHunter
            val effectiveCompassUses = (playerSnap.get("compassUsesLeft") as? Number)?.toInt()
                ?: meta.snapshot.rules.compassPowerUpUsesPerHunter
            val effectiveMultiCloneUses = (playerSnap.get("multiCloneUsesLeft") as? Number)?.toInt()
                ?: meta.snapshot.rules.multiCloneUsesPerHider

            val batch = db.batch()
            if (!playerSnap.exists()) {
                batch.set(
                    playerRef,
                    mapOf(
                        "userId" to uid,
                        "name" to cleanName,
                        "role" to effectiveRole.name,
                        "host" to isHost,
                        "found" to false,
                        "outOfZone" to false,
                        "powerUpUsesLeft" to meta.snapshot.rules.soundPowerUpUsesPerHunter.coerceIn(0, 15),
                        "compassUsesLeft" to meta.snapshot.rules.compassPowerUpUsesPerHunter.coerceIn(0, 15),
                        "multiCloneUsesLeft" to meta.snapshot.rules.multiCloneUsesPerHider.coerceIn(0, 5),
                        "multiCloneArmed" to false,
                        "inStealthZone" to false,
                        "coins" to 0,
                        "separatedFromHunters" to false,
                        "maxHunterDistanceMeters" to 0.0,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else if (meta.snapshot.phase == GamePhase.LOBBY) {
                batch.update(
                    playerRef,
                    mapOf(
                        "name" to cleanName,
                        "role" to effectiveRole.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (initialFix != null) {
                batch.set(
                    roomRef.collection("positions").document(uid),
                    mapOf(
                        "userId" to uid,
                        "role" to effectiveRole.name,
                        "found" to effectiveFound,
                        "inStealthZone" to false,
                        "lat" to initialFix.lat.coerceIn(-90.0, 90.0),
                        "lng" to initialFix.lng.coerceIn(-180.0, 180.0),
                        "accuracyMeters" to initialAccuracy.toDouble().coerceIn(0.0, 5000.0),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                )
            }
            if (!playerSnap.exists() || meta.snapshot.phase == GamePhase.LOBBY || initialFix != null) {
                withTransientRetry { batch.commit().await() }
            }

            val joinedPlayer = PlayerState(
                id = uid,
                name = cleanName,
                role = effectiveRole,
                isHost = isHost,
                found = effectiveFound,
                location = initialFix,
                accuracyMeters = initialAccuracy,
                powerUpUsesLeft = effectivePowerUps,
                compassUsesLeft = effectiveCompassUses,
                multiCloneUsesLeft = effectiveMultiCloneUses
            )
            val updatedMembers = if (!alreadyMember) meta.memberUids + uid else meta.memberUids
            val updatedMeta = meta.copy(
                memberUids = updatedMembers,
                snapshot = meta.snapshot.copy(players = listOf(joinedPlayer))
            )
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
                runCatching { clearAllVoiceBursts(roomCode) }
                runCatching { clearAllWalkieLocks(roomCode) }
                runCatching { clearCompassAndDecoys(roomCode) }
                runCatching { clearAllCoins(roomCode) }
                runCatching { roomRef.collection("players").document(uid).delete().await() }
                runCatching { roomRef.collection("positions").document(uid).delete().await() }
                runCatching { roomRef.delete().await() }
            } else {
                runCatching { roomRef.collection("players").document(uid).delete().await() }
                runCatching { roomRef.collection("positions").document(uid).delete().await() }
                try {
                    roomRef.update(
                        mapOf(
                            "memberUids" to FieldValue.arrayRemove(uid),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } catch (e: Exception) {
                    if (!isNotFoundError(e) && !isPermissionDeniedError(e)) throw e
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path, expectedTransition = true)
            Result.failure(e)
        }
    }

    /**
     * Atomically transitions the room to HIDING (startMatch) or LOBBY (rematch/restartLobby),
     * resets every player doc, clears found=false on existing positions docs in one batch,
     * and best-effort prunes old walkie-talkie voice bursts.
     */
    suspend fun resetMatchAtomic(
        roomCode: String,
        roomFields: Map<String, Any>,
        playerIds: List<String>,
        powerUpUsesPerHunter: Int,
        compassUsesPerHunter: Int = 2,
        multiCloneUsesPerHider: Int = 1
    ): Result<Unit> {
        val path = "rooms/$roomCode"
        val cleanRoom = roomFields.toMutableMap().apply {
            put("updatedAt", FieldValue.serverTimestamp())
        }
        val cleanUses = powerUpUsesPerHunter.coerceIn(0, 15)
        val cleanCompassUses = compassUsesPerHunter.coerceIn(0, 15)
        val cleanMultiCloneUses = multiCloneUsesPerHider.coerceIn(0, 5)
        return try {
            val roomRef = roomsCol.document(roomCode)
            val positionsSnap = runCatching { roomRef.collection("positions").get(Source.SERVER).await() }.getOrNull()
            val playersSnap = runCatching { roomRef.collection("players").get(Source.SERVER).await() }.getOrNull()

            val batch = db.batch()
            batch.update(roomRef, cleanRoom)

            val allPlayerIds = (playerIds + playersSnap?.documents?.map { it.id }.orEmpty()).distinct()
            val playerReset = mapOf(
                "found" to false,
                "outOfZone" to false,
                "separatedFromHunters" to false,
                "maxHunterDistanceMeters" to 0.0,
                "powerUpUsesLeft" to cleanUses,
                "compassUsesLeft" to cleanCompassUses,
                "multiCloneUsesLeft" to cleanMultiCloneUses,
                "multiCloneArmed" to false,
                "inStealthZone" to false,
                "coins" to 0,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val existingPlayerIds = playersSnap?.documents?.map { it.id }?.toSet()
            allPlayerIds.forEach { pid ->
                if (existingPlayerIds == null || pid in existingPlayerIds) {
                    batch.update(roomRef.collection("players").document(pid), playerReset)
                }
            }

            positionsSnap?.documents?.forEach { posDoc ->
                if (posDoc.getBoolean("found") == true || posDoc.getBoolean("inStealthZone") == true) {
                    batch.update(
                        posDoc.reference,
                        mapOf(
                            "found" to false,
                            "inStealthZone" to false,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }

            withTransientRetry { batch.commit().await() }
            runCatching { clearCompassAndDecoys(roomCode) }
            runCatching { clearAllCoins(roomCode) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun pruneOldVoiceBursts(roomCode: String, maxAgeMs: Long = 60_000L) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        runCatching {
            val snap = roomsCol.document(roomCode).collection("voiceBursts").get().await()
            val stale = snap.documents.filter { doc ->
                val ts = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?.toDate()?.time ?: 0L
                ts in 1..cutoff
            }
            if (stale.isNotEmpty()) {
                val batch = db.batch()
                stale.take(100).forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }
    }

    suspend fun clearAllVoiceBursts(roomCode: String) {
        runCatching {
            val snap = roomsCol.document(roomCode).collection("voiceBursts").get().await()
            if (snap.isEmpty) return@runCatching
            snap.documents.chunked(100).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }
    }

    fun observeRoomEvents(roomCode: String): Flow<CloudRoomEvent> {
        val path = "rooms/$roomCode"
        return roomsCol.document(roomCode)
            .snapshots()
            .map { snap ->
                if (snap.exists()) {
                    val meta = parseRoomMeta(roomCode, snap)
                    if (meta != null) CloudRoomEvent.Updated(meta) else CloudRoomEvent.Deleted
                } else {
                    CloudRoomEvent.Deleted
                }
            }
            .catch { e ->
                if (isPermissionDeniedError(e) || isNotFoundError(e)) {
                    handleFirestoreError(e, OperationType.GET, path, expectedTransition = true)
                    emit(CloudRoomEvent.Deleted)
                } else {
                    handleFirestoreError(e, OperationType.GET, path)
                    emit(CloudRoomEvent.TransientError(e))
                }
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
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .catch { e ->
                handleFirestoreError(e, OperationType.LIST, path, expectedTransition = true)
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
        stealthFilterActive: Boolean = false,
        onUpdate: (Map<String, CloudPosition>) -> Unit
    ): List<ListenerRegistration> {
        val col = roomsCol.document(roomCode).collection("positions")
        val merged = mutableMapOf<String, CloudPosition>()
        val registrations = mutableListOf<ListenerRegistration>()

        fun emitAll() {
            onUpdate(merged.toMap())
        }

        if (fullVisibility && !(stealthFilterActive && myRole == PlayerRole.HUNTER)) {
            registrations += col.addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions", expectedTransition = true)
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
                    handleFirestoreError(err, OperationType.GET, "rooms/$roomCode/positions/$myUid", expectedTransition = true)
                    return@addSnapshotListener
                }
                val item = doc?.takeIf { it.exists() }?.let { parsePositionDoc(it) }
                rebuild("self", listOfNotNull(item))
            }
            // 2. Always watch hunters (public to room members)
            registrations += col.whereEqualTo("role", PlayerRole.HUNTER.name)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions?role=HUNTER", expectedTransition = true)
                        return@addSnapshotListener
                    }
                    rebuild("hunters", snap?.documents?.mapNotNull { parsePositionDoc(it) }.orEmpty())
                }
            // 3. Always watch found players (so everyone can see who is heading to meeting zone)
            registrations += col.whereEqualTo("found", true)
                .addSnapshotListener { snap, err ->
                    if (err != null) {
                        handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions?found=true", expectedTransition = true)
                        return@addSnapshotListener
                    }
                    rebuild("found", snap?.documents?.mapNotNull { parsePositionDoc(it) }.orEmpty())
                }
            // 4. Hiders can always see fellow hiders
            if (myRole == PlayerRole.HIDER) {
                registrations += col.whereEqualTo("role", PlayerRole.HIDER.name)
                    .addSnapshotListener { snap, err ->
                        if (err != null) {
                            handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions?role=HIDER", expectedTransition = true)
                            return@addSnapshotListener
                        }
                        rebuild("hiders", snap?.documents?.mapNotNull { parsePositionDoc(it) }.orEmpty())
                    }
            } else if (fullVisibility && stealthFilterActive) {
                // During stealth-active radar, hunters only query positions NOT shielded inside the stealth circle
                registrations += col.whereEqualTo("inStealthZone", false)
                    .addSnapshotListener { snap, err ->
                        if (err != null) {
                            handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/positions?inStealthZone=false", expectedTransition = true)
                            return@addSnapshotListener
                        }
                        rebuild("revealed_non_stealth", snap?.documents?.mapNotNull { parsePositionDoc(it) }.orEmpty())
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
                    .takeLast(120)
            }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .catch { e ->
                handleFirestoreError(e, OperationType.LIST, "rooms/$roomCode/messages", expectedTransition = true)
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
                handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/voiceBursts", expectedTransition = true)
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
        accuracyMeters: Float,
        inStealthZone: Boolean = false
    ): Result<Unit> {
        val path = "rooms/$roomCode/positions/$playerUid"
        return try {
            withTransientRetry {
                roomsCol.document(roomCode).collection("positions").document(playerUid)
                    .set(
                        mapOf(
                            "userId" to playerUid,
                            "role" to role.name,
                            "found" to found,
                            "inStealthZone" to inStealthZone,
                            "lat" to point.lat.coerceIn(-90.0, 90.0),
                            "lng" to point.lng.coerceIn(-180.0, 180.0),
                            "accuracyMeters" to accuracyMeters.toDouble().coerceIn(0.0, 5000.0),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ),
                        SetOptions.merge()
                    ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, expectedTransition = true)
            Result.failure(e)
        }
    }

    suspend fun updateRoomFields(roomCode: String, fields: Map<String, Any>): Result<Unit> {
        val path = "rooms/$roomCode"
        val clean = fields.toMutableMap().apply {
            put("updatedAt", FieldValue.serverTimestamp())
        }
        return try {
            withTransientRetry { roomsCol.document(roomCode).update(clean).await() }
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
            withTransientRetry {
                roomsCol.document(roomCode).collection("players").document(playerUid).update(clean).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addCompanionPlayer(
        roomCode: String,
        companionUid: String,
        name: String,
        role: PlayerRole,
        rules: MatchRules
    ): Result<Unit> {
        val path = "rooms/$roomCode/players/$companionUid"
        return try {
            val doc = mapOf(
                "userId" to companionUid,
                "name" to name.trim().ifBlank { "Jugador" }.take(32),
                "role" to role.name,
                "host" to false,
                "found" to false,
                "outOfZone" to false,
                "powerUpUsesLeft" to rules.soundPowerUpUsesPerHunter.coerceIn(0, 15),
                "compassUsesLeft" to rules.compassPowerUpUsesPerHunter.coerceIn(0, 15),
                "multiCloneUsesLeft" to rules.multiCloneUsesPerHider.coerceIn(0, 5),
                "multiCloneArmed" to false,
                "inStealthZone" to false,
                "coins" to 0,
                "separatedFromHunters" to false,
                "maxHunterDistanceMeters" to 0.0,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            withTransientRetry {
                roomsCol.document(roomCode).collection("players").document(companionUid).set(doc).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun removeCompanionPlayer(roomCode: String, companionUid: String): Result<Unit> {
        val path = "rooms/$roomCode/players/$companionUid"
        return try {
            val roomRef = roomsCol.document(roomCode)
            runCatching { roomRef.collection("players").document(companionUid).delete().await() }
            runCatching { roomRef.collection("positions").document(companionUid).delete().await() }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun removePlayerByHost(roomCode: String, playerUid: String): Result<Unit> {
        val path = "rooms/$roomCode/players/$playerUid"
        return try {
            val roomRef = roomsCol.document(roomCode)
            runCatching { roomRef.collection("players").document(playerUid).delete().await() }
            runCatching { roomRef.collection("positions").document(playerUid).delete().await() }
            withTransientRetry {
                roomRef.update(
                    mapOf(
                        "memberUids" to FieldValue.arrayRemove(playerUid),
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

    suspend fun triggerAlarm(roomCode: String, alarmId: Long, triggeredBy: String): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            withTransientRetry {
                roomsCol.document(roomCode).update(
                    mapOf(
                        "lastAlarmId" to alarmId,
                        "lastAlarmBy" to triggeredBy.take(40),
                        "lastAlarmAtMs" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun triggerCompass(
        roomCode: String,
        compassId: Long,
        triggeredBy: String,
        hunterPoint: GeoPoint,
        durationSeconds: Int
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val path = "rooms/$roomCode"
        return try {
            val expiresAt = System.currentTimeMillis() + durationSeconds.coerceIn(10, 60) * 1000L
            withTransientRetry {
                roomsCol.document(roomCode).update(
                    mapOf(
                        "lastCompassId" to compassId,
                        "lastCompassBy" to triggeredBy.take(40),
                        "lastCompassUid" to uid,
                        "lastCompassLat" to hunterPoint.lat.coerceIn(-90.0, 90.0),
                        "lastCompassLng" to hunterPoint.lng.coerceIn(-180.0, 180.0),
                        "lastCompassExpiresAtMs" to expiresAt,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun writeCompassReply(
        roomCode: String,
        requestId: Long,
        bearingDeg: Double,
        distanceMeters: Double
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val replyId = "${requestId}_$uid"
        val path = "rooms/$roomCode/compassReplies/$replyId"
        return try {
            roomsCol.document(roomCode).collection("compassReplies").document(replyId)
                .set(
                    mapOf(
                        "requestId" to requestId,
                        "hiderUid" to uid,
                        "bearingDeg" to ((bearingDeg % 360.0) + 360.0) % 360.0,
                        "distanceMeters" to distanceMeters.coerceIn(0.0, 200000.0),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path, expectedTransition = true)
            Result.failure(e)
        }
    }

    fun listenCompassReplies(
        roomCode: String,
        requestId: Long,
        onReplies: (List<CompassReply>) -> Unit
    ): ListenerRegistration {
        return roomsCol.document(roomCode).collection("compassReplies")
            .whereEqualTo("requestId", requestId)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/compassReplies", expectedTransition = true)
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    val data = doc.data ?: return@mapNotNull null
                    val reqId = (data["requestId"] as? Number)?.toLong() ?: return@mapNotNull null
                    val hiderUid = data["hiderUid"] as? String ?: return@mapNotNull null
                    val bearing = (data["bearingDeg"] as? Number)?.toDouble() ?: return@mapNotNull null
                    val dist = (data["distanceMeters"] as? Number)?.toDouble() ?: return@mapNotNull null
                    CompassReply(reqId, hiderUid, bearing, dist)
                }.orEmpty()
                onReplies(list)
            }
    }

    suspend fun triggerMultiCloneAnnouncement(roomCode: String, cloneId: Long): Result<Unit> {
        val path = "rooms/$roomCode"
        return try {
            withTransientRetry {
                roomsCol.document(roomCode).update(
                    mapOf(
                        "lastMultiCloneId" to cloneId,
                        "lastMultiCloneAtMs" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path, expectedTransition = true)
            Result.failure(e)
        }
    }

    suspend fun writeDecoyBurst(
        roomCode: String,
        ownerName: String,
        armed: Boolean,
        showNow: Boolean,
        activeUntilMs: Long,
        points: List<GeoPoint>
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val path = "rooms/$roomCode/decoyBursts/$uid"
        val cleanPoints = points.take(10).map {
            mapOf("lat" to it.lat.coerceIn(-90.0, 90.0), "lng" to it.lng.coerceIn(-180.0, 180.0))
        }
        if (cleanPoints.isEmpty()) return Result.success(Unit)
        return try {
            roomsCol.document(roomCode).collection("decoyBursts").document(uid)
                .set(
                    mapOf(
                        "ownerUid" to uid,
                        "ownerName" to ownerName.trim().ifBlank { "Escondido" }.take(32),
                        "armed" to armed,
                        "showNow" to showNow,
                        "activeUntilMs" to activeUntilMs.coerceAtLeast(0L),
                        "points" to cleanPoints,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMyDecoyBurst(roomCode: String) {
        val uid = currentUserId() ?: return
        runCatching {
            roomsCol.document(roomCode).collection("decoyBursts").document(uid).delete().await()
        }
    }

    fun listenDecoyBursts(
        roomCode: String,
        myRole: PlayerRole,
        revealActive: Boolean,
        onBursts: (List<DecoyBurst>) -> Unit
    ): List<ListenerRegistration> {
        val col = roomsCol.document(roomCode).collection("decoyBursts")
        val regs = mutableListOf<ListenerRegistration>()
        if (myRole == PlayerRole.HIDER) {
            regs += col.addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/decoyBursts", expectedTransition = true)
                    return@addSnapshotListener
                }
                onBursts(snap?.documents?.mapNotNull { parseDecoyDoc(it) }.orEmpty())
            }
        } else {
            val buckets = mutableMapOf<String, List<DecoyBurst>>()
            fun emitMerged() {
                onBursts(buckets.values.flatten().distinctBy { it.ownerUid })
            }
            regs += col.whereEqualTo("showNow", true).addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/decoyBursts?showNow=true", expectedTransition = true)
                    return@addSnapshotListener
                }
                buckets["now"] = snap?.documents?.mapNotNull { parseDecoyDoc(it) }.orEmpty()
                emitMerged()
            }
            if (revealActive) {
                regs += col.whereEqualTo("armed", true).addSnapshotListener { snap, err ->
                    if (err != null) {
                        handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/decoyBursts?armed=true", expectedTransition = true)
                        return@addSnapshotListener
                    }
                    buckets["armed"] = snap?.documents?.mapNotNull { parseDecoyDoc(it) }.orEmpty()
                    emitMerged()
                }
            }
        }
        return regs
    }

    suspend fun clearCompassAndDecoys(roomCode: String) {
        val roomRef = roomsCol.document(roomCode)
        runCatching {
            val decoys = roomRef.collection("decoyBursts").get().await()
            if (!decoys.isEmpty) {
                val batch = db.batch()
                decoys.documents.take(100).forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }
        runCatching {
            val replies = roomRef.collection("compassReplies").get().await()
            if (!replies.isEmpty) {
                val batch = db.batch()
                replies.documents.take(100).forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }
    }

    // ---- Map Coins & Tactical In-Match Shop (rooms/{roomCode}/coins/{coinId}) ----

    fun listenCoins(
        roomCode: String,
        onCoins: (List<MapCoin>) -> Unit
    ): ListenerRegistration {
        return roomsCol.document(roomCode).collection("coins")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, OperationType.LIST, "rooms/$roomCode/coins", expectedTransition = true)
                    return@addSnapshotListener
                }
                val list = snap?.documents?.mapNotNull { doc ->
                    val data = doc.data ?: return@mapNotNull null
                    val lat = (data["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
                    val lng = (data["lng"] as? Number)?.toDouble() ?: return@mapNotNull null
                    val value = ((data["value"] as? Number)?.toInt() ?: 1).coerceIn(1, 5)
                    val spawnedAtMs = (data["spawnedAtMs"] as? Number)?.toLong() ?: 0L
                    MapCoin(
                        id = doc.id,
                        location = GeoPoint(lat, lng),
                        value = value,
                        spawnedAtMs = spawnedAtMs
                    )
                }.orEmpty().sortedBy { it.spawnedAtMs }
                onCoins(list)
            }
    }

    suspend fun spawnCoin(roomCode: String, coin: MapCoin): Result<Unit> {
        val path = "rooms/$roomCode/coins/${coin.id}"
        return try {
            roomsCol.document(roomCode).collection("coins").document(coin.id)
                .set(
                    mapOf(
                        "lat" to coin.location.lat.coerceIn(-90.0, 90.0),
                        "lng" to coin.location.lng.coerceIn(-180.0, 180.0),
                        "value" to coin.value.coerceIn(1, 5),
                        "spawnedAtMs" to coin.spawnedAtMs.coerceAtLeast(0L),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path, expectedTransition = true)
            Result.failure(e)
        }
    }

    suspend fun deleteCoin(roomCode: String, coinId: String) {
        runCatching {
            roomsCol.document(roomCode).collection("coins").document(coinId).delete().await()
        }
    }

    suspend fun clearAllCoins(roomCode: String) {
        runCatching {
            val snap = roomsCol.document(roomCode).collection("coins").get().await()
            if (snap.isEmpty) return@runCatching
            snap.documents.chunked(100).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }
    }

    suspend fun claimCoinTransaction(
        roomCode: String,
        coinId: String,
        playerUid: String
    ): Result<Int> {
        val roomRef = roomsCol.document(roomCode)
        val coinRef = roomRef.collection("coins").document(coinId)
        val playerRef = roomRef.collection("players").document(playerUid)
        return try {
            val gained = db.runTransaction { tx ->
                val coinSnap = tx.get(coinRef)
                if (!coinSnap.exists()) return@runTransaction 0
                val playerSnap = tx.get(playerRef)
                if (!playerSnap.exists()) return@runTransaction 0
                val value = ((coinSnap.get("value") as? Number)?.toInt() ?: 1).coerceIn(1, 5)
                val currentCoins = ((playerSnap.get("coins") as? Number)?.toInt() ?: 0).coerceIn(0, 99)
                val updatedCoins = (currentCoins + value).coerceAtMost(99)
                tx.delete(coinRef)
                tx.update(
                    playerRef,
                    mapOf(
                        "coins" to updatedCoins,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                value
            }.await()
            Result.success(gained)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "rooms/$roomCode/coins/$coinId", expectedTransition = true)
            Result.failure(e)
        }
    }

    suspend fun purchaseShopEventTransaction(
        roomCode: String,
        playerUid: String,
        playerName: String,
        item: ShopItemType,
        shadowCenter: GeoPoint?,
        shadowRadiusMeters: Double,
        isHider: Boolean
    ): Result<Unit> {
        val roomRef = roomsCol.document(roomCode)
        val playerRef = roomRef.collection("players").document(playerUid)
        val safeName = playerName.trim().ifBlank { "Jugador" }.take(32)
        val nowMs = System.currentTimeMillis()
        val eventId = nowMs
        return try {
            db.runTransaction { tx ->
                val playerSnap = tx.get(playerRef)
                if (!playerSnap.exists()) throw IllegalStateException("Jugador no encontrado.")
                val roomSnap = tx.get(roomRef)
                if (!roomSnap.exists()) throw IllegalStateException("Sala no encontrada.")

                val currentCoins = ((playerSnap.get("coins") as? Number)?.toInt() ?: 0).coerceIn(0, 99)
                if (currentCoins < item.cost) {
                    throw IllegalStateException("Necesitas ${item.cost} monedas (tienes $currentCoins).")
                }
                val playerUpdates = mutableMapOf<String, Any>(
                    "coins" to (currentCoins - item.cost).coerceAtLeast(0),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                val roomUpdates = mutableMapOf<String, Any>(
                    "lastShopEventId" to eventId,
                    "lastShopEventBy" to safeName,
                    "lastShopEventLabel" to item.title.take(48),
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                when (item) {
                    ShopItemType.FLASH_SHRINK -> {
                        val currentBonus = ((roomSnap.get("flashShrinkBonusProgress") as? Number)?.toDouble() ?: 0.0)
                            .coerceIn(0.0, 1.0)
                        roomUpdates["flashShrinkBonusProgress"] = (currentBonus + 0.20).coerceAtMost(1.0)
                        roomUpdates["lastFlashShrinkId"] = eventId
                        roomUpdates["lastFlashShrinkBy"] = safeName
                    }
                    ShopItemType.RADAR_BLACKOUT -> {
                        roomUpdates["radarBlackoutUntilMs"] = nowMs + 45_000L
                        roomUpdates["revealActive"] = false
                        roomUpdates["revealRemainingSeconds"] = 0
                    }
                    ShopItemType.SHADOW_ZONE -> {
                        val center = shadowCenter ?: throw IllegalStateException("No hay zona segura disponible.")
                        roomUpdates["shadowZoneUntilMs"] = nowMs + 35_000L
                        roomUpdates["stealthZonePresent"] = true
                        roomUpdates["stealthZoneLat"] = center.lat.coerceIn(-90.0, 90.0)
                        roomUpdates["stealthZoneLng"] = center.lng.coerceIn(-180.0, 180.0)
                        roomUpdates["stealthZoneRadiusMeters"] = shadowRadiusMeters.coerceIn(18.0, 120.0)
                        roomUpdates["stealthZoneActive"] = true
                    }
                    ShopItemType.RECHARGE_POWERUP -> {
                        if (isHider) {
                            val current = ((playerSnap.get("multiCloneUsesLeft") as? Number)?.toInt() ?: 0).coerceIn(0, 5)
                            playerUpdates["multiCloneUsesLeft"] = (current + 1).coerceAtMost(5)
                        } else {
                            val alarm = ((playerSnap.get("powerUpUsesLeft") as? Number)?.toInt() ?: 0).coerceIn(0, 15)
                            val compass = ((playerSnap.get("compassUsesLeft") as? Number)?.toInt() ?: 0).coerceIn(0, 15)
                            playerUpdates["powerUpUsesLeft"] = (alarm + 1).coerceAtMost(15)
                            playerUpdates["compassUsesLeft"] = (compass + 1).coerceAtMost(15)
                        }
                    }
                }

                tx.update(playerRef, playerUpdates)
                if (item != ShopItemType.RECHARGE_POWERUP) {
                    tx.update(roomRef, roomUpdates)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode")
            Result.failure(e)
        }
    }

    private fun parseDecoyDoc(doc: DocumentSnapshot): DecoyBurst? {
        val data = doc.data ?: return null
        val ownerUid = data["ownerUid"] as? String ?: doc.id
        val ptsRaw = data["points"] as? List<*> ?: return null
        val pts = ptsRaw.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val lat = (m["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
            val lng = (m["lng"] as? Number)?.toDouble() ?: return@mapNotNull null
            GeoPoint(lat, lng)
        }
        if (pts.isEmpty()) return null
        return DecoyBurst(
            ownerUid = ownerUid,
            ownerName = (data["ownerName"] as? String).orEmpty().ifBlank { "Escondido" },
            armed = (data["armed"] as? Boolean) ?: false,
            showNow = (data["showNow"] as? Boolean) ?: false,
            activeUntilMs = (data["activeUntilMs"] as? Number)?.toLong() ?: 0L,
            points = pts
        )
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

    // ---- One-at-a-time Walkie-Talkie Floor Control (rooms/{roomCode}/walkieState/{lockId}) ----

    private fun walkieLockId(channel: ChatChannel, teamRole: PlayerRole?): String? =
        if (channel == ChatChannel.GENERAL) "GENERAL"
        else teamRole?.let { "TEAM_${it.name}" }

    suspend fun acquireWalkieLock(
        roomCode: String,
        channel: ChatChannel,
        myRole: PlayerRole,
        myName: String
    ): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val lockId = walkieLockId(channel, myRole)
            ?: return Result.failure(IllegalArgumentException("Canal de equipo inválido"))
        val safeName = myName.trim().ifBlank { "Jugador" }.take(32)
        val path = "rooms/$roomCode/walkieState/$lockId"
        val docRef = roomsCol.document(roomCode).collection("walkieState").document(lockId)

        return try {
            db.runTransaction { tx ->
                val snap = tx.get(docRef)
                val now = System.currentTimeMillis()
                val payload = buildMap<String, Any> {
                    put("channel", channel.name)
                    if (channel == ChatChannel.TEAM) put("team", myRole.name)
                    put("speakerUid", uid)
                    put("speakerName", safeName)
                    put("speakerRole", myRole.name)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                if (!snap.exists()) {
                    tx.set(docRef, payload)
                } else {
                    val holderUid = snap.getString("speakerUid").orEmpty()
                    val holderName = snap.getString("speakerName").orEmpty().ifBlank { "otro jugador" }
                    val updatedMs = snap.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        ?.toDate()?.time ?: 0L
                    val expired = updatedMs <= 0L || (now - updatedMs) > WalkieFloorLock.WALKIE_LEASE_CLIENT_MS
                    if (holderUid.isNotBlank() && holderUid != uid && !expired) {
                        throw IllegalStateException("Canal ocupado por $holderName")
                    }
                    tx.update(docRef, payload)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            val expectedBusy = isPermissionDeniedError(e)
            handleFirestoreError(e, OperationType.WRITE, path, expectedTransition = expectedBusy)
            if (expectedBusy) {
                Result.failure(IllegalStateException("Canal ocupado por otro jugador"))
            } else {
                Result.failure(e)
            }
        }
    }

    suspend fun renewWalkieLock(
        roomCode: String,
        channel: ChatChannel,
        myRole: PlayerRole,
        myName: String
    ) {
        val uid = currentUserId() ?: return
        val lockId = walkieLockId(channel, myRole) ?: return
        val safeName = myName.trim().ifBlank { "Jugador" }.take(32)
        val docRef = roomsCol.document(roomCode).collection("walkieState").document(lockId)
        try {
            docRef.update(
                buildMap<String, Any> {
                    put("channel", channel.name)
                    if (channel == ChatChannel.TEAM) put("team", myRole.name)
                    put("speakerUid", uid)
                    put("speakerName", safeName)
                    put("speakerRole", myRole.name)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode/walkieState/$lockId", expectedTransition = true)
        }
    }

    suspend fun releaseWalkieLock(
        roomCode: String,
        channel: ChatChannel,
        myRole: PlayerRole
    ) {
        val uid = currentUserId() ?: return
        val lockId = walkieLockId(channel, myRole) ?: return
        val docRef = roomsCol.document(roomCode).collection("walkieState").document(lockId)
        try {
            db.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) return@runTransaction
                val holderUid = snap.getString("speakerUid").orEmpty()
                if (holderUid == uid) {
                    tx.update(
                        docRef,
                        mapOf(
                            "speakerUid" to "",
                            "speakerName" to "",
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "rooms/$roomCode/walkieState/$lockId", expectedTransition = true)
        }
    }

    suspend fun clearAllWalkieLocks(roomCode: String) {
        runCatching {
            val snap = roomsCol.document(roomCode).collection("walkieState").get().await()
            if (snap.isEmpty) return@runCatching
            val batch = db.batch()
            snap.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
        }
    }

    fun observeWalkieLock(
        roomCode: String,
        channel: ChatChannel,
        teamRole: PlayerRole?
    ): Flow<WalkieFloorLock?> {
        val lockId = walkieLockId(channel, teamRole) ?: return flowOf(null)
        val path = "rooms/$roomCode/walkieState/$lockId"
        return roomsCol.document(roomCode)
            .collection("walkieState")
            .document(lockId)
            .snapshots()
            .map { doc ->
                if (!doc.exists()) null
                else {
                    val uid = doc.getString("speakerUid").orEmpty()
                    if (uid.isBlank()) null
                    else {
                        val roleStr = doc.getString("speakerRole") ?: PlayerRole.HIDER.name
                        val role = PlayerRole.entries.firstOrNull { it.name == roleStr } ?: PlayerRole.HIDER
                        val ts = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            ?.toDate()?.time ?: System.currentTimeMillis()
                        WalkieFloorLock(
                            channel = channel,
                            speakerUid = uid,
                            speakerName = doc.getString("speakerName").orEmpty().ifBlank { "Jugador" },
                            speakerRole = role,
                            updatedAtMs = ts
                        )
                    }
                }
            }
            .distinctUntilChanged()
            .catch { e ->
                handleFirestoreError(e, OperationType.GET, path, expectedTransition = true)
                emit(null)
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
        put("shrinkDirection", area.shrinkDirection.name)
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
        val direction = ShrinkDirection.entries.firstOrNull { it.name == raw["shrinkDirection"] } ?: ShrinkDirection.RANDOM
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
            shrinkDirection = direction,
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
        "briefingEnabled" to rules.briefingEnabled,
        "compassPowerUpEnabled" to rules.compassPowerUpEnabled,
        "compassPowerUpUsesPerHunter" to rules.compassPowerUpUsesPerHunter.coerceIn(0, 15),
        "compassDurationSeconds" to rules.compassDurationSeconds.coerceIn(10, 60),
        "multiCloneEnabled" to rules.multiCloneEnabled,
        "multiCloneUsesPerHider" to rules.multiCloneUsesPerHider.coerceIn(0, 5),
        "multiCloneUnlockAfterSeconds" to rules.multiCloneUnlockAfterSeconds.coerceIn(0, 18000),
        "coinsShopEnabled" to rules.coinsShopEnabled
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
            briefingEnabled = (raw["briefingEnabled"] as? Boolean) ?: true,
            compassPowerUpEnabled = (raw["compassPowerUpEnabled"] as? Boolean) ?: true,
            compassPowerUpUsesPerHunter = ((raw["compassPowerUpUsesPerHunter"] as? Number)?.toInt() ?: 2).coerceIn(0, 15),
            compassDurationSeconds = ((raw["compassDurationSeconds"] as? Number)?.toInt() ?: 20).coerceIn(10, 60),
            multiCloneEnabled = (raw["multiCloneEnabled"] as? Boolean) ?: true,
            multiCloneUsesPerHider = ((raw["multiCloneUsesPerHider"] as? Number)?.toInt() ?: 1).coerceIn(0, 5),
            multiCloneUnlockAfterSeconds = ((raw["multiCloneUnlockAfterSeconds"] as? Number)?.toInt() ?: 0).coerceIn(0, 18000),
            coinsShopEnabled = (raw["coinsShopEnabled"] as? Boolean) ?: true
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
        val stealthPresent = (data["stealthZonePresent"] as? Boolean) ?: false
        val stealthLat = (data["stealthZoneLat"] as? Number)?.toDouble() ?: 0.0
        val stealthLng = (data["stealthZoneLng"] as? Number)?.toDouble() ?: 0.0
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
            lastCompassId = (data["lastCompassId"] as? Number)?.toLong() ?: 0L,
            lastCompassBy = (data["lastCompassBy"] as? String).orEmpty(),
            lastCompassUid = (data["lastCompassUid"] as? String).orEmpty(),
            lastCompassLat = (data["lastCompassLat"] as? Number)?.toDouble() ?: 0.0,
            lastCompassLng = (data["lastCompassLng"] as? Number)?.toDouble() ?: 0.0,
            lastCompassExpiresAtMs = (data["lastCompassExpiresAtMs"] as? Number)?.toLong() ?: 0L,
            stealthZonePresent = stealthPresent,
            stealthZoneCenter = if (stealthPresent) GeoPoint(stealthLat, stealthLng) else null,
            stealthZoneRadiusMeters = ((data["stealthZoneRadiusMeters"] as? Number)?.toDouble() ?: 35.0).coerceIn(10.0, 200.0),
            stealthZoneRevealCycle = (data["stealthZoneRevealCycle"] as? Number)?.toInt() ?: -1,
            stealthZoneActive = (data["stealthZoneActive"] as? Boolean) ?: false,
            lastMultiCloneId = (data["lastMultiCloneId"] as? Number)?.toLong() ?: 0L,
            lastMultiCloneAtMs = (data["lastMultiCloneAtMs"] as? Number)?.toLong() ?: 0L,
            invertedShrinkActive = (data["invertedShrinkActive"] as? Boolean) ?: false,
            flashShrinkEnabled = (data["flashShrinkEnabled"] as? Boolean) ?: false,
            flashShrinkTriggerAtSec = (data["flashShrinkTriggerAtSec"] as? Number)?.toInt() ?: -1,
            flashShrinkBonusProgress = ((data["flashShrinkBonusProgress"] as? Number)?.toDouble() ?: 0.0).coerceIn(0.0, 1.0),
            lastFlashShrinkId = (data["lastFlashShrinkId"] as? Number)?.toLong() ?: 0L,
            lastFlashShrinkBy = (data["lastFlashShrinkBy"] as? String).orEmpty(),
            radarBlackoutUntilMs = (data["radarBlackoutUntilMs"] as? Number)?.toLong() ?: 0L,
            shadowZoneUntilMs = (data["shadowZoneUntilMs"] as? Number)?.toLong() ?: 0L,
            lastShopEventId = (data["lastShopEventId"] as? Number)?.toLong() ?: 0L,
            lastShopEventBy = (data["lastShopEventBy"] as? String).orEmpty(),
            lastShopEventLabel = (data["lastShopEventLabel"] as? String).orEmpty(),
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
            compassUsesLeft = (data["compassUsesLeft"] as? Number)?.toInt() ?: 2,
            multiCloneUsesLeft = (data["multiCloneUsesLeft"] as? Number)?.toInt() ?: 1,
            multiCloneArmed = (data["multiCloneArmed"] as? Boolean) ?: false,
            inStealthZone = (data["inStealthZone"] as? Boolean) ?: false,
            coins = ((data["coins"] as? Number)?.toInt() ?: 0).coerceIn(0, 99),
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
            inStealthZone = (data["inStealthZone"] as? Boolean) ?: false,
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
