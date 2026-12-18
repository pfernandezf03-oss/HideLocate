package com.example.network

import com.example.model.ChatChannel
import com.example.model.ChatMessage
import com.example.model.GeoPoint
import com.example.model.MatchSnapshot
import com.example.model.PlayerRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class LocalMatchClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun discoverHostByCode(roomCode: String, timeoutMs: Long = 2200L): Pair<String, Int>? =
        withContext(Dispatchers.IO) {
            val cleanCode = roomCode.trim()
            if (cleanCode.length != 5) return@withContext null
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 450
                }
                val payload = "${LocalMatchServer.DISCOVER_PREFIX}$cleanCode".toByteArray(StandardCharsets.UTF_8)
                val targets = collectBroadcastAddresses()
                val deadline = System.currentTimeMillis() + timeoutMs
                val recvBuf = ByteArray(256)

                while (System.currentTimeMillis() < deadline) {
                    for (addr in targets) {
                        runCatching {
                            socket.send(DatagramPacket(payload, payload.size, addr, LocalMatchServer.DISCOVERY_PORT))
                        }
                    }
                    try {
                        val packet = DatagramPacket(recvBuf, recvBuf.size)
                        socket.receive(packet)
                        val reply = String(packet.data, 0, packet.length, StandardCharsets.UTF_8).trim()
                        if (reply.startsWith(LocalMatchServer.HERE_PREFIX)) {
                            val parts = reply.removePrefix(LocalMatchServer.HERE_PREFIX).split(":")
                            if (parts.size >= 3 && parts[2].equals(cleanCode, ignoreCase = true)) {
                                val ip = parts[0].ifBlank { packet.address.hostAddress.orEmpty() }
                                val port = parts[1].toIntOrNull() ?: 8765
                                if (ip.isNotBlank()) return@withContext ip to port
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Retry broadcast until timeout expires
                    }
                }
                null
            } catch (_: Exception) {
                null
            } finally {
                runCatching { socket?.close() }
            }
        }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        runCatching { result.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    ia.broadcast?.let { result.add(it) }
                }
            }
        }
        return result.toList()
    }

    suspend fun join(
        hostIp: String,
        hostPort: Int,
        roomCode: String,
        playerId: String,
        playerName: String,
        role: PlayerRole
    ): Result<MatchSnapshot> = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("id", playerId)
                put("name", playerName)
                put("role", role.name)
                put("code", roomCode)
            }
            val request = Request.Builder()
                .url("http://$hostIp:$hostPort/api/join")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val msg = runCatching { JSONObject(body).optString("error") }.getOrNull()
                        ?.ifBlank { null } ?: "No se pudo conectar a la sala (${response.code})"
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                val stateJson = JSONObject(body).getJSONObject("state")
                Result.success(MatchSnapshot.fromJson(stateJson))
            }
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Sin conexión con $hostIp:$hostPort. Asegúrate de estar en la misma red Wi-Fi o zona portátil.")
            )
        }
    }

    suspend fun fetchState(hostIp: String, hostPort: Int, playerId: String): Result<MatchSnapshot> =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("http://$hostIp:$hostPort/api/state?uid=$playerId")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("Error ${response.code}"))
                    }
                    Result.success(MatchSnapshot.fromJson(JSONObject(body)))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun sendLocation(
        hostIp: String,
        hostPort: Int,
        playerId: String,
        point: GeoPoint,
        accuracyMeters: Float
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("id", playerId)
                put("lat", point.lat)
                put("lng", point.lng)
                put("accuracyMeters", accuracyMeters.toDouble())
            }
            val request = Request.Builder()
                .url("http://$hostIp:$hostPort/api/location")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) Result.success(Unit)
                else Result.failure(IllegalStateException("HTTP ${response.code}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setFound(hostIp: String, hostPort: Int, playerId: String, found: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("id", playerId)
                    put("found", found)
                }
                val request = Request.Builder()
                    .url("http://$hostIp:$hostPort/api/found")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) Result.success(Unit)
                    else Result.failure(IllegalStateException("HTTP ${response.code}"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun triggerSoundAlarm(hostIp: String, hostPort: Int, playerId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("id", playerId)
                }
                val request = Request.Builder()
                    .url("http://$hostIp:$hostPort/api/powerup")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) Result.success(Unit)
                    else Result.failure(IllegalStateException("No se pudo activar la alarma"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun fetchChatMessages(
        hostIp: String,
        hostPort: Int,
        playerId: String,
        sinceSeq: Long
    ): Result<List<ChatMessage>> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("http://$hostIp:$hostPort/api/chat?uid=$playerId&since=$sinceSeq")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext Result.failure(IllegalStateException("HTTP ${response.code}"))
                val arr = JSONObject(body).optJSONArray("messages") ?: return@withContext Result.success(emptyList())
                val list = mutableListOf<ChatMessage>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { list.add(ChatMessage.fromJson(it)) }
                }
                Result.success(list)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendChatText(
        hostIp: String,
        hostPort: Int,
        playerId: String,
        channel: ChatChannel,
        text: String
    ): Result<ChatMessage> = withContext(Dispatchers.IO) {
        try {
            val payload = JSONObject().apply {
                put("id", playerId)
                put("channel", channel.name)
                put("text", text)
            }
            val request = Request.Builder()
                .url("http://$hostIp:$hostPort/api/chat/text")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("No se pudo enviar el mensaje"))
                }
                val msg = ChatMessage.fromJson(JSONObject(body).getJSONObject("message"))
                Result.success(msg)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendChatVoice(
        hostIp: String,
        hostPort: Int,
        playerId: String,
        channel: ChatChannel,
        audioBytes: ByteArray,
        durationMs: Int,
        mimeType: String = "audio/mp4"
    ): Result<ChatMessage> = withContext(Dispatchers.IO) {
        try {
            val reqBody = audioBytes.toRequestBody(mimeType.toMediaType())
            val request = Request.Builder()
                .url("http://$hostIp:$hostPort/api/chat/voice?uid=$playerId&channel=${channel.name}&dur=$durationMs")
                .post(reqBody)
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("No se pudo enviar el audio"))
                }
                val msg = ChatMessage.fromJson(JSONObject(body).getJSONObject("message"))
                Result.success(msg)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadVoiceAudio(
        hostIp: String,
        hostPort: Int,
        messageId: String,
        playerId: String
    ): Result<Pair<ByteArray, String>> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("http://$hostIp:$hostPort/api/chat/audio?id=$messageId&uid=$playerId")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(IllegalStateException("HTTP ${response.code}"))
                val bytes = response.body?.bytes() ?: return@withContext Result.failure(IllegalStateException("Vacío"))
                val mime = response.header("Content-Type")?.substringBefore(";") ?: "audio/mp4"
                Result.success(bytes to mime)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
