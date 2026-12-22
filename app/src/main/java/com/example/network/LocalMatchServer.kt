package com.example.network

import android.util.Log
import com.example.model.ChatChannel
import com.example.model.ChatMessage
import com.example.model.GeoPoint
import com.example.model.MatchSnapshot
import com.example.model.PlayerRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

interface LocalServerCallbacks {
    fun getSnapshotForViewer(viewerId: String?): MatchSnapshot
    /** Returns null on success, or a Spanish error message to reject the join request. */
    fun onPlayerJoin(id: String, name: String, role: PlayerRole, roomCode: String): String?
    fun onPlayerLocation(id: String, point: GeoPoint, accuracyMeters: Float)
    fun onPlayerFound(id: String, found: Boolean)
    fun onTriggerAlarm(id: String): Boolean
    fun getChatMessagesForViewer(viewerId: String?, sinceSeq: Long): List<ChatMessage>
    fun onChatText(senderId: String, channel: ChatChannel, text: String): ChatMessage?
    fun onChatVoice(senderId: String, channel: ChatChannel, audioBytes: ByteArray, durationMs: Int, mimeType: String): ChatMessage?
    fun getVoiceAudioForViewer(messageId: String, viewerId: String?): Pair<ByteArray, String>?
}

class LocalMatchServer(
    private val callbacks: LocalServerCallbacks,
    private val scope: CoroutineScope
) {
    private var serverSocket: ServerSocket? = null
    private var discoverySocket: DatagramSocket? = null
    private var acceptJob: Job? = null
    private var discoveryJob: Job? = null

    var activePort: Int = 0
        private set

    var localIp: String = "127.0.0.1"
        private set

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false

    fun start(preferredPort: Int = 8765): Pair<String, Int>? {
        stop()
        localIp = detectLocalIpv4Address()
        for (port in preferredPort..(preferredPort + 10)) {
            try {
                val socket = ServerSocket(port, 32)
                socket.reuseAddress = true
                serverSocket = socket
                activePort = port
                startAcceptLoop(socket)
                startDiscoveryResponder()
                Log.i(TAG, "Local match server listening on $localIp:$port")
                return localIp to port
            } catch (_: Exception) {
                // Try next port
            }
        }
        Log.e(TAG, "Could not bind any local port starting at $preferredPort")
        return null
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        discoveryJob?.cancel()
        discoveryJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        try {
            discoverySocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        discoverySocket = null
        activePort = 0
    }

    private fun startDiscoveryResponder() {
        discoveryJob = scope.launch(Dispatchers.IO) {
            try {
                val sock = DatagramSocket(DISCOVERY_PORT).apply {
                    reuseAddress = true
                    broadcast = true
                }
                discoverySocket = sock
                val buf = ByteArray(256)
                while (isActive && !sock.isClosed) {
                    val packet = DatagramPacket(buf, buf.size)
                    sock.receive(packet)
                    val msg = String(packet.data, 0, packet.length, StandardCharsets.UTF_8).trim()
                    if (msg.startsWith(DISCOVER_PREFIX)) {
                        val reqCode = msg.removePrefix(DISCOVER_PREFIX).trim()
                        val snapshot = callbacks.getSnapshotForViewer(null)
                        val matchCode = snapshot.roomCode.trim()
                        if (matchCode.isNotBlank() && reqCode.equals(matchCode, ignoreCase = true)) {
                            val currentIp = detectLocalIpv4Address()
                            localIp = currentIp
                            val reply = "$HERE_PREFIX$currentIp:$activePort:$matchCode"
                            val replyBytes = reply.toByteArray(StandardCharsets.UTF_8)
                            val resp = DatagramPacket(replyBytes, replyBytes.size, packet.address, packet.port)
                            sock.send(resp)
                        }
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    Log.w(TAG, "Discovery responder stopped: ${e.message}")
                }
            }
        }
    }

    private fun startAcceptLoop(socket: ServerSocket) {
        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    launch(Dispatchers.IO) { handleClient(client) }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 7000
                val input = BufferedInputStream(s.getInputStream())
                val headerBytes = ByteArrayOutputStream()
                var state = 0
                while (true) {
                    val b = input.read()
                    if (b == -1) return
                    headerBytes.write(b)
                    if (headerBytes.size() > 16384) return
                    if ((state == 0 && b == '\r'.code) || (state == 2 && b == '\r'.code)) {
                        state++
                    } else if ((state == 1 && b == '\n'.code) || (state == 3 && b == '\n'.code)) {
                        state++
                        if (state == 4) break
                    } else {
                        state = if (b == '\r'.code) 1 else 0
                    }
                }
                val headerText = headerBytes.toString(StandardCharsets.UTF_8.name())
                val lines = headerText.split("\r\n")
                val requestLine = lines.firstOrNull() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawTarget = parts[1]

                var contentLength = 0
                var contentTypeHeader = ""
                for (i in 1 until lines.size) {
                    val line = lines[i]
                    val lower = line.lowercase()
                    if (lower.startsWith("content-length:")) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    } else if (lower.startsWith("content-type:")) {
                        contentTypeHeader = line.substringAfter(":").trim()
                    }
                }

                val path = rawTarget.substringBefore("?")
                val query = parseQuery(rawTarget.substringAfter("?", ""))
                val maxAllowedBody = if (path == "/api/chat/voice") MAX_VOICE_BODY_BYTES else 65536
                if (contentLength > maxAllowedBody) {
                    writeJsonError(s, 413, "Archivo demasiado grande")
                    return
                }

                val bodyBytes = if (contentLength in 1..maxAllowedBody) {
                    val buf = ByteArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val n = input.read(buf, readTotal, contentLength - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    buf.copyOf(readTotal)
                } else {
                    ByteArray(0)
                }
                val bodyStr = if (path != "/api/chat/voice") String(bodyBytes, StandardCharsets.UTF_8) else ""

                if (method == "OPTIONS") {
                    writeResponse(s, 204, "No Content", "text/plain", ByteArray(0))
                    return
                }

                when {
                    method == "GET" && (path == "/" || path == "/index.html") -> {
                        val html = buildEmbeddedWebClientHtml()
                        writeResponse(s, 200, "OK", "text/html; charset=utf-8", html.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "GET" && path == "/api/state" -> {
                        val viewerId = query["uid"]
                        val snapshot = callbacks.getSnapshotForViewer(viewerId)
                        val viewerRole = snapshot.players.firstOrNull { it.id == viewerId }?.role
                        val json = snapshot.toJsonForViewer(viewerRole = viewerRole, viewerId = viewerId).toString()
                        writeResponse(s, 200, "OK", "application/json; charset=utf-8", json.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && path == "/api/join" -> {
                        val json = JSONObject(bodyStr)
                        val id = json.optString("id").trim()
                        val name = json.optString("name").trim().ifBlank { "Jugador" }.take(24)
                        val role = PlayerRole.entries.firstOrNull { it.name == json.optString("role") } ?: PlayerRole.HIDER
                        val code = json.optString("code").trim().uppercase()
                        if (id.isBlank()) {
                            writeJsonError(s, 400, "ID de jugador obligatorio")
                            return
                        }
                        val err = callbacks.onPlayerJoin(id, name, role, code)
                        if (err != null) {
                            writeJsonError(s, 403, err)
                            return
                        }
                        val snapshot = callbacks.getSnapshotForViewer(id)
                        val out = JSONObject().apply {
                            put("ok", true)
                            put("state", snapshot.toJsonForViewer(role, id))
                        }.toString()
                        writeResponse(s, 200, "OK", "application/json; charset=utf-8", out.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && path == "/api/location" -> {
                        val json = JSONObject(bodyStr)
                        val id = json.optString("id").trim()
                        val lat = json.optDouble("lat", Double.NaN)
                        val lng = json.optDouble("lng", Double.NaN)
                        val acc = json.optDouble("accuracyMeters", 10.0).toFloat()
                        if (id.isBlank() || lat.isNaN() || lng.isNaN()) {
                            writeJsonError(s, 400, "Coordenadas inválidas")
                            return
                        }
                        callbacks.onPlayerLocation(id, GeoPoint(lat, lng), acc)
                        writeResponse(s, 200, "OK", "application/json; charset=utf-8", """{"ok":true}""".toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && path == "/api/found" -> {
                        val json = JSONObject(bodyStr)
                        val id = json.optString("id").trim()
                        val found = json.optBoolean("found", true)
                        if (id.isNotBlank()) callbacks.onPlayerFound(id, found)
                        writeResponse(s, 200, "OK", "application/json; charset=utf-8", """{"ok":true}""".toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && path == "/api/powerup" -> {
                        val json = JSONObject(bodyStr)
                        val id = json.optString("id").trim()
                        val ok = id.isNotBlank() && callbacks.onTriggerAlarm(id)
                        if (ok) {
                            writeResponse(s, 200, "OK", "application/json; charset=utf-8", """{"ok":true}""".toByteArray(StandardCharsets.UTF_8))
                        } else {
                            writeJsonError(s, 400, "Power-up no disponible")
                        }
                    }
                    method == "GET" && path == "/api/chat" -> {
                        val viewerId = query["uid"]
                        val since = query["since"]?.toLongOrNull() ?: 0L
                        val messages = callbacks.getChatMessagesForViewer(viewerId, since)
                        val arr = JSONArray().apply { messages.forEach { put(it.toJson()) } }
                        val out = JSONObject().put("messages", arr).toString()
                        writeResponse(s, 200, "OK", "application/json; charset=utf-8", out.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && path == "/api/chat/text" -> {
                        val json = JSONObject(bodyStr)
                        val senderId = json.optString("id").trim()
                        val channel = ChatChannel.entries.firstOrNull { it.name == json.optString("channel") } ?: ChatChannel.GENERAL
                        val text = json.optString("text").trim().take(320)
                        if (senderId.isBlank() || text.isBlank()) {
                            writeJsonError(s, 400, "Mensaje vacío")
                            return
                        }
                        val created = callbacks.onChatText(senderId, channel, text)
                        if (created == null) {
                            writeJsonError(s, 403, "No autorizado para enviar mensajes")
                            return
                        }
                        val out = JSONObject().put("ok", true).put("message", created.toJson()).toString()
                        writeResponse(s, 200, "OK", "application/json; charset=utf-8", out.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "POST" && path == "/api/chat/voice" -> {
                        val senderId = query["uid"].orEmpty().trim()
                        val channel = ChatChannel.entries.firstOrNull { it.name == query["channel"] } ?: ChatChannel.GENERAL
                        val durMs = (query["dur"]?.toIntOrNull() ?: 1000).coerceIn(300, 35_000)
                        val mime = contentTypeHeader.substringBefore(";").ifBlank { "audio/mp4" }
                        if (senderId.isBlank() || bodyBytes.size < 100) {
                            writeJsonError(s, 400, "Audio vacío o inválido")
                            return
                        }
                        val created = callbacks.onChatVoice(senderId, channel, bodyBytes, durMs, mime)
                        if (created == null) {
                            writeJsonError(s, 403, "No autorizado para enviar audios")
                            return
                        }
                        val out = JSONObject().put("ok", true).put("message", created.toJson()).toString()
                        writeResponse(s, 200, "OK", "application/json; charset=utf-8", out.toByteArray(StandardCharsets.UTF_8))
                    }
                    method == "GET" && path == "/api/chat/audio" -> {
                        val msgId = query["id"].orEmpty().trim()
                        val viewerId = query["uid"]
                        if (!SAFE_ID_REGEX.matches(msgId)) {
                            writeJsonError(s, 400, "ID de audio inválido")
                            return
                        }
                        val pair = callbacks.getVoiceAudioForViewer(msgId, viewerId)
                        if (pair == null) {
                            writeJsonError(s, 404, "Audio no disponible")
                            return
                        }
                        writeResponse(s, 200, "OK", pair.second, pair.first)
                    }
                    else -> {
                        writeJsonError(s, 404, "Ruta no encontrada")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Client request error: ${e.message}")
            }
        }
    }

    private fun writeJsonError(socket: Socket, status: Int, message: String) {
        val body = JSONObject().put("ok", false).put("error", message).toString()
        writeResponse(socket, status, "Error", "application/json; charset=utf-8", body.toByteArray(StandardCharsets.UTF_8))
    }

    private fun writeResponse(socket: Socket, code: Int, reason: String, contentType: String, body: ByteArray) {
        val headers = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Access-Control-Allow-Headers: Content-Type\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        val out = socket.getOutputStream()
        out.write(headers.toByteArray(StandardCharsets.UTF_8))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    companion object {
        private const val TAG = "LocalMatchServer"
        const val DISCOVERY_PORT = 8766
        const val DISCOVER_PREFIX = "EGPS_DISCOVER:"
        const val HERE_PREFIX = "EGPS_HERE:"
        private const val MAX_VOICE_BODY_BYTES = 524_288
        private val SAFE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,48}$")

        fun detectLocalIpv4Address(): String {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces().toList()
                val candidates = mutableListOf<Pair<Int, String>>()
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback) continue
                    val name = ni.name.lowercase()
                    for (addr in ni.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            val priority = when {
                                name.contains("ap") || name.contains("softap") || name.contains("swlan") -> 1
                                name.contains("wlan") -> 2
                                ip.startsWith("192.168.") -> 3
                                ip.startsWith("10.") -> 4
                                else -> 5
                            }
                            candidates.add(priority to ip)
                        }
                    }
                }
                candidates.minByOrNull { it.first }?.second ?: "127.0.0.1"
            } catch (_: Exception) {
                "127.0.0.1"
            }
        }

        private fun buildEmbeddedWebClientHtml(): String = """
<!doctype html>
<html lang="es" data-theme="dark">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,viewport-fit=cover"/>
<title>HideLocate Web (Local)</title>
<style>
  :root{--bg:#0B1117;--surface:#121B23;--high:#192631;--line:#263947;--text:#EAF2F6;--muted:#8DA3B5;--green:#35E694;--ongreen:#042616;--amber:#FFB020;--coral:#FF5263;--cyan:#3BC8FA;}
  html[data-theme="light"]{--bg:#F3F6F8;--surface:#FFFFFF;--high:#E8EFF3;--line:#CBD8E0;--text:#101D26;--muted:#536979;--green:#0A9B64;--ongreen:#FFFFFF;--amber:#C47A00;--coral:#D92B44;--cyan:#007AB8;}
  *{box-sizing:border-box}
  body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,sans-serif;}
  .wrap{max-width:480px;margin:0 auto;padding:16px 16px 28px;}
  .card{background:var(--surface);border:1px solid var(--line);border-radius:20px;padding:16px;margin-bottom:12px;}
  .top{display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;}
  h1{margin:0;font-size:22px;color:var(--green);}
  .sub{font-size:13px;color:var(--muted);margin:4px 0 10px;}
  input,select,button{width:100%;min-height:48px;border-radius:12px;border:1px solid var(--line);padding:10px 12px;font-size:15px;margin-top:8px;font-family:inherit;}
  input,select{background:var(--bg);color:var(--text);}
  button{background:var(--green);color:var(--ongreen);font-weight:700;border:none;cursor:pointer;}
  button.danger{background:var(--coral);color:#fff;}
  button.sec{background:var(--high);color:var(--text);border:1px solid var(--line);}
  button.cyan{background:var(--cyan);color:#041A24;}
  .icon{width:48px;height:48px;margin-top:0;padding:0;border-radius:999px;background:var(--surface);color:var(--text);border:1px solid var(--line);}
  .timer{font-family:ui-monospace,monospace;font-size:38px;font-weight:800;letter-spacing:1px;text-align:center;margin:6px 0;}
  .badge{display:inline-block;padding:4px 10px;border-radius:999px;font-size:12px;font-weight:700;}
  .hiding{background:#FFB02026;color:var(--amber);}
  .reveal{background:#FF526326;color:var(--coral);}
  .seeking{background:#35E69422;color:var(--green);}
  .meeting{background:#3BC8FA22;color:var(--cyan);border:1px solid #3BC8FA55;padding:10px;border-radius:12px;font-size:13px;margin-top:8px;}
  .row{display:flex;justify-content:space-between;align-items:center;padding:8px 0;border-bottom:1px solid var(--line);}
  .row:last-child{border-bottom:none;}
  .chips{display:flex;gap:6px;overflow-x:auto;padding-bottom:4px;margin-bottom:8px;}
  .chips button{width:auto;min-height:40px;margin-top:0;padding:6px 12px;border-radius:999px;font-size:13px;white-space:nowrap;}
  .tabs{display:flex;gap:8px;margin-bottom:8px;}
  .tabs button{margin-top:0;min-height:42px;}
  .chatbox{max-height:190px;overflow-y:auto;background:var(--bg);border:1px solid var(--line);border-radius:12px;padding:8px;margin-bottom:8px;}
  .msg{background:var(--high);border-radius:10px;padding:6px 10px;margin-bottom:6px;font-size:14px;}
  .msg.mine{background:#35E69422;border:1px solid var(--green);}
  .msg small{color:var(--muted);display:block;font-size:11px;margin-bottom:2px;}
  .chatrow{display:flex;gap:6px;align-items:center;}
  .chatrow input{margin-top:0;flex:1;}
  .chatrow button{margin-top:0;width:auto;padding:10px 14px;}
  .hide{display:none;}
  canvas{width:100%;height:260px;background:var(--bg);border-radius:14px;border:1px solid var(--line);touch-action:none;}
</style>
</head>
<body>
<div class="wrap">
  <div class="top">
    <h1>HideLocate</h1>
    <button class="icon" id="themeBtn" onclick="toggleTheme()" aria-label="Cambiar tema">◐</button>
  </div>
  <div class="card" id="joinCard">
    <p class="sub">Red local · Admite varios jugadores en este móvil</p>
    <label>Tu nombre</label>
    <input id="nameInput" maxlength="20" placeholder="Ej. Marta"/>
    <label style="display:block;margin-top:10px;">Rol</label>
    <select id="roleInput"><option value="HIDER">Escondido</option><option value="HUNTER">Cazador</option></select>
    <label style="display:block;margin-top:10px;">Código de sala (5 dígitos)</label>
    <input id="codeInput" maxlength="5" inputmode="numeric" style="font-family:monospace;letter-spacing:4px;font-size:20px;text-align:center;"/>
    <div style="margin-top:10px;padding:10px;border-radius:12px;background:var(--high);border:1px solid var(--line);">
      <b style="font-size:13px;">¿Juega alguien más en este móvil?</b>
      <div style="display:flex;gap:6px;margin-top:6px;">
        <input id="extraName" maxlength="20" placeholder="Ej. Leo" style="margin-top:0;flex:1;"/>
        <select id="extraRole" style="margin-top:0;width:118px;"><option value="HIDER">Escondido</option><option value="HUNTER">Cazador</option></select>
      </div>
      <button class="cyan" style="margin-top:8px;min-height:42px;" onclick="queueExtra()">Añadir a este móvil</button>
      <div id="extraList" style="margin-top:6px;font-size:13px;"></div>
    </div>
    <button onclick="joinGame()">Entrar a la partida</button>
    <p id="joinErr" style="color:var(--coral);font-size:13px;"></p>
  </div>
  <div id="gameView" class="hide">
    <div id="switcherRow" class="chips hide"></div>
    <div class="card">
      <div style="display:flex;justify-content:space-between;align-items:center;">
        <span id="phaseBadge" class="badge hiding">EN ESPERA</span>
        <span id="roomTag" style="font-family:monospace;color:var(--muted);"></span>
      </div>
      <div class="timer" id="mainTimer">05:00</div>
      <p id="statusLine" class="sub" style="text-align:center;margin:0;"></p>
      <div id="meetingBanner" class="meeting hide"></div>
    </div>
    <div class="card">
      <canvas id="radar" width="420" height="260"></canvas>
      <p id="gpsLine" class="sub" style="margin:8px 0 0;">GPS: esperando permiso...</p>
    </div>
    <div class="card">
      <b>Chat</b>
      <div class="tabs" style="margin-top:8px;">
        <button id="tabGen" onclick="setChannel('GENERAL')">General</button>
        <button id="tabTeam" class="sec" onclick="setChannel('TEAM')">Equipo</button>
      </div>
      <div id="chatBox" class="chatbox"></div>
      <div class="chatrow">
        <input id="chatInput" maxlength="280" placeholder="Escribe un mensaje..." onkeydown="if(event.key==='Enter')sendText()"/>
        <button onclick="sendText()">Enviar</button>
      </div>
    </div>
    <div class="card" id="playersCard"></div>
    <button id="alarmBtn" class="sec hide" onclick="triggerAlarm()">Activar Alarma Sonora</button>
    <button id="foundBtn" class="danger" onclick="markFound()">Me han encontrado</button>
  </div>
</div>
<script>
const qs=new URLSearchParams(location.search);
document.getElementById('codeInput').value=(qs.get('code')||'').toUpperCase();
let myId=localStorage.getItem('egps_uid')||('web_'+Math.random().toString(36).slice(2,10));
localStorage.setItem('egps_uid',myId);
let activeId=myId, localPlayers=[{id:myId,name:'Jugador',role:'HIDER'}], extraQueue=[];
let joined=false, lastState=null, lastSeenAlarmId=0, myPos=null;
let chatChannel='GENERAL', chatMsgs=[], chatSeq=0;
function applyTheme(t){document.documentElement.setAttribute('data-theme',t);localStorage.setItem('hl_local_theme',t);}
function toggleTheme(){applyTheme(document.documentElement.getAttribute('data-theme')==='dark'?'light':'dark');}
applyTheme(localStorage.getItem('hl_local_theme')||'dark');
function esc(t){return String(t).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function fmt(s){s=Math.max(0,s|0);var h=Math.floor(s/3600),m=Math.floor((s%3600)/60),sc=s%60;return h>0?(h+':'+String(m).padStart(2,'0')+':'+String(sc).padStart(2,'0')):(String(m).padStart(2,'0')+':'+String(sc).padStart(2,'0'));}
function queueExtra(){
  const n=document.getElementById('extraName').value.trim();
  const r=document.getElementById('extraRole').value;
  if(!n||extraQueue.length>=6)return;
  extraQueue.push({id:myId+'_c'+(extraQueue.length+1),name:n,role:r});
  document.getElementById('extraName').value='';
  document.getElementById('extraList').innerHTML=extraQueue.map(x=>'<div>• '+esc(x.name)+' ('+(x.role==='HUNTER'?'Cazador':'Escondido')+')</div>').join('');
}
function setChannel(ch){
  chatChannel=ch;
  document.getElementById('tabGen').className=ch==='GENERAL'?'':'sec';
  document.getElementById('tabTeam').className=ch==='TEAM'?'':'sec';
  renderChat();
}
function playLoudSiren(){
  try{var AC=window.AudioContext||window.webkitAudioContext,ctx=new AC();for(var i=0;i<5;i++){var o=ctx.createOscillator(),g=ctx.createGain();o.type='sawtooth';o.frequency.value=i%2===0?920:640;g.gain.value=0.3;o.connect(g);g.connect(ctx.destination);o.start(ctx.currentTime+i*0.42);o.stop(ctx.currentTime+i*0.42+0.35);}}catch(e){}
  if(navigator.vibrate)navigator.vibrate([350,150,350,150,500]);
}
async function joinGame(){
  const name=document.getElementById('nameInput').value.trim()||'Jugador';
  const role=document.getElementById('roleInput').value;
  const code=document.getElementById('codeInput').value.trim().toUpperCase();
  const r=await fetch('/api/join',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:myId,name,role,code})});
  const d=await r.json();
  if(!r.ok){document.getElementById('joinErr').textContent=d.error||'Error';return;}
  localPlayers=[{id:myId,name,role}];
  for(const ex of extraQueue){
    const er=await fetch('/api/join',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:ex.id,name:ex.name,role:ex.role,code})});
    if(er.ok)localPlayers.push(ex);
  }
  activeId=myId; joined=true;
  document.getElementById('joinCard').classList.add('hide');
  document.getElementById('gameView').classList.remove('hide');
  startGps(); poll(); setInterval(poll,2000);
}
function startGps(){
  if(!navigator.geolocation){document.getElementById('gpsLine').textContent='GPS no disponible';return;}
  navigator.geolocation.watchPosition(p=>{
    myPos={lat:p.coords.latitude,lng:p.coords.longitude};
    document.getElementById('gpsLine').textContent='GPS activo (±'+Math.round(p.coords.accuracy)+' m)';
    localPlayers.forEach(lp=>{
      fetch('/api/location',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:lp.id,lat:p.coords.latitude,lng:p.coords.longitude,accuracyMeters:p.coords.accuracy})}).catch(()=>{});
    });
  },()=>{document.getElementById('gpsLine').textContent='Activa el permiso de ubicación';},{enableHighAccuracy:true,maximumAge:2000});
}
async function sendText(){
  const inp=document.getElementById('chatInput'),txt=inp.value.trim();
  if(!txt)return; inp.value='';
  await fetch('/api/chat/text',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:activeId,channel:chatChannel,text:txt})});
  pollChat();
}
async function pollChat(){
  try{
    const r=await fetch('/api/chat?uid='+encodeURIComponent(activeId)+'&since='+chatSeq);
    const d=await r.json();
    if(d.messages&&d.messages.length){d.messages.forEach(m=>{if(!chatMsgs.find(x=>x.id===m.id))chatMsgs.push(m);if(m.seq>chatSeq)chatSeq=m.seq;});renderChat();}
  }catch(e){}
}
function renderChat(){
  const box=document.getElementById('chatBox');
  const filtered=chatMsgs.filter(m=>m.channel===chatChannel);
  if(!filtered.length){box.innerHTML='<p class="sub" style="margin:6px;">Sin mensajes todavía.</p>';return;}
  box.innerHTML=filtered.map(function(m){
    var mine=localPlayers.some(lp=>lp.id===m.senderId);
    var role=m.senderRole==='HUNTER'?'Cazador':'Escondido';
    return '<div class="msg'+(mine?' mine':'')+'"><small>'+esc(m.senderName)+' · '+role+'</small>'+esc(m.text||'')+'</div>';
  }).join('');
  box.scrollTop=box.scrollHeight;
}
async function markFound(){
  const me=localPlayers.find(x=>x.id===activeId)||localPlayers[0];
  if(!confirm('¿Confirmas que han encontrado a '+me.name+'?'))return;
  await fetch('/api/found',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:activeId,found:true})});
  poll();
}
async function triggerAlarm(){
  await fetch('/api/powerup',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:activeId})});
  poll();
}
async function poll(){
  if(!joined)return;
  try{const r=await fetch('/api/state?uid='+encodeURIComponent(activeId));lastState=await r.json();render(lastState);pollChat();}catch(e){}
}
function render(s){
  const badge=document.getElementById('phaseBadge');
  document.getElementById('roomTag').textContent='SALA '+s.roomCode;
  if(s.revealActive){badge.className='badge reveal';badge.textContent='RADAR · '+s.revealRemainingSeconds+'s';}
  else if(s.phase==='HIDING'){badge.className='badge hiding';badge.textContent='ESCONDITE';}
  else if(s.phase==='SEEKING'){badge.className='badge seeking';badge.textContent='BÚSQUEDA';}
  else if(s.phase==='FINISHED'){badge.className='badge reveal';badge.textContent='FINALIZADA';}
  else{badge.className='badge seeking';badge.textContent='EN ESPERA';}
  document.getElementById('mainTimer').textContent=fmt(s.phaseRemainingSeconds);
  const sw=document.getElementById('switcherRow');
  sw.classList.toggle('hide',localPlayers.length<=1);
  if(localPlayers.length>1){
    sw.innerHTML=localPlayers.map(lp=>'<button class="'+(lp.id===activeId?'':'sec')+'" onclick="activeId=\''+esc(lp.id)+'\';render(lastState)">'+esc(lp.name)+'</button>').join('');
  }
  const me=s.players.find(p=>p.id===activeId);
  if(me)document.getElementById('tabTeam').textContent='Equipo ('+(me.role==='HUNTER'?'Caz.':'Esc.')+')';
  if(s.lastAlarmId&&s.lastAlarmId>lastSeenAlarmId){lastSeenAlarmId=s.lastAlarmId;if(me&&me.role==='HIDER'&&!me.found){playLoudSiren();alert('¡ALARMA SONORA por '+s.lastAlarmBy+'!');}}
  document.getElementById('statusLine').textContent=s.phase==='FINISHED'?(s.winner==='HUNTERS'?'¡Ganan los cazadores!':'¡Ganan los escondidos!'):(s.revealActive?'Ubicaciones visibles':(s.phase==='SEEKING'?'Próximo radar en '+fmt(s.nextRevealInSeconds):'Tiempo para esconderse'));
  const fb=document.getElementById('foundBtn');
  fb.classList.toggle('hide',!me||me.role!=='HIDER'||me.found||s.phase==='LOBBY'||s.phase==='FINISHED');
  if(me)fb.textContent=localPlayers.length>1?('Han encontrado a '+me.name):'Me han encontrado';
  const ab=document.getElementById('alarmBtn');
  const showAlarm=me&&me.role==='HUNTER'&&s.rules.soundPowerUpEnabled&&s.phase==='SEEKING'&&s.rules.soundPowerUpUsesPerHunter>0;
  ab.classList.toggle('hide',!showAlarm);
  if(showAlarm){ab.disabled=me.powerUpUsesLeft<=0;ab.textContent=me.powerUpUsesLeft>0?'Activar Alarma ('+me.powerUpUsesLeft+')':'Alarma sin usos';}
  document.getElementById('playersCard').innerHTML='<b>Participantes ('+s.players.length+')</b>'+s.players.map(function(p){
    var col=p.found?'var(--coral)':((p.outOfZone||p.separatedFromHunters)?'var(--amber)':'var(--green)');
    var st=p.found?'Encontrado':(p.outOfZone?'Fuera de zona':'En juego');
    return '<div class="row"><span>'+esc(p.name)+' <small style="color:var(--muted)">'+(p.role==='HUNTER'?'Cazador':'Escondido')+'</small></span><span style="color:'+col+'">'+st+'</span></div>';
  }).join('');
  drawRadar(s);
}
let radarZoom=1,radarPanX=0,radarPanY=0,radarBound=false;
function bindRadarGestures(){
  if(radarBound)return; radarBound=true;
  const c=document.getElementById('radar'); if(!c)return;
  let lastDist=0,lastMid=null,lastOne=null,lastTap=0;
  const dist=(a,b)=>Math.hypot(b.clientX-a.clientX,b.clientY-a.clientY);
  const mid=(a,b)=>({x:(a.clientX+b.clientX)/2,y:(a.clientY+b.clientY)/2});
  const redraw=()=>{if(lastState)drawRadar(lastState);};
  c.addEventListener('touchstart',e=>{
    if(e.touches.length===2){e.preventDefault();lastDist=dist(e.touches[0],e.touches[1]);lastMid=mid(e.touches[0],e.touches[1]);lastOne=null;}
    else if(e.touches.length===1){const now=Date.now();if(now-lastTap<280){radarZoom=1;radarPanX=0;radarPanY=0;redraw();}lastTap=now;lastOne={x:e.touches[0].clientX,y:e.touches[0].clientY};lastDist=0;}
  },{passive:false});
  c.addEventListener('touchmove',e=>{
    if(e.touches.length===2){e.preventDefault();const d=dist(e.touches[0],e.touches[1]),m=mid(e.touches[0],e.touches[1]);if(lastDist>0)radarZoom=Math.max(0.5,Math.min(8,radarZoom*(d/lastDist)));if(lastMid){radarPanX+=m.x-lastMid.x;radarPanY+=m.y-lastMid.y;}lastDist=d;lastMid=m;redraw();}
    else if(e.touches.length===1&&lastOne){e.preventDefault();radarPanX+=e.touches[0].clientX-lastOne.x;radarPanY+=e.touches[0].clientY-lastOne.y;lastOne={x:e.touches[0].clientX,y:e.touches[0].clientY};redraw();}
  },{passive:false});
  c.addEventListener('touchend',()=>{lastDist=0;lastMid=null;lastOne=null;});
  c.addEventListener('wheel',e=>{e.preventDefault();radarZoom=Math.max(0.5,Math.min(8,radarZoom*(e.deltaY<0?1.15:0.87)));redraw();},{passive:false});
}
function drawRadar(s){
  bindRadarGestures();
  const c=document.getElementById('radar'),ctx=c.getContext('2d'),w=c.width,h=c.height;
  const dark=document.documentElement.getAttribute('data-theme')!=='light';
  ctx.clearRect(0,0,w,h);ctx.fillStyle=dark?'#0B1117':'#EEF3F6';ctx.fillRect(0,0,w,h);
  const cx=w/2+radarPanX,cy=h/2+radarPanY,R=Math.min(w,h)*0.4*radarZoom;
  ctx.strokeStyle=dark?'#1E3240':'#C7D5DF';ctx.lineWidth=1;[0.33,0.66,1].forEach(f=>{ctx.beginPath();ctx.arc(cx,cy,R*f,0,Math.PI*2);ctx.stroke();});
  const origin=s.area.center||{lat:40.4168,lng:-3.7038};
  const scale=R/Math.max(80,(s.area.initialRadiusMeters||350)*1.15);
  function proj(pt){const dx=(pt.lng-origin.lng)*111320*Math.cos(origin.lat*Math.PI/180),dy=(pt.lat-origin.lat)*111320;return [cx+dx*scale,cy-dy*scale];}
  if(s.area.type==='CIRCLE'){
    const prog=s.area.shrinkEnabled?(s.shrinkProgress||0):0;
    const outer=s.invertedShrinkActive?s.area.initialRadiusMeters:(s.area.initialRadiusMeters+(Math.min(s.area.finalRadiusMeters,s.area.initialRadiusMeters)-s.area.initialRadiusMeters)*prog);
    ctx.strokeStyle=dark?'#35E694':'#0A9B64';ctx.lineWidth=2.5;ctx.beginPath();ctx.arc(cx,cy,outer*scale,0,Math.PI*2);ctx.stroke();
    if(s.invertedShrinkActive){const ir=s.area.initialRadiusMeters*0.68*prog*scale;ctx.fillStyle='#FF526333';ctx.beginPath();ctx.arc(cx,cy,ir,0,Math.PI*2);ctx.fill();ctx.strokeStyle='#FF5263';ctx.stroke();}
  }
  s.players.forEach(p=>{
    if(!p.location||p.locationHidden)return;
    const [x,y]=proj(p.location);
    ctx.fillStyle=p.found?'#6D808E':(p.role==='HUNTER'?'#FF5263':'#35E694');
    ctx.beginPath();ctx.arc(x,y,6,0,Math.PI*2);ctx.fill();
    ctx.fillStyle=dark?'#EAF2F6':'#101D26';ctx.font='11px system-ui';ctx.fillText(p.name,x+8,y+4);
  });
}
</script>
</body>
</html>
""".trimIndent()
    }
}
