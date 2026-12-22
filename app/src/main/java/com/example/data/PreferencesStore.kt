package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.GeoPoint
import com.example.model.SavedPolygonPreset
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.esconditeDataStore by preferencesDataStore(name = "escondite_prefs")

class PreferencesStore(private val context: Context) {
    private val playerIdKey = stringPreferencesKey("player_id")
    private val playerNameKey = stringPreferencesKey("player_name")
    private val presetsKey = stringPreferencesKey("saved_polygon_presets")
    private val walkieVolumeKey = floatPreferencesKey("walkie_volume")
    private val themeModeKey = stringPreferencesKey("theme_mode")

    val playerNameFlow: Flow<String> = context.esconditeDataStore.data.map { prefs ->
        prefs[playerNameKey].orEmpty()
    }

    val playerIdFlow: Flow<String> = context.esconditeDataStore.data.map { prefs ->
        prefs[playerIdKey].orEmpty()
    }

    val presetsFlow: Flow<List<SavedPolygonPreset>> = context.esconditeDataStore.data.map { prefs ->
        parsePresets(prefs[presetsKey].orEmpty())
    }

    val walkieVolumeFlow: Flow<Float> = context.esconditeDataStore.data.map { prefs ->
        (prefs[walkieVolumeKey] ?: DEFAULT_WALKIE_VOLUME).coerceIn(0f, MAX_WALKIE_VOLUME)
    }

    val themeModeFlow: Flow<ThemeMode> = context.esconditeDataStore.data.map { prefs ->
        val raw = prefs[themeModeKey]
        ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.DARK
    }

    suspend fun saveThemeMode(mode: ThemeMode) {
        context.esconditeDataStore.edit { prefs ->
            prefs[themeModeKey] = mode.name
        }
    }

    suspend fun ensurePlayerId(): String {
        var resolved = ""
        context.esconditeDataStore.edit { prefs ->
            val current = prefs[playerIdKey]
            resolved = if (current.isNullOrBlank()) {
                val fresh = "p_" + UUID.randomUUID().toString().replace("-", "").take(10)
                prefs[playerIdKey] = fresh
                fresh
            } else {
                current
            }
        }
        return resolved
    }

    suspend fun savePlayerName(name: String) {
        context.esconditeDataStore.edit { prefs ->
            prefs[playerNameKey] = name.trim().take(24)
        }
    }

    suspend fun saveWalkieVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, MAX_WALKIE_VOLUME)
        context.esconditeDataStore.edit { prefs ->
            prefs[walkieVolumeKey] = clamped
        }
    }

    suspend fun savePreset(name: String, points: List<GeoPoint>) {
        if (points.size < 3) return
        context.esconditeDataStore.edit { prefs ->
            val list = parsePresets(prefs[presetsKey].orEmpty()).toMutableList()
            list.add(0, SavedPolygonPreset(UUID.randomUUID().toString().take(8), name.trim().take(28), points))
            prefs[presetsKey] = serializePresets(list.take(6))
        }
    }

    private fun parsePresets(raw: String): List<SavedPolygonPreset> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val ptsArr = obj.optJSONArray("points") ?: return@mapNotNull null
                val pts = (0 until ptsArr.length()).mapNotNull { j -> GeoPoint.fromJson(ptsArr.optJSONObject(j)) }
                if (pts.size < 3) null
                else SavedPolygonPreset(obj.optString("id"), obj.optString("name"), pts)
            }
        }.getOrDefault(emptyList())
    }

    private fun serializePresets(list: List<SavedPolygonPreset>): String {
        return JSONArray().apply {
            list.forEach { preset ->
                put(JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("points", JSONArray().apply { preset.points.forEach { put(it.toJson()) } })
                })
            }
        }.toString()
    }

    companion object {
        const val DEFAULT_WALKIE_VOLUME = 1.5f
        const val MAX_WALKIE_VOLUME = 2.0f
    }
}
