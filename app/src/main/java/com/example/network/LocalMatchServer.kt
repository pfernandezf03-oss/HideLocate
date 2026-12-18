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
<html lang="es">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1"/>
<title>HideLocate</title>
<style>
  body{margin:0;background:#0B1218;color:#EBF4F6;font-family:system-ui,-apple-system,sans-serif;}
  .wrap{max-width:480px;margin:0 auto;padding:18px;}
  .card{background:#131E27;border:1px solid #223544;border-radius:18px;padding:16px;margin-bottom:14px;}
  h1{margin:0 0 6px;font-size:24px;color:#3DF59F;}
  .sub{font-size:13px;color:#93A8B8;margin:0 0 12px;}
  input,select,button{width:100%;box-sizing:border-box;border-radius:12px;border:1px solid #2B4254;padding:12px;font-size:16px;margin-top:8px;}
  input,select{background:#0D161D;color:#EBF4F6;}
  button{background:#3DF59F;color:#062115;font-weight:700;border:none;cursor:pointer;}
  button.danger{background:#FF4F5E;color:#fff;}
  button.sec{background:#1D2E3B;color:#EBF4F6;border:1px solid #30495C;}
  .timer{font-family:monospace;font-size:40px;font-weight:800;letter-spacing:1px;text-align:center;margin:8px 0;}
  .badge{display:inline-block;padding:4px 10px;border-radius:999px;font-size:12px;font-weight:700;}
  .hiding{background:#FFB02033;color:#FFB020;}
  .reveal{background:#FF4F5E33;color:#FF4F5E;}
  .seeking{background:#3DF59F22;color:#3DF59F;}
  .meeting{background:#38BDF822;color:#38BDF8;border:1px solid #38BDF855;padding:10px;border-radius:12px;font-size:13px;margin-top:8px;}
  .row{display:flex;justify-content:space-between;align-items:center;padding:8px 0;border-bottom:1px solid #1E2F3C;}
  .row:last-child{border-bottom:none;}
  .tabs{display:flex;gap:8px;margin-bottom:8px;}
  .tabs button{margin-top:0;padding:8px;}
  .chatbox{max-height:200px;overflow-y:auto;background:#091015;border:1px solid #223544;border-radius:12px;padding:8px;margin-bottom:8px;}
  .msg{background:#16242F;border-radius:10px;padding:6px 10px;margin-bottom:6px;font-size:14px;}
  .msg.mine{background:#163829;border:1px solid #3DF59F55;}
  .msg small{color:#93A8B8;display:block;font-size:11px;margin-bottom:2px;}
  .chatrow{display:flex;gap:6px;align-items:center;}
  .chatrow input{margin-top:0;flex:1;}
  .chatrow button{margin-top:0;width:auto;padding:12px 14px;}
  .hide{display:none;}
  canvas{width:100%;height:260px;background:#091015;border-radius:14px;border:1px solid #223544;}
</style>
</head>
<body>
<div class="wrap">
  <div class="card" id="joinCard">
    <h1>HideLocate</h1>
    <p class="sub">Conexión directa sin servidor externo (red local)</p>
    <label>Tu nombre</label>
    <input id="nameInput" maxlength="20" placeholder="Ej. Marta"/>
    <label style="display:block;margin-top:10px;">Rol</label>
    <select id="roleInput">
      <option value="HIDER">Escondido</option>
      <option value="HUNTER">Cazador</option>
    </select>
    <label style="display:block;margin-top:10px;">Código de sala (5 dígitos)</label>
    <input id="codeInput" maxlength="5" inputmode="numeric" style="font-family:monospace;letter-spacing:4px;font-size:20px;text-align:center;"/>
    <button onclick="joinGame()">Entrar a la partida</button>
    <p id="joinErr" style="color:#FF4F5E;font-size:13px;"></p>
  </div>
  <div id="gameView" class="hide">
    <div class="card">
      <div style="display:flex;justify-content:space-between;align-items:center;">
        <span id="phaseBadge" class="badge hiding">EN ESPERA</span>
        <span id="roomTag" style="font-family:monospace;color:#93A8B8;"></span>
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
      <b>Chat (texto y voz)</b>
      <div class="tabs" style="margin-top:8px;">
        <button id="tabGen" onclick="setChannel('GENERAL')">General</button>
        <button id="tabTeam" class="sec" onclick="setChannel('TEAM')">Equipo</button>
      </div>
      <div id="chatBox" class="chatbox"></div>
      <div class="chatrow">
        <input id="chatInput" maxlength="280" placeholder="Escribe un mensaje..." onkeydown="if(event.key==='Enter')sendText()"/>
        <button onclick="sendText()">Enviar</button>
        <button id="micBtn" class="sec" onclick="toggleVoice()">Voz</button>
      </div>
      <p id="voiceHint" class="sub" style="margin:6px 0 0;"></p>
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
let joined=false, myRole='HIDER', lastState=null, lastSeenAlarmId=0, myPos=null;
let chatChannel='GENERAL', chatMsgs=[], chatSeq=0;
let mediaRec=null, audioChunks=[], recStart=0;
function esc(t){return String(t).replace(/[&<>"']/g,function(c){return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];});}
function fmt(s){s=Math.max(0,s|0);var h=Math.floor(s/3600),m=Math.floor((s%3600)/60),sc=s%60;return h>0?(h+':'+String(m).padStart(2,'0')+':'+String(sc).padStart(2,'0')):(String(m).padStart(2,'0')+':'+String(sc).padStart(2,'0'));}
function distM(a,b){var R=6371000,dLat=(b.lat-a.lat)*Math.PI/180,dLng=(b.lng-a.lng)*Math.PI/180;var h=Math.sin(dLat/2)**2+Math.cos(a.lat*Math.PI/180)*Math.cos(b.lat*Math.PI/180)*Math.sin(dLng/2)**2;return 2*R*Math.atan2(Math.sqrt(h),Math.sqrt(Math.max(0,1-h)));}
function setChannel(ch){
  chatChannel=ch;
  document.getElementById('tabGen').className=ch==='GENERAL'?'':'sec';
  document.getElementById('tabTeam').className=ch==='TEAM'?'':'sec';
  renderChat();
}
function playLoudSiren(){
  try{
    var AC=window.AudioContext||window.webkitAudioContext;
    var ctx=new AC();
    for(var i=0;i<5;i++){
      var o=ctx.createOscillator(),g=ctx.createGain();
      o.type='sawtooth';o.frequency.value=i%2===0?920:640;
      g.gain.value=0.35;o.connect(g);g.connect(ctx.destination);
      o.start(ctx.currentTime+i*0.45);o.stop(ctx.currentTime+i*0.45+0.38);
    }
  }catch(e){}
  if(navigator.vibrate)navigator.vibrate([400,150,400,150,600]);
}
async function joinGame(){
  const name=document.getElementById('nameInput').value.trim()||'Jugador';
  myRole=document.getElementById('roleInput').value;
  const code=document.getElementById('codeInput').value.trim().toUpperCase();
  const r=await fetch('/api/join',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:myId,name,role:myRole,code})});
  const d=await r.json();
  if(!r.ok){document.getElementById('joinErr').textContent=d.error||'Error';return;}
  joined=true;
  document.getElementById('joinCard').classList.add('hide');
  document.getElementById('gameView').classList.remove('hide');
  startGps();
  poll();
  setInterval(poll,2000);
}
function startGps(){
  if(!navigator.geolocation){document.getElementById('gpsLine').textContent='Este navegador no soporta GPS';return;}
  navigator.geolocation.watchPosition(p=>{
    myPos={lat:p.coords.latitude,lng:p.coords.longitude};
    document.getElementById('gpsLine').textContent='GPS activo (±'+Math.round(p.coords.accuracy)+' m)';
    fetch('/api/location',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:myId,lat:p.coords.latitude,lng:p.coords.longitude,accuracyMeters:p.coords.accuracy})}).catch(()=>{});
  },()=>{document.getElementById('gpsLine').textContent='Activa el permiso de ubicación en el navegador';},{enableHighAccuracy:true,maximumAge:2000});
}
async function sendText(){
  const inp=document.getElementById('chatInput');
  const txt=inp.value.trim();
  if(!txt)return;
  inp.value='';
  await fetch('/api/chat/text',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:myId,channel:chatChannel,text:txt})});
  pollChat();
}
async function toggleVoice(){
  const btn=document.getElementById('micBtn'),hint=document.getElementById('voiceHint');
  if(mediaRec && mediaRec.state==='recording'){
    mediaRec.stop();
    btn.textContent='Voz';
    btn.className='sec';
    hint.textContent='';
    return;
  }
  if(!navigator.mediaDevices||!navigator.mediaDevices.getUserMedia){
    hint.textContent='Tu navegador no permite grabar voz aquí (HTTP local). Usa la app Android para voz.';
    return;
  }
  try{
    const stream=await navigator.mediaDevices.getUserMedia({audio:true});
    audioChunks=[];
    recStart=Date.now();
    mediaRec=new MediaRecorder(stream);
    mediaRec.ondataavailable=e=>{if(e.data.size>0)audioChunks.push(e.data);};
    mediaRec.onstop=async()=>{
      const blob=new Blob(audioChunks,{type:mediaRec.mimeType||'audio/webm'});
      const dur=Math.max(500,Date.now()-recStart);
      stream.getTracks().forEach(t=>t.stop());
      await fetch('/api/chat/voice?uid='+encodeURIComponent(myId)+'&channel='+chatChannel+'&dur='+dur,{method:'POST',headers:{'Content-Type':blob.type||'audio/webm'},body:blob});
      pollChat();
    };
    mediaRec.start();
    btn.textContent='Stop';
    btn.className='danger';
    hint.textContent='Grabando nota de voz... toca Stop para enviar';
  }catch(e){
    hint.textContent='Permiso de micrófono denegado.';
  }
}
async function pollChat(){
  try{
    const r=await fetch('/api/chat?uid='+encodeURIComponent(myId)+'&since='+chatSeq);
    const d=await r.json();
    if(d.messages && d.messages.length){
      d.messages.forEach(m=>{
        if(!chatMsgs.find(x=>x.id===m.id))chatMsgs.push(m);
        if(m.seq>chatSeq)chatSeq=m.seq;
      });
      renderChat();
    }
  }catch(e){}
}
function renderChat(){
  const box=document.getElementById('chatBox');
  const filtered=chatMsgs.filter(m=>m.channel===chatChannel);
  if(!filtered.length){box.innerHTML='<p class="sub" style="margin:6px;">Sin mensajes en este canal todavía.</p>';return;}
  box.innerHTML=filtered.map(function(m){
    var mine=m.senderId===myId;
    var role=m.senderRole==='HUNTER'?'Cazador':'Escondido';
    var content=m.type==='VOICE'
      ?('<audio controls style="width:100%;height:34px;" src="/api/chat/audio?id='+encodeURIComponent(m.id)+'&uid='+encodeURIComponent(myId)+'"></audio>')
      :esc(m.text);
    return '<div class="msg'+(mine?' mine':'')+'"><small>'+esc(m.senderName)+' · '+role+'</small>'+content+'</div>';
  }).join('');
  box.scrollTop=box.scrollHeight;
}
async function markFound(){
  if(!confirm('¿Confirmas que te han encontrado?'))return;
  await fetch('/api/found',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:myId,found:true})});
  poll();
}
async function triggerAlarm(){
  await fetch('/api/powerup',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:myId})});
  poll();
}
async function poll(){
  if(!joined)return;
  try{
    const r=await fetch('/api/state?uid='+encodeURIComponent(myId));
    lastState=await r.json();
    render(lastState);
    pollChat();
  }catch(e){}
}
function render(s){
  const badge=document.getElementById('phaseBadge');
  document.getElementById('roomTag').textContent='SALA '+s.roomCode;
  if(s.revealActive){badge.className='badge reveal';badge.textContent='RADAR ACTIVO · '+s.revealRemainingSeconds+'s';}
  else if(s.phase==='HIDING'){badge.className='badge hiding';badge.textContent='ESCONDITE';}
  else if(s.phase==='SEEKING'){badge.className='badge seeking';badge.textContent='BÚSQUEDA';}
  else if(s.phase==='FINISHED'){badge.className='badge reveal';badge.textContent='FINALIZADA';}
  else{badge.className='badge seeking';badge.textContent='EN ESPERA';}
  document.getElementById('mainTimer').textContent=fmt(s.phaseRemainingSeconds);
  const me=s.players.find(p=>p.id===myId);
  if(me)document.getElementById('tabTeam').textContent='Equipo ('+(me.role==='HUNTER'?'Caz.':'Esc.')+')';
  if(s.lastAlarmId && s.lastAlarmId>lastSeenAlarmId){
    lastSeenAlarmId=s.lastAlarmId;
    if(me && me.role==='HIDER' && !me.found){
      playLoudSiren();
      alert('¡ALARMA SONORA ACTIVADA por '+s.lastAlarmBy+'!');
    }
  }
  const sepWarn=(me && me.role==='HUNTER' && me.separatedFromHunters && s.rules.hunterSeparationEnabled)?' · ¡Demasiado lejos del equipo ('+Math.round(me.maxHunterDistanceMeters)+' m)!':'';
  const msg=(s.phase==='FINISHED'?(s.winner==='HUNTERS'?'¡Ganan los cazadores!':'¡Ganan los escondidos!'):
    (s.revealActive?'Ubicaciones visibles en tiempo real':(s.phase==='SEEKING'?'Próximo radar en '+fmt(s.nextRevealInSeconds):'Tiempo para esconderse')))+sepWarn;
  document.getElementById('statusLine').textContent=msg;
  const mb=document.getElementById('meetingBanner');
  if(s.area.meetingZoneEnabled && s.area.meetingPoint && (s.phase==='LOBBY' || s.phase==='FINISHED' || (me && me.found))){
    let txt='Zona de reunión: '+esc(s.area.meetingLabel||'Zona de reunión');
    if(myPos){
      const dm=distM(myPos,s.area.meetingPoint);
      txt+=dm<=s.area.meetingRadiusMeters?' · ¡Ya estás en la zona!':' · A '+Math.round(dm)+' m';
    }
    mb.textContent=txt;
    mb.classList.remove('hide');
  }else{
    mb.classList.add('hide');
  }
  document.getElementById('foundBtn').classList.toggle('hide', !me||me.role!=='HIDER'||me.found||s.phase==='LOBBY'||s.phase==='FINISHED');
  const ab=document.getElementById('alarmBtn');
  const unlockLeft=Math.max(0,(s.rules.soundPowerUpUnlockAfterSeconds||0)-(s.seekingElapsedSeconds||0));
  const showAlarm=me&&me.role==='HUNTER'&&s.rules.soundPowerUpEnabled&&s.phase==='SEEKING'&&s.rules.soundPowerUpUsesPerHunter>0;
  ab.classList.toggle('hide', !showAlarm);
  if(showAlarm){
    if(unlockLeft>0){ab.disabled=true;ab.textContent='Alarma disponible en '+fmt(unlockLeft);}
    else if(me.powerUpUsesLeft<=0){ab.disabled=true;ab.textContent='Alarma sin usos';}
    else{ab.disabled=false;ab.textContent='Activar Alarma Sonora ('+me.powerUpUsesLeft+')';}
  }
  document.getElementById('playersCard').innerHTML='<b>Participantes ('+s.players.length+')</b>'+s.players.map(function(p){
    var role=p.role==='HUNTER'?'Cazador':'Escondido';
    var col=p.found?'#FF4F5E':((p.outOfZone||p.separatedFromHunters)?'#FFB020':'#3DF59F');
    var st=p.found?'Encontrado':(p.separatedFromHunters?'Separado':(p.outOfZone?'Fuera de zona':'En juego'));
    return '<div class="row"><span>'+esc(p.name)+' <small style="color:#93A8B8">'+role+'</small></span><span style="color:'+col+'">'+st+'</span></div>';
  }).join('');
  drawRadar(s);
}
function drawRadar(s){
  const c=document.getElementById('radar'),ctx=c.getContext('2d'),w=c.width,h=c.height;
  ctx.clearRect(0,0,w,h);
  ctx.fillStyle='#091015';ctx.fillRect(0,0,w,h);
  const cx=w/2,cy=h/2,R=Math.min(w,h)*0.4;
  ctx.strokeStyle='#1E3240';ctx.lineWidth=1;
  [0.33,0.66,1].forEach(f=>{ctx.beginPath();ctx.arc(cx,cy,R*f,0,Math.PI*2);ctx.stroke();});
  const origin=s.area.center||{lat:40.4168,lng:-3.7038};
  const scale=R/Math.max(80,(s.area.initialRadiusMeters||350)*1.15);
  function proj(pt){const dx=(pt.lng-origin.lng)*111320*Math.cos(origin.lat*Math.PI/180);const dy=(pt.lat-origin.lat)*111320;return [cx+dx*scale,cy-dy*scale];}
  if(s.area.type==='CIRCLE'){
    const cur=(s.area.initialRadiusMeters+(Math.min(s.area.finalRadiusMeters,s.area.initialRadiusMeters)-s.area.initialRadiusMeters)*(s.area.shrinkEnabled?s.shrinkProgress:0))*scale;
    ctx.strokeStyle='#3DF59F';ctx.lineWidth=2.5;ctx.beginPath();ctx.arc(cx,cy,cur,0,Math.PI*2);ctx.stroke();
  }else if(s.area.type==='CUSTOM'&&s.area.polygon&&s.area.polygon.length>=3){
    ctx.strokeStyle='#3DF59F';ctx.lineWidth=2.5;ctx.beginPath();
    s.area.polygon.forEach((pt,i)=>{const [x,y]=proj(pt);if(i===0)ctx.moveTo(x,y);else ctx.lineTo(x,y);});
    ctx.closePath();ctx.stroke();
  }
  if(s.area.meetingZoneEnabled && s.area.meetingPoint){
    const [mx,my]=proj(s.area.meetingPoint);
    const mr=Math.max(10,(s.area.meetingRadiusMeters||30)*scale);
    ctx.fillStyle='#38BDF833';ctx.beginPath();ctx.arc(mx,my,mr,0,Math.PI*2);ctx.fill();
    ctx.strokeStyle='#38BDF8';ctx.lineWidth=2;ctx.beginPath();ctx.arc(mx,my,mr,0,Math.PI*2);ctx.stroke();
    ctx.fillStyle='#38BDF8';ctx.font='10px system-ui';ctx.fillText('REUNIÓN',mx-20,my-mr-4);
  }
  s.players.forEach(p=>{
    if(!p.location||p.locationHidden)return;
    const [x,y]=proj(p.location);
    ctx.fillStyle=p.found?'#6D808E':(p.role==='HUNTER'?'#FF4F5E':'#3DF59F');
    ctx.beginPath();ctx.arc(x,y,6,0,Math.PI*2);ctx.fill();
    ctx.fillStyle='#EBF4F6';ctx.font='11px system-ui';ctx.fillText(p.name,x+8,y+4);
  });
}
</script>
</body>
</html>
""".trimIndent()
    }
}
