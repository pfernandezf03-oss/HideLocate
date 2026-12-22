package com.example.model

import org.json.JSONArray
import org.json.JSONObject

enum class AreaType(val label: String, val subtitle: String) {
    CITY(
        label = "Pueblo / Ciudad",
        subtitle = "Zona abierta urbana sin cierre automático"
    ),
    CIRCLE(
        label = "Área circular",
        subtitle = "Círculo que se encoge progresivamente"
    ),
    CUSTOM(
        label = "Personalizada",
        subtitle = "Polígono libre con cierre opcional"
    )
}

enum class PlayerRole(val label: String) {
    HIDER("Escondido"),
    HUNTER("Cazador")
}

enum class GamePhase(val label: String) {
    LOBBY("En espera"),
    HIDING("Escondiéndose"),
    SEEKING("Búsqueda"),
    FINISHED("Finalizada")
}

enum class WinnerTeam(val label: String) {
    NONE(""),
    HIDERS("¡Ganan los escondidos!"),
    HUNTERS("¡Ganan los cazadores!")
}

enum class ShrinkMode(val label: String) {
    CONTINUOUS("Continuo"),
    STEPPED("Cada 5 min")
}

enum class ShrinkDirection(val label: String) {
    NORMAL("Normal"),
    INVERTED("Invertido"),
    RANDOM("Aleatorio (1/5)")
}

enum class ShopItemType(
    val id: String,
    val title: String,
    val description: String,
    val cost: Int,
    val roleFilter: PlayerRole? = null
) {
    FLASH_SHRINK(
        id = "FLASH_SHRINK",
        title = "Cierre Relámpago",
        description = "Adelanta el cierre de zona un 20% al instante",
        cost = 2,
        roleFilter = null
    ),
    RADAR_BLACKOUT(
        id = "RADAR_BLACKOUT",
        title = "Apagón de Radar",
        description = "Bloquea el radar durante 45 segundos",
        cost = 3,
        roleFilter = PlayerRole.HIDER
    ),
    SHADOW_ZONE(
        id = "SHADOW_ZONE",
        title = "Zona de Sombra",
        description = "Activa un Círculo de Sigilo ahora durante 35 s",
        cost = 2,
        roleFilter = PlayerRole.HIDER
    ),
    RECHARGE_POWERUP(
        id = "RECHARGE_POWERUP",
        title = "Recarga táctica",
        description = "Añade +1 uso a tu power-up principal",
        cost = 2,
        roleFilter = null
    )
}

data class GeoPoint(
    val lat: Double,
    val lng: Double
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("lat", lat)
        put("lng", lng)
    }

    companion object {
        fun fromJson(obj: JSONObject?): GeoPoint? {
            if (obj == null) return null
            val lat = obj.optDouble("lat", Double.NaN)
            val lng = obj.optDouble("lng", Double.NaN)
            if (lat.isNaN() || lng.isNaN()) return null
            return GeoPoint(lat, lng)
        }
    }
}

data class AreaConfig(
    val type: AreaType = AreaType.CIRCLE,
    val label: String = "",
    val center: GeoPoint = GeoPoint(40.4168, -3.7038),
    val initialRadiusMeters: Double = 350.0,
    val finalRadiusMeters: Double = 60.0,
    val polygon: List<GeoPoint> = emptyList(),
    val shrinkEnabled: Boolean = true,
    val shrinkMode: ShrinkMode = ShrinkMode.CONTINUOUS,
    val shrinkDirection: ShrinkDirection = ShrinkDirection.RANDOM,
    /** Percentage of original polygon scale at end (0.15 to 1.0). */
    val customFinalScale: Double = 0.30,
    /** Optional anchor point toward which custom polygon shrinks. If null, uses polygon centroid. */
    val shrinkTarget: GeoPoint? = null,
    val shrinkDurationSeconds: Int = 1800,
    val meetingZoneEnabled: Boolean = false,
    val meetingPoint: GeoPoint? = null,
    val meetingRadiusMeters: Double = 30.0,
    val meetingLabel: String = "Zona de reunión"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type.name)
        put("label", label)
        put("center", center.toJson())
        put("initialRadiusMeters", initialRadiusMeters)
        put("finalRadiusMeters", finalRadiusMeters)
        put("polygon", JSONArray().apply { polygon.forEach { put(it.toJson()) } })
        put("shrinkEnabled", shrinkEnabled)
        put("shrinkMode", shrinkMode.name)
        put("shrinkDirection", shrinkDirection.name)
        put("customFinalScale", customFinalScale)
        if (shrinkTarget != null) put("shrinkTarget", shrinkTarget.toJson())
        put("shrinkDurationSeconds", shrinkDurationSeconds)
        put("meetingZoneEnabled", meetingZoneEnabled)
        if (meetingPoint != null) put("meetingPoint", meetingPoint.toJson())
        put("meetingRadiusMeters", meetingRadiusMeters)
        put("meetingLabel", meetingLabel)
    }

    companion object {
        fun fromJson(obj: JSONObject?): AreaConfig {
            if (obj == null) return AreaConfig()
            val type = AreaType.entries.firstOrNull { it.name == obj.optString("type") } ?: AreaType.CIRCLE
            val mode = ShrinkMode.entries.firstOrNull { it.name == obj.optString("shrinkMode") } ?: ShrinkMode.CONTINUOUS
            val dir = ShrinkDirection.entries.firstOrNull { it.name == obj.optString("shrinkDirection") } ?: ShrinkDirection.RANDOM
            val polyArray = obj.optJSONArray("polygon")
            val poly = mutableListOf<GeoPoint>()
            if (polyArray != null) {
                for (i in 0 until polyArray.length()) {
                    GeoPoint.fromJson(polyArray.optJSONObject(i))?.let { poly.add(it) }
                }
            }
            return AreaConfig(
                type = type,
                label = obj.optString("label", ""),
                center = GeoPoint.fromJson(obj.optJSONObject("center")) ?: GeoPoint(40.4168, -3.7038),
                initialRadiusMeters = obj.optDouble("initialRadiusMeters", 350.0),
                finalRadiusMeters = obj.optDouble("finalRadiusMeters", 60.0),
                polygon = poly,
                shrinkEnabled = obj.optBoolean("shrinkEnabled", type == AreaType.CIRCLE),
                shrinkMode = mode,
                shrinkDirection = dir,
                customFinalScale = obj.optDouble("customFinalScale", 0.30).coerceIn(0.15, 1.0),
                shrinkTarget = GeoPoint.fromJson(obj.optJSONObject("shrinkTarget")),
                shrinkDurationSeconds = obj.optInt("shrinkDurationSeconds", 1800).coerceIn(300, 18000),
                meetingZoneEnabled = obj.optBoolean("meetingZoneEnabled", false),
                meetingPoint = GeoPoint.fromJson(obj.optJSONObject("meetingPoint")),
                meetingRadiusMeters = obj.optDouble("meetingRadiusMeters", 30.0).coerceIn(10.0, 200.0),
                meetingLabel = obj.optString("meetingLabel", "Zona de reunión").ifBlank { "Zona de reunión" }
            )
        }
    }
}

data class MatchRules(
    /** Time for hiders to hide before seeking begins (default 5 min = 300 s). */
    val hideDurationSeconds: Int = 300,
    /** Total seeking duration (default 30 min = 1800 s, max 5 hours = 18000 s). */
    val matchDurationSeconds: Int = 1800,
    /** Interval between scheduled location reveals (default 5 min = 300 s). */
    val revealIntervalSeconds: Int = 300,
    /** How long each location reveal stays active (default 30 s). */
    val revealDurationSeconds: Int = 30,
    /** Optional loud alarm notification power-up. */
    val soundPowerUpEnabled: Boolean = true,
    /** Uses allowed per hunter for the sound alarm power-up (0 to 15). */
    val soundPowerUpUsesPerHunter: Int = 2,
    /** Seconds elapsed in SEEKING before power-ups unlock (0 = immediately). */
    val soundPowerUpUnlockAfterSeconds: Int = 0,
    /** Minimum participants required on EACH team (0 = no minimum). */
    val minPlayersPerTeam: Int = 0,
    /** Enforce max distance tether between hunters. */
    val hunterSeparationEnabled: Boolean = true,
    /** Maximum allowed distance in meters between hunters. */
    val maxHunterSeparationMeters: Double = 50.0,
    /** Show animated rules explanation video with audio before match starts. */
    val briefingEnabled: Boolean = true,
    /** Hunter proximity gyroscope compass power-up (only usable before 2/3 of match). */
    val compassPowerUpEnabled: Boolean = true,
    /** Uses allowed per hunter for the proximity compass power-up (0 to 15). */
    val compassPowerUpUsesPerHunter: Int = 2,
    /** Duration in seconds each compass scan stays active. */
    val compassDurationSeconds: Int = 20,
    /** Hider GPS multi-clone decoy power-up (spawns 10 fake dots in active safe zone). */
    val multiCloneEnabled: Boolean = true,
    /** Uses allowed per hider for GPS multi-clone (recommended 1, range 0 to 5). */
    val multiCloneUsesPerHider: Int = 1,
    /** Seconds elapsed in SEEKING before multi-clone unlocks (0 = immediately). */
    val multiCloneUnlockAfterSeconds: Int = 0,
    /** Enable rare map coins and per-match tactical shop. */
    val coinsShopEnabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("hideDurationSeconds", hideDurationSeconds)
        put("matchDurationSeconds", matchDurationSeconds)
        put("revealIntervalSeconds", revealIntervalSeconds)
        put("revealDurationSeconds", revealDurationSeconds)
        put("soundPowerUpEnabled", soundPowerUpEnabled)
        put("soundPowerUpUsesPerHunter", soundPowerUpUsesPerHunter)
        put("soundPowerUpUnlockAfterSeconds", soundPowerUpUnlockAfterSeconds)
        put("minPlayersPerTeam", minPlayersPerTeam)
        put("hunterSeparationEnabled", hunterSeparationEnabled)
        put("maxHunterSeparationMeters", maxHunterSeparationMeters)
        put("briefingEnabled", briefingEnabled)
        put("compassPowerUpEnabled", compassPowerUpEnabled)
        put("compassPowerUpUsesPerHunter", compassPowerUpUsesPerHunter)
        put("compassDurationSeconds", compassDurationSeconds)
        put("multiCloneEnabled", multiCloneEnabled)
        put("multiCloneUsesPerHider", multiCloneUsesPerHider)
        put("multiCloneUnlockAfterSeconds", multiCloneUnlockAfterSeconds)
        put("coinsShopEnabled", coinsShopEnabled)
    }

    companion object {
        fun fromJson(obj: JSONObject?): MatchRules {
            if (obj == null) return MatchRules()
            return MatchRules(
                hideDurationSeconds = obj.optInt("hideDurationSeconds", 300).coerceIn(30, 3600),
                matchDurationSeconds = obj.optInt("matchDurationSeconds", 1800).coerceIn(180, 18000),
                revealIntervalSeconds = obj.optInt("revealIntervalSeconds", 300).coerceIn(30, 1800),
                revealDurationSeconds = obj.optInt("revealDurationSeconds", 30).coerceIn(5, 180),
                soundPowerUpEnabled = obj.optBoolean("soundPowerUpEnabled", true),
                soundPowerUpUsesPerHunter = obj.optInt("soundPowerUpUsesPerHunter", 2).coerceIn(0, 15),
                soundPowerUpUnlockAfterSeconds = obj.optInt("soundPowerUpUnlockAfterSeconds", 0).coerceIn(0, 18000),
                minPlayersPerTeam = obj.optInt("minPlayersPerTeam", 0).coerceAtLeast(0),
                hunterSeparationEnabled = obj.optBoolean("hunterSeparationEnabled", true),
                maxHunterSeparationMeters = obj.optDouble("maxHunterSeparationMeters", 50.0).coerceIn(10.0, 500.0),
                briefingEnabled = obj.optBoolean("briefingEnabled", true),
                compassPowerUpEnabled = obj.optBoolean("compassPowerUpEnabled", true),
                compassPowerUpUsesPerHunter = obj.optInt("compassPowerUpUsesPerHunter", 2).coerceIn(0, 15),
                compassDurationSeconds = obj.optInt("compassDurationSeconds", 20).coerceIn(10, 60),
                multiCloneEnabled = obj.optBoolean("multiCloneEnabled", true),
                multiCloneUsesPerHider = obj.optInt("multiCloneUsesPerHider", 1).coerceIn(0, 5),
                multiCloneUnlockAfterSeconds = obj.optInt("multiCloneUnlockAfterSeconds", 0).coerceIn(0, 18000),
                coinsShopEnabled = obj.optBoolean("coinsShopEnabled", true)
            )
        }
    }
}

data class PlayerState(
    val id: String,
    val name: String,
    val role: PlayerRole = PlayerRole.HIDER,
    val isHost: Boolean = false,
    val found: Boolean = false,
    val location: GeoPoint? = null,
    val accuracyMeters: Float = 0f,
    val lastUpdatedMs: Long = 0L,
    val outOfZone: Boolean = false,
    val locationHidden: Boolean = false,
    val powerUpUsesLeft: Int = 2,
    val compassUsesLeft: Int = 2,
    val multiCloneUsesLeft: Int = 1,
    val multiCloneArmed: Boolean = false,
    val inStealthZone: Boolean = false,
    val coins: Int = 0,
    val separatedFromHunters: Boolean = false,
    val maxHunterDistanceMeters: Double = 0.0
) {
    fun toJson(redactLocation: Boolean = false): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("role", role.name)
        put("isHost", isHost)
        put("found", found)
        put("outOfZone", outOfZone)
        put("accuracyMeters", accuracyMeters.toDouble())
        put("lastUpdatedMs", lastUpdatedMs)
        put("locationHidden", redactLocation)
        put("powerUpUsesLeft", powerUpUsesLeft)
        put("compassUsesLeft", compassUsesLeft)
        put("multiCloneUsesLeft", multiCloneUsesLeft)
        put("multiCloneArmed", multiCloneArmed)
        put("inStealthZone", inStealthZone)
        put("coins", coins)
        put("separatedFromHunters", separatedFromHunters)
        put("maxHunterDistanceMeters", maxHunterDistanceMeters)
        if (!redactLocation && location != null) {
            put("location", location.toJson())
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): PlayerState {
            val role = PlayerRole.entries.firstOrNull { it.name == obj.optString("role") } ?: PlayerRole.HIDER
            return PlayerState(
                id = obj.optString("id"),
                name = obj.optString("name", "Jugador"),
                role = role,
                isHost = obj.optBoolean("isHost", false),
                found = obj.optBoolean("found", false),
                location = GeoPoint.fromJson(obj.optJSONObject("location")),
                accuracyMeters = obj.optDouble("accuracyMeters", 0.0).toFloat(),
                lastUpdatedMs = obj.optLong("lastUpdatedMs", 0L),
                outOfZone = obj.optBoolean("outOfZone", false),
                locationHidden = obj.optBoolean("locationHidden", false),
                powerUpUsesLeft = obj.optInt("powerUpUsesLeft", 2),
                compassUsesLeft = obj.optInt("compassUsesLeft", 2),
                multiCloneUsesLeft = obj.optInt("multiCloneUsesLeft", 1),
                multiCloneArmed = obj.optBoolean("multiCloneArmed", false),
                inStealthZone = obj.optBoolean("inStealthZone", false),
                coins = obj.optInt("coins", 0).coerceAtLeast(0),
                separatedFromHunters = obj.optBoolean("separatedFromHunters", false),
                maxHunterDistanceMeters = obj.optDouble("maxHunterDistanceMeters", 0.0)
            )
        }
    }
}

data class DecoyBurst(
    val ownerUid: String,
    val ownerName: String,
    val armed: Boolean,
    val showNow: Boolean,
    val activeUntilMs: Long,
    val points: List<GeoPoint>
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("ownerUid", ownerUid)
        put("ownerName", ownerName)
        put("armed", armed)
        put("showNow", showNow)
        put("activeUntilMs", activeUntilMs)
        put("points", JSONArray().apply { points.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(obj: JSONObject): DecoyBurst {
            val ptsArr = obj.optJSONArray("points")
            val pts = mutableListOf<GeoPoint>()
            if (ptsArr != null) {
                for (i in 0 until ptsArr.length()) {
                    GeoPoint.fromJson(ptsArr.optJSONObject(i))?.let { pts.add(it) }
                }
            }
            return DecoyBurst(
                ownerUid = obj.optString("ownerUid"),
                ownerName = obj.optString("ownerName", "Escondido"),
                armed = obj.optBoolean("armed", false),
                showNow = obj.optBoolean("showNow", false),
                activeUntilMs = obj.optLong("activeUntilMs", 0L),
                points = pts
            )
        }
    }
}

data class CompassReply(
    val requestId: Long,
    val hiderUid: String,
    val bearingDeg: Double,
    val distanceMeters: Double
)

data class MapCoin(
    val id: String,
    val location: GeoPoint,
    val value: Int = 1,
    val spawnedAtMs: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("location", location.toJson())
        put("value", value)
        put("spawnedAtMs", spawnedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): MapCoin? {
            val loc = GeoPoint.fromJson(obj.optJSONObject("location")) ?: return null
            val id = obj.optString("id").ifBlank { return null }
            return MapCoin(
                id = id,
                location = loc,
                value = obj.optInt("value", 1).coerceIn(1, 5),
                spawnedAtMs = obj.optLong("spawnedAtMs", 0L)
            )
        }
    }
}

data class MatchSnapshot(
    val roomCode: String = "",
    val hostIp: String = "",
    val hostPort: Int = 8765,
    val phase: GamePhase = GamePhase.LOBBY,
    val area: AreaConfig = AreaConfig(),
    val rules: MatchRules = MatchRules(),
    val players: List<PlayerState> = emptyList(),
    val phaseRemainingSeconds: Int = 300,
    val seekingElapsedSeconds: Int = 0,
    val revealActive: Boolean = false,
    val revealRemainingSeconds: Int = 0,
    val nextRevealInSeconds: Int = 0,
    val shrinkProgress: Double = 0.0,
    val isPaused: Boolean = false,
    val winner: WinnerTeam = WinnerTeam.NONE,
    val lastAlarmId: Long = 0L,
    val lastAlarmBy: String = "",
    val lastAlarmAtMs: Long = 0L,
    val lastCompassId: Long = 0L,
    val lastCompassBy: String = "",
    val lastCompassUid: String = "",
    val lastCompassLat: Double = 0.0,
    val lastCompassLng: Double = 0.0,
    val lastCompassExpiresAtMs: Long = 0L,
    val stealthZonePresent: Boolean = false,
    val stealthZoneCenter: GeoPoint? = null,
    val stealthZoneRadiusMeters: Double = 35.0,
    val stealthZoneRevealCycle: Int = -1,
    val stealthZoneActive: Boolean = false,
    val lastMultiCloneId: Long = 0L,
    val lastMultiCloneAtMs: Long = 0L,
    val invertedShrinkActive: Boolean = false,
    val flashShrinkEnabled: Boolean = false,
    val flashShrinkTriggerAtSec: Int = -1,
    val flashShrinkBonusProgress: Double = 0.0,
    val lastFlashShrinkId: Long = 0L,
    val lastFlashShrinkBy: String = "",
    val radarBlackoutUntilMs: Long = 0L,
    val shadowZoneUntilMs: Long = 0L,
    val lastShopEventId: Long = 0L,
    val lastShopEventBy: String = "",
    val lastShopEventLabel: String = "",
    val mapCoins: List<MapCoin> = emptyList(),
    val decoyBursts: List<DecoyBurst> = emptyList(),
    val serverTimeMs: Long = System.currentTimeMillis()
) {
    val activeHidersCount: Int get() = players.count { it.role == PlayerRole.HIDER && !it.found }
    val totalHidersCount: Int get() = players.count { it.role == PlayerRole.HIDER }
    val huntersCount: Int get() = players.count { it.role == PlayerRole.HUNTER }
    val canStartMatch: Boolean
        get() = players.isNotEmpty()
    val isCompassWindowOpen: Boolean
        get() = phase == GamePhase.SEEKING &&
            rules.compassPowerUpEnabled &&
            seekingElapsedSeconds * 3 < rules.matchDurationSeconds * 2
    val isRadarBlackoutActive: Boolean
        get() = radarBlackoutUntilMs > System.currentTimeMillis()
    val isShadowZoneActive: Boolean
        get() = shadowZoneUntilMs > System.currentTimeMillis()
    val effectiveShrinkActive: Boolean
        get() = area.shrinkEnabled && area.type != AreaType.CITY

    fun toJsonForViewer(viewerRole: PlayerRole?, viewerId: String?): JSONObject = JSONObject().apply {
        put("roomCode", roomCode)
        put("hostIp", hostIp)
        put("hostPort", hostPort)
        put("phase", phase.name)
        put("area", area.toJson())
        put("rules", rules.toJson())
        put("phaseRemainingSeconds", phaseRemainingSeconds)
        put("seekingElapsedSeconds", seekingElapsedSeconds)
        put("revealActive", revealActive)
        put("revealRemainingSeconds", revealRemainingSeconds)
        put("nextRevealInSeconds", nextRevealInSeconds)
        put("shrinkProgress", shrinkProgress)
        put("isPaused", isPaused)
        put("winner", winner.name)
        put("lastAlarmId", lastAlarmId)
        put("lastAlarmBy", lastAlarmBy)
        put("lastAlarmAtMs", lastAlarmAtMs)
        put("lastCompassId", lastCompassId)
        put("lastCompassBy", lastCompassBy)
        put("lastCompassUid", lastCompassUid)
        put("lastCompassLat", lastCompassLat)
        put("lastCompassLng", lastCompassLng)
        put("lastCompassExpiresAtMs", lastCompassExpiresAtMs)
        put("stealthZonePresent", stealthZonePresent)
        if (stealthZoneCenter != null) put("stealthZoneCenter", stealthZoneCenter.toJson())
        put("stealthZoneRadiusMeters", stealthZoneRadiusMeters)
        put("stealthZoneRevealCycle", stealthZoneRevealCycle)
        put("stealthZoneActive", stealthZoneActive)
        put("lastMultiCloneId", lastMultiCloneId)
        put("lastMultiCloneAtMs", lastMultiCloneAtMs)
        put("invertedShrinkActive", invertedShrinkActive)
        put("flashShrinkEnabled", flashShrinkEnabled)
        put("flashShrinkTriggerAtSec", flashShrinkTriggerAtSec)
        put("flashShrinkBonusProgress", flashShrinkBonusProgress)
        put("lastFlashShrinkId", lastFlashShrinkId)
        put("lastFlashShrinkBy", lastFlashShrinkBy)
        put("radarBlackoutUntilMs", radarBlackoutUntilMs)
        put("shadowZoneUntilMs", shadowZoneUntilMs)
        put("lastShopEventId", lastShopEventId)
        put("lastShopEventBy", lastShopEventBy)
        put("lastShopEventLabel", lastShopEventLabel)
        put("serverTimeMs", serverTimeMs)
        put("mapCoins", JSONArray().apply { mapCoins.forEach { put(it.toJson()) } })
        put("players", JSONArray().apply {
            players.forEach { player ->
                val isSelf = viewerId != null && player.id == viewerId
                val hiddenByStealth = stealthZoneActive && player.inStealthZone && player.role == PlayerRole.HIDER && !player.found
                val shouldRedact = phase != GamePhase.FINISHED &&
                    phase != GamePhase.LOBBY &&
                    !isSelf &&
                    player.role == PlayerRole.HIDER &&
                    !player.found &&
                    viewerRole == PlayerRole.HUNTER &&
                    (!revealActive || hiddenByStealth)
                put(player.toJson(redactLocation = shouldRedact))
            }
        })
        put("decoyBursts", JSONArray().apply {
            val now = System.currentTimeMillis()
            decoyBursts.forEach { burst ->
                val isOwner = viewerId != null && burst.ownerUid == viewerId
                val activeForHunter = (revealActive && burst.armed) || (burst.showNow && burst.activeUntilMs > now)
                if (viewerRole == PlayerRole.HIDER || isOwner || activeForHunter) {
                    put(burst.toJson())
                }
            }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject): MatchSnapshot {
            val phase = GamePhase.entries.firstOrNull { it.name == obj.optString("phase") } ?: GamePhase.LOBBY
            val winner = WinnerTeam.entries.firstOrNull { it.name == obj.optString("winner") } ?: WinnerTeam.NONE
            val playersJson = obj.optJSONArray("players")
            val players = mutableListOf<PlayerState>()
            if (playersJson != null) {
                for (i in 0 until playersJson.length()) {
                    playersJson.optJSONObject(i)?.let { players.add(PlayerState.fromJson(it)) }
                }
            }
            val decoysJson = obj.optJSONArray("decoyBursts")
            val decoys = mutableListOf<DecoyBurst>()
            if (decoysJson != null) {
                for (i in 0 until decoysJson.length()) {
                    decoysJson.optJSONObject(i)?.let { decoys.add(DecoyBurst.fromJson(it)) }
                }
            }
            val coinsJson = obj.optJSONArray("mapCoins")
            val coins = mutableListOf<MapCoin>()
            if (coinsJson != null) {
                for (i in 0 until coinsJson.length()) {
                    coinsJson.optJSONObject(i)?.let { MapCoin.fromJson(it)?.let { c -> coins.add(c) } }
                }
            }
            return MatchSnapshot(
                roomCode = obj.optString("roomCode"),
                hostIp = obj.optString("hostIp"),
                hostPort = obj.optInt("hostPort", 8765),
                phase = phase,
                area = AreaConfig.fromJson(obj.optJSONObject("area")),
                rules = MatchRules.fromJson(obj.optJSONObject("rules")),
                players = players,
                phaseRemainingSeconds = obj.optInt("phaseRemainingSeconds", 300),
                seekingElapsedSeconds = obj.optInt("seekingElapsedSeconds", 0),
                revealActive = obj.optBoolean("revealActive", false),
                revealRemainingSeconds = obj.optInt("revealRemainingSeconds", 0),
                nextRevealInSeconds = obj.optInt("nextRevealInSeconds", 0),
                shrinkProgress = obj.optDouble("shrinkProgress", 0.0).coerceIn(0.0, 1.0),
                isPaused = obj.optBoolean("isPaused", false),
                winner = winner,
                lastAlarmId = obj.optLong("lastAlarmId", 0L),
                lastAlarmBy = obj.optString("lastAlarmBy", ""),
                lastAlarmAtMs = obj.optLong("lastAlarmAtMs", 0L),
                lastCompassId = obj.optLong("lastCompassId", 0L),
                lastCompassBy = obj.optString("lastCompassBy", ""),
                lastCompassUid = obj.optString("lastCompassUid", ""),
                lastCompassLat = obj.optDouble("lastCompassLat", 0.0),
                lastCompassLng = obj.optDouble("lastCompassLng", 0.0),
                lastCompassExpiresAtMs = obj.optLong("lastCompassExpiresAtMs", 0L),
                stealthZonePresent = obj.optBoolean("stealthZonePresent", false),
                stealthZoneCenter = GeoPoint.fromJson(obj.optJSONObject("stealthZoneCenter")),
                stealthZoneRadiusMeters = obj.optDouble("stealthZoneRadiusMeters", 35.0).coerceIn(15.0, 120.0),
                stealthZoneRevealCycle = obj.optInt("stealthZoneRevealCycle", -1),
                stealthZoneActive = obj.optBoolean("stealthZoneActive", false),
                lastMultiCloneId = obj.optLong("lastMultiCloneId", 0L),
                lastMultiCloneAtMs = obj.optLong("lastMultiCloneAtMs", 0L),
                invertedShrinkActive = obj.optBoolean("invertedShrinkActive", false),
                flashShrinkEnabled = obj.optBoolean("flashShrinkEnabled", false),
                flashShrinkTriggerAtSec = obj.optInt("flashShrinkTriggerAtSec", -1),
                flashShrinkBonusProgress = obj.optDouble("flashShrinkBonusProgress", 0.0).coerceIn(0.0, 1.0),
                lastFlashShrinkId = obj.optLong("lastFlashShrinkId", 0L),
                lastFlashShrinkBy = obj.optString("lastFlashShrinkBy", ""),
                radarBlackoutUntilMs = obj.optLong("radarBlackoutUntilMs", 0L),
                shadowZoneUntilMs = obj.optLong("shadowZoneUntilMs", 0L),
                lastShopEventId = obj.optLong("lastShopEventId", 0L),
                lastShopEventBy = obj.optString("lastShopEventBy", ""),
                lastShopEventLabel = obj.optString("lastShopEventLabel", ""),
                mapCoins = coins,
                decoyBursts = decoys,
                serverTimeMs = obj.optLong("serverTimeMs", System.currentTimeMillis())
            )
        }
    }
}

data class SavedPolygonPreset(
    val id: String,
    val name: String,
    val points: List<GeoPoint>
)

enum class ChatChannel(val label: String) {
    GENERAL("General"),
    TEAM("Equipo")
}

enum class ChatMessageType {
    TEXT,
    VOICE
}

data class ChatMessage(
    val id: String,
    val seq: Long = 0L,
    val channel: ChatChannel = ChatChannel.GENERAL,
    val team: PlayerRole? = null,
    val type: ChatMessageType = ChatMessageType.TEXT,
    val senderId: String,
    val senderName: String,
    val senderRole: PlayerRole,
    val text: String = "",
    val audioDurationMs: Int = 0,
    val audioMimeType: String = "audio/mp4",
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("seq", seq)
        put("channel", channel.name)
        if (team != null) put("team", team.name)
        put("type", type.name)
        put("senderId", senderId)
        put("senderName", senderName)
        put("senderRole", senderRole.name)
        put("text", text)
        put("audioDurationMs", audioDurationMs)
        put("audioMimeType", audioMimeType)
        put("timestampMs", timestampMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): ChatMessage {
            val channel = ChatChannel.entries.firstOrNull { it.name == obj.optString("channel") } ?: ChatChannel.GENERAL
            val teamStr = obj.optString("team")
            val team = PlayerRole.entries.firstOrNull { it.name == teamStr }
            val type = ChatMessageType.entries.firstOrNull { it.name == obj.optString("type") } ?: ChatMessageType.TEXT
            val senderRole = PlayerRole.entries.firstOrNull { it.name == obj.optString("senderRole") } ?: PlayerRole.HIDER
            return ChatMessage(
                id = obj.optString("id"),
                seq = obj.optLong("seq", 0L),
                channel = channel,
                team = team,
                type = type,
                senderId = obj.optString("senderId"),
                senderName = obj.optString("senderName", "Jugador"),
                senderRole = senderRole,
                text = obj.optString("text", ""),
                audioDurationMs = obj.optInt("audioDurationMs", 0),
                audioMimeType = obj.optString("audioMimeType", "audio/mp4"),
                timestampMs = obj.optLong("timestampMs", System.currentTimeMillis())
            )
        }
    }
}

