package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.util.Log
import com.example.model.ChatChannel
import com.example.model.PlayerRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

data class ActiveSpeaker(
    val senderId: String,
    val senderName: String,
    val senderRole: PlayerRole,
    val channel: ChatChannel,
    val lastPacketMs: Long
)

private data class ClientEndpoint(
    val address: InetAddress,
    val port: Int,
    var role: PlayerRole,
    var lastSeenMs: Long
)

private data class WalkiePacket(
    val type: Byte,
    val channel: ChatChannel,
    val role: PlayerRole,
    val senderId: String,
    val senderName: String,
    val seq: Int,
    val pcm: ByteArray
)

class WalkieTalkieEngine(
    private val scope: CoroutineScope,
    private val resolvePlayerRole: (String) -> PlayerRole?
) {
    private var socket: DatagramSocket? = null
    private var recvJob: Job? = null
    private var heartbeatJob: Job? = null
    private var recordJob: Job? = null
    private var speakerExpiryJob: Job? = null

    private var audioTrack: AudioTrack? = null
    private var audioRecord: AudioRecord? = null
    private val isRecordingFlag = AtomicBoolean(false)
    private val seqCounter = AtomicInteger(0)

    private var isHostMode = false
    private var hostAddress: InetAddress? = null
    private var hostPort: Int = WALKIE_PORT
    private var myId: String = ""
    private var myName: String = ""
    private var myRole: PlayerRole = PlayerRole.HIDER
    private var currentTxChannel: ChatChannel = ChatChannel.GENERAL

    private val hostClients = ConcurrentHashMap<String, ClientEndpoint>()
    private val floorLock = Any()
    private val floorHolders = mutableMapOf<String, Triple<String, Long, PlayerRole>>() // key -> (senderId, lastMs, role)

    @Volatile
    private var playbackVolume: Float = DEFAULT_VOLUME

    private val _isTransmitting = MutableStateFlow(false)
    val isTransmitting: StateFlow<Boolean> = _isTransmitting.asStateFlow()

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel.asStateFlow()

    private val _activeSpeaker = MutableStateFlow<ActiveSpeaker?>(null)
    val activeSpeaker: StateFlow<ActiveSpeaker?> = _activeSpeaker.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    fun setVolume(volume: Float) {
        playbackVolume = volume.coerceIn(0f, MAX_VOLUME)
    }

    private fun floorKey(channel: ChatChannel, role: PlayerRole): String =
        if (channel == ChatChannel.GENERAL) "GENERAL" else "TEAM_${role.name}"

    private fun tryClaimFloor(channel: ChatChannel, role: PlayerRole, senderId: String, now: Long): Boolean {
        val key = floorKey(channel, role)
        synchronized(floorLock) {
            val cur = floorHolders[key]
            if (cur == null || cur.first == senderId || (now - cur.second) > FLOOR_TIMEOUT_MS) {
                floorHolders[key] = Triple(senderId, now, role)
                return true
            }
            return false
        }
    }

    private fun releaseFloor(channel: ChatChannel, role: PlayerRole, senderId: String) {
        val key = floorKey(channel, role)
        synchronized(floorLock) {
            if (floorHolders[key]?.first == senderId) {
                floorHolders.remove(key)
            }
        }
    }

    fun startAsHost(playerId: String, playerName: String, role: PlayerRole) {
        stop()
        isHostMode = true
        myId = playerId
        myName = playerName
        myRole = role
        scope.launch(Dispatchers.IO) {
            try {
                val sock = DatagramSocket(WALKIE_PORT).apply {
                    reuseAddress = true
                    soTimeout = 500
                    receiveBufferSize = 65536
                    sendBufferSize = 65536
                }
                socket = sock
                initAudioTrack()
                _isReady.value = true
                startReceiveLoop(sock)
                startSpeakerExpiryLoop()
                Log.i(TAG, "Walkie-talkie host listening on UDP $WALKIE_PORT")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start walkie-talkie host: ${e.message}")
            }
        }
    }

    fun startAsClient(hostIp: String, playerId: String, playerName: String, role: PlayerRole) {
        stop()
        isHostMode = false
        myId = playerId
        myName = playerName
        myRole = role
        hostPort = WALKIE_PORT
        scope.launch(Dispatchers.IO) {
            try {
                hostAddress = InetAddress.getByName(hostIp)
                val sock = DatagramSocket().apply {
                    reuseAddress = true
                    soTimeout = 500
                    receiveBufferSize = 65536
                    sendBufferSize = 65536
                }
                socket = sock
                initAudioTrack()
                _isReady.value = true
                startReceiveLoop(sock)
                startClientHeartbeatLoop(sock)
                startSpeakerExpiryLoop()
                Log.i(TAG, "Walkie-talkie client ready -> $hostIp:$WALKIE_PORT")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start walkie-talkie client: ${e.message}")
            }
        }
    }

    fun updateIdentity(playerId: String, playerName: String, role: PlayerRole) {
        myId = playerId
        myName = playerName
        myRole = role
    }

    @SuppressLint("MissingPermission")
    fun startTransmitting(channel: ChatChannel): Boolean {
        if (!_isReady.value || isRecordingFlag.get()) return false
        val sock = socket ?: return false
        val currentSpk = _activeSpeaker.value
        val myEffectiveRole = resolvePlayerRole(myId) ?: myRole
        if (currentSpk != null && currentSpk.senderId != myId &&
            currentSpk.channel == channel &&
            (channel == ChatChannel.GENERAL || currentSpk.senderRole == myEffectiveRole) &&
            (System.currentTimeMillis() - currentSpk.lastPacketMs) <= FLOOR_TIMEOUT_MS
        ) {
            return false
        }
        currentTxChannel = channel
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return false
            val recBufSize = maxOf(minBuf, CHUNK_BYTES * 4)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recBufSize
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            audioRecord = rec
            rec.startRecording()
            isRecordingFlag.set(true)
            _isTransmitting.value = true
            playChirp(start = true)

            recordJob?.cancel()
            recordJob = scope.launch(Dispatchers.IO) {
                val buf = ByteArray(CHUNK_BYTES)
                while (isActive && isRecordingFlag.get()) {
                    val read = rec.read(buf, 0, buf.size)
                    if (read > 0) {
                        val pcm = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                        _micLevel.value = computeRmsLevel(pcm)
                        val pktRole = resolvePlayerRole(myId) ?: myRole
                        val packetBytes = encodePacket(
                            type = TYPE_AUDIO,
                            channel = currentTxChannel,
                            role = pktRole,
                            senderId = myId,
                            senderName = myName,
                            seq = seqCounter.incrementAndGet(),
                            pcm = pcm
                        )
                        if (isHostMode) {
                            if (tryClaimFloor(currentTxChannel, pktRole, myId, System.currentTimeMillis())) {
                                relayFromHost(
                                    rawBytes = packetBytes,
                                    senderId = myId,
                                    channel = currentTxChannel,
                                    senderRole = pktRole
                                )
                            }
                        } else {
                            val addr = hostAddress
                            if (addr != null) {
                                runCatching {
                                    sock.send(DatagramPacket(packetBytes, packetBytes.size, addr, hostPort))
                                }
                            }
                        }
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error starting live PTT: ${e.message}")
            stopTransmitting()
            false
        }
    }

    fun stopTransmitting() {
        val wasTx = isRecordingFlag.getAndSet(false)
        _isTransmitting.value = false
        _micLevel.value = 0f
        recordJob?.cancel()
        recordJob = null
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        if (wasTx) {
            playChirp(start = false)
            sendReleaseSignal()
        }
    }

    private fun sendReleaseSignal() {
        val sock = socket ?: return
        scope.launch(Dispatchers.IO) {
            val pktRole = resolvePlayerRole(myId) ?: myRole
            val bytes = encodePacket(
                type = TYPE_RELEASE,
                channel = currentTxChannel,
                role = pktRole,
                senderId = myId,
                senderName = myName,
                seq = seqCounter.incrementAndGet(),
                pcm = ByteArray(0)
            )
            if (isHostMode) {
                releaseFloor(currentTxChannel, pktRole, myId)
                relayFromHost(bytes, myId, currentTxChannel, pktRole)
            } else {
                val addr = hostAddress ?: return@launch
                runCatching { sock.send(DatagramPacket(bytes, bytes.size, addr, hostPort)) }
            }
        }
    }

    private fun initAudioTrack() {
        releaseAudioTrack()
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = maxOf(minBuf, CHUNK_BYTES * 6)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track
    }

    private fun releaseAudioTrack() {
        val t = audioTrack
        audioTrack = null
        if (t != null) {
            runCatching { t.stop() }
            runCatching { t.release() }
        }
    }

    private fun startReceiveLoop(sock: DatagramSocket) {
        recvJob?.cancel()
        recvJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(2048)
            while (isActive && !sock.isClosed) {
                try {
                    val dp = DatagramPacket(buf, buf.size)
                    sock.receive(dp)
                    val pkt = decodePacket(dp.data, dp.length) ?: continue

                    if (isHostMode) {
                        val verifiedRole = resolvePlayerRole(pkt.senderId) ?: pkt.role
                        if (pkt.senderId.isNotBlank() && pkt.senderId != myId) {
                            hostClients[pkt.senderId] = ClientEndpoint(
                                address = dp.address,
                                port = dp.port,
                                role = verifiedRole,
                                lastSeenMs = System.currentTimeMillis()
                            )
                        }
                        if (pkt.type == TYPE_HEARTBEAT) continue

                        val now = System.currentTimeMillis()
                        if (pkt.type == TYPE_RELEASE) {
                            releaseFloor(pkt.channel, verifiedRole, pkt.senderId)
                        } else if (pkt.type == TYPE_AUDIO) {
                            // Strictly one speaker at a time per channel
                            if (!tryClaimFloor(pkt.channel, verifiedRole, pkt.senderId, now)) {
                                continue
                            }
                        }

                        // Relay to all eligible other endpoints using server-verified role
                        val relayed = if (verifiedRole != pkt.role) {
                            encodePacket(pkt.type, pkt.channel, verifiedRole, pkt.senderId, pkt.senderName, pkt.seq, pkt.pcm)
                        } else {
                            dp.data.copyOf(dp.length)
                        }
                        relayFromHost(relayed, pkt.senderId, pkt.channel, verifiedRole)

                        // Play locally on host if allowed by channel
                        val hostRole = resolvePlayerRole(myId) ?: myRole
                        val allowed = pkt.senderId != myId &&
                            (pkt.channel == ChatChannel.GENERAL || verifiedRole == hostRole)
                        if (allowed) {
                            handleIncomingLivePacket(pkt.copy(role = verifiedRole))
                        }
                    } else {
                        if (pkt.senderId == myId) continue
                        handleIncomingLivePacket(pkt)
                    }
                } catch (_: SocketTimeoutException) {
                    // Loop keeps checking isActive
                } catch (_: Exception) {
                    if (sock.isClosed) break
                }
            }
        }
    }

    private fun relayFromHost(rawBytes: ByteArray, senderId: String, channel: ChatChannel, senderRole: PlayerRole) {
        val sock = socket ?: return
        val now = System.currentTimeMillis()
        hostClients.entries.removeIf { now - it.value.lastSeenMs > 25_000L }
        for ((targetId, ep) in hostClients) {
            if (targetId == senderId) continue
            val currentTargetRole = resolvePlayerRole(targetId) ?: ep.role
            ep.role = currentTargetRole
            val allowed = channel == ChatChannel.GENERAL || currentTargetRole == senderRole
            if (allowed) {
                runCatching {
                    sock.send(DatagramPacket(rawBytes, rawBytes.size, ep.address, ep.port))
                }
            }
        }
    }

    private fun handleIncomingLivePacket(pkt: WalkiePacket) {
        if (pkt.type == TYPE_RELEASE) {
            releaseFloor(pkt.channel, pkt.role, pkt.senderId)
            val cur = _activeSpeaker.value
            if (cur?.senderId == pkt.senderId) {
                _activeSpeaker.value = null
            }
            return
        }
        if (pkt.type != TYPE_AUDIO || pkt.pcm.isEmpty()) return

        val prev = _activeSpeaker.value
        val now = System.currentTimeMillis()
        // Drop overlapping audio from a second speaker on the same channel
        if (prev != null && prev.senderId != pkt.senderId &&
            prev.channel == pkt.channel &&
            (now - prev.lastPacketMs) <= FLOOR_TIMEOUT_MS
        ) {
            return
        }
        if (prev?.senderId != pkt.senderId) {
            playChirp(start = true)
        }
        _activeSpeaker.value = ActiveSpeaker(
            senderId = pkt.senderId,
            senderName = pkt.senderName,
            senderRole = pkt.role,
            channel = pkt.channel,
            lastPacketMs = now
        )

        // Do not feed playback while user is speaking on PTT to minimize acoustic echo
        if (!isRecordingFlag.get()) {
            val vol = playbackVolume
            if (vol <= 0.01f) return
            val track = audioTrack
            if (track != null && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                val scaled = scalePcm16(pkt.pcm, vol)
                runCatching {
                    track.write(scaled, 0, scaled.size)
                }
            }
        }
    }

    private fun scalePcm16(pcm: ByteArray, gain: Float): ByteArray {
        val g = gain.coerceIn(0f, MAX_VOLUME)
        if (kotlin.math.abs(g - 1f) < 0.02f) return pcm
        val out = ByteArray(pcm.size)
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val scaled = (sample * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = (scaled and 0xFF).toByte()
            out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private fun startClientHeartbeatLoop(sock: DatagramSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && !sock.isClosed) {
                val addr = hostAddress
                if (addr != null && myId.isNotBlank()) {
                    val pktRole = resolvePlayerRole(myId) ?: myRole
                    val hb = encodePacket(
                        type = TYPE_HEARTBEAT,
                        channel = ChatChannel.GENERAL,
                        role = pktRole,
                        senderId = myId,
                        senderName = myName,
                        seq = 0,
                        pcm = ByteArray(0)
                    )
                    runCatching {
                        sock.send(DatagramPacket(hb, hb.size, addr, hostPort))
                    }
                }
                delay(2500L)
            }
        }
    }

    private fun startSpeakerExpiryLoop() {
        speakerExpiryJob?.cancel()
        speakerExpiryJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val cur = _activeSpeaker.value
                if (cur != null && System.currentTimeMillis() - cur.lastPacketMs > 750L) {
                    _activeSpeaker.value = null
                }
                delay(250L)
            }
        }
    }

    private fun encodePacket(
        type: Byte,
        channel: ChatChannel,
        role: PlayerRole,
        senderId: String,
        senderName: String,
        seq: Int,
        pcm: ByteArray
    ): ByteArray {
        val idBytes = senderId.toByteArray(StandardCharsets.UTF_8).take(32).toByteArray()
        val nameBytes = senderName.toByteArray(StandardCharsets.UTF_8).take(24).toByteArray()
        val out = ByteArrayOutputStream(16 + idBytes.size + nameBytes.size + pcm.size)
        val dos = DataOutputStream(out)
        dos.writeByte('E'.code)
        dos.writeByte('G'.code)
        dos.writeByte('W'.code)
        dos.writeByte('T'.code)
        dos.writeByte(VERSION.toInt())
        dos.writeByte(type.toInt())
        dos.writeByte(if (channel == ChatChannel.GENERAL) 0 else 1)
        dos.writeByte(if (role == PlayerRole.HIDER) 0 else 1)
        dos.writeByte(idBytes.size)
        dos.write(idBytes)
        dos.writeByte(nameBytes.size)
        dos.write(nameBytes)
        dos.writeInt(seq)
        if (pcm.isNotEmpty()) dos.write(pcm)
        return out.toByteArray()
    }

    private fun decodePacket(data: ByteArray, length: Int): WalkiePacket? {
        if (length < 14) return null
        return try {
            val dis = DataInputStream(ByteArrayInputStream(data, 0, length))
            if (dis.readByte() != 'E'.code.toByte() ||
                dis.readByte() != 'G'.code.toByte() ||
                dis.readByte() != 'W'.code.toByte() ||
                dis.readByte() != 'T'.code.toByte()
            ) return null
            if (dis.readByte() != VERSION) return null
            val type = dis.readByte()
            val channel = if (dis.readByte().toInt() == 0) ChatChannel.GENERAL else ChatChannel.TEAM
            val role = if (dis.readByte().toInt() == 0) PlayerRole.HIDER else PlayerRole.HUNTER
            val idLen = dis.readUnsignedByte().coerceAtMost(32)
            val idBytes = ByteArray(idLen)
            dis.readFully(idBytes)
            val nameLen = dis.readUnsignedByte().coerceAtMost(24)
            val nameBytes = ByteArray(nameLen)
            dis.readFully(nameBytes)
            val seq = dis.readInt()
            val remaining = dis.available()
            val pcm = if (remaining > 0) {
                ByteArray(remaining).also { dis.readFully(it) }
            } else ByteArray(0)
            WalkiePacket(
                type = type,
                channel = channel,
                role = role,
                senderId = String(idBytes, StandardCharsets.UTF_8),
                senderName = String(nameBytes, StandardCharsets.UTF_8),
                seq = seq,
                pcm = pcm
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun computeRmsLevel(pcm: ByteArray): Float {
        if (pcm.size < 2) return 0f
        var sumSq = 0.0
        val count = pcm.size / 2
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / count)
        return (rms * 4.0).toFloat().coerceIn(0f, 1f)
    }

    private fun playChirp(start: Boolean) {
        val vol = playbackVolume
        if (vol <= 0.01f) return
        val toneVol = (25f + vol * 35f).toInt().coerceIn(0, 100)
        scope.launch(Dispatchers.IO) {
            runCatching {
                val tg = ToneGenerator(AudioManager.STREAM_MUSIC, toneVol)
                tg.startTone(if (start) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_ACK, 55)
                delay(120L)
                tg.release()
            }
        }
    }

    fun stop() {
        stopTransmitting()
        _isReady.value = false
        _activeSpeaker.value = null
        synchronized(floorLock) { floorHolders.clear() }
        recvJob?.cancel()
        recvJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        speakerExpiryJob?.cancel()
        speakerExpiryJob = null
        hostClients.clear()
        runCatching { socket?.close() }
        socket = null
        releaseAudioTrack()
    }

    companion object {
        private const val TAG = "WalkieTalkie"
        const val WALKIE_PORT = 8767
        const val DEFAULT_VOLUME = 1.5f
        const val MAX_VOLUME = 2.0f
        private const val FLOOR_TIMEOUT_MS = 750L
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_BYTES = 640 // 20 ms of 16kHz 16-bit mono PCM
        private const val VERSION: Byte = 1
        private const val TYPE_AUDIO: Byte = 1
        private const val TYPE_HEARTBEAT: Byte = 2
        private const val TYPE_RELEASE: Byte = 3
    }
}
