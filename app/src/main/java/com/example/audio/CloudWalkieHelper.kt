package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.util.Base64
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
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

data class CloudVoiceBurstItem(
    val id: String,
    val senderId: String,
    val senderName: String,
    val senderRole: PlayerRole,
    val channel: ChatChannel,
    val audioBase64: String,
    val durationMs: Int
)

/**
 * Cloud push-to-talk walkie-talkie over Firestore audio bursts (AAC .m4a 16kHz / 24kbps).
 * Works across unlimited distance over 4G/5G or different Wi-Fi networks (e.g. a whole mall).
 * Flushes compact ~2.2s segments automatically while held down so listeners hear near-live speech.
 */
class CloudWalkieHelper(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onBurstReady: (channel: ChatChannel, audioBase64: String, durationMs: Int) -> Unit
) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var chunkStartMs: Long = 0L
    private var activeChannel: ChatChannel = ChatChannel.GENERAL
    private var meterJob: Job? = null
    private var player: MediaPlayer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var currentPlayFile: File? = null
    private var playbackJob: Job? = null

    private val incomingQueue = ConcurrentLinkedQueue<CloudVoiceBurstItem>()

    private val _volume = MutableStateFlow(DEFAULT_VOLUME)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _isTransmitting = MutableStateFlow(false)
    val isTransmitting: StateFlow<Boolean> = _isTransmitting.asStateFlow()

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel.asStateFlow()

    private val _activeSpeaker = MutableStateFlow<ActiveSpeaker?>(null)
    val activeSpeaker: StateFlow<ActiveSpeaker?> = _activeSpeaker.asStateFlow()

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, MAX_VOLUME)
        _volume.value = clamped
        val mp = player
        val enhancer = loudnessEnhancer
        if (mp != null) {
            applyVolumeToPlayer(mp, enhancer, clamped)
        }
    }

    private fun applyVolumeToPlayer(mp: MediaPlayer, enhancer: LoudnessEnhancer?, volume: Float) {
        val clamped = volume.coerceIn(0f, MAX_VOLUME)
        val baseVol = clamped.coerceAtMost(1f)
        runCatching { mp.setVolume(baseVol, baseVol) }
        if (enhancer != null) {
            val boostMb = if (clamped > 1f) ((clamped - 1f) * MAX_BOOST_MB).toInt().coerceIn(0, MAX_BOOST_MB) else 0
            runCatching {
                enhancer.setTargetGain(boostMb)
                enhancer.enabled = boostMb > 0
            }
        }
    }

    fun startTransmitting(channel: ChatChannel): Boolean {
        if (_isTransmitting.value) return true
        // Half-duplex: stop any active playback when we take the floor
        playbackJob?.cancel()
        playbackJob = null
        incomingQueue.clear()
        stopCurrentPlayer()
        _activeSpeaker.value = null

        activeChannel = channel
        playChirp(ToneGenerator.TONE_PROP_BEEP, 80)
        return startChunkRecorder()
    }

    private fun startChunkRecorder(): Boolean {
        return try {
            val file = File(context.cacheDir, "cwt_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(16000)
            mr.setAudioEncodingBitRate(24000)
            mr.setAudioChannels(1)
            mr.setOutputFile(file.absolutePath)
            mr.setMaxDuration(CHUNK_MAX_MS + 500)
            mr.prepare()
            mr.start()

            recorder = mr
            currentFile = file
            chunkStartMs = System.currentTimeMillis()
            _isTransmitting.value = true

            meterJob?.cancel()
            meterJob = scope.launch {
                while (isActive && _isTransmitting.value) {
                    val elapsed = System.currentTimeMillis() - chunkStartMs
                    val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                    val nextLevel = (amp / 18000f).coerceIn(0.05f, 1f)
                    if (kotlin.math.abs(nextLevel - _micLevel.value) >= 0.04f) {
                        _micLevel.value = nextLevel
                    }

                    if (elapsed >= CHUNK_MAX_MS) {
                        // Seamlessly roll over and send chunk while user keeps holding PTT
                        flushCurrentChunk(restartNext = true)
                        return@launch
                    }
                    delay(90L)
                }
            }
            true
        } catch (_: Exception) {
            cleanupRecorder()
            _isTransmitting.value = false
            _micLevel.value = 0f
            false
        }
    }

    fun stopTransmitting() {
        if (!_isTransmitting.value) return
        _isTransmitting.value = false
        _micLevel.value = 0f
        meterJob?.cancel()
        meterJob = null
        flushCurrentChunk(restartNext = false)
        playChirp(ToneGenerator.TONE_PROP_ACK, 90)
    }

    private fun flushCurrentChunk(restartNext: Boolean) {
        val mr = recorder
        val file = currentFile
        val duration = (System.currentTimeMillis() - chunkStartMs).toInt().coerceAtLeast(100)
        val channel = activeChannel
        recorder = null
        currentFile = null

        scope.launch(Dispatchers.IO) {
            val encoded = try {
                if (mr != null) {
                    runCatching { mr.stop() }
                    runCatching { mr.release() }
                }
                if (file != null && file.exists() && file.length() in 128..MAX_BURST_BYTES) {
                    val bytes = file.readBytes()
                    Base64.encodeToString(bytes, Base64.NO_WRAP)
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            } finally {
                file?.delete()
            }

            if (encoded != null && encoded.length in 64..255_000) {
                withContext(Dispatchers.Main) {
                    onBurstReady(channel, encoded, duration.coerceIn(100, 14_500))
                }
            }
        }

        if (restartNext && _isTransmitting.value) {
            startChunkRecorder()
        }
    }

    private fun cleanupRecorder() {
        meterJob?.cancel()
        meterJob = null
        val mr = recorder
        val file = currentFile
        recorder = null
        currentFile = null
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.release() }
        }
        file?.delete()
    }

    fun enqueueIncomingBurst(item: CloudVoiceBurstItem) {
        // Strictly one-at-a-time: do not play incoming audio while user holds the floor
        if (_isTransmitting.value) return
        incomingQueue.add(item)
        if (playbackJob?.isActive != true) {
            drainPlaybackQueue()
        }
    }

    private fun drainPlaybackQueue() {
        playbackJob = scope.launch {
            while (isActive) {
                val next = incomingQueue.poll() ?: break
                _activeSpeaker.value = ActiveSpeaker(
                    senderId = next.senderId,
                    senderName = next.senderName,
                    senderRole = next.senderRole,
                    channel = next.channel,
                    lastPacketMs = System.currentTimeMillis()
                )
                playBurstAndAwait(next)
            }
            _activeSpeaker.value = null
        }
    }

    private suspend fun playBurstAndAwait(item: CloudVoiceBurstItem) {
        val file = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = Base64.decode(item.audioBase64, Base64.NO_WRAP)
                val out = File(context.cacheDir, "cwt_play_${item.id.filter { it.isLetterOrDigit() }}.m4a")
                out.writeBytes(bytes)
                out
            }.getOrNull()
        } ?: return

        currentPlayFile = file
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
            }
            val enhancer = runCatching {
                LoudnessEnhancer(mp.audioSessionId)
            }.getOrNull()
            loudnessEnhancer = enhancer
            player = mp
            applyVolumeToPlayer(mp, enhancer, _volume.value)
            mp.start()

            val maxWait = item.durationMs.coerceIn(400, 15_000) + 1200
            val startedAt = System.currentTimeMillis()
            while (player != null && runCatching { mp.isPlaying }.getOrDefault(false) &&
                System.currentTimeMillis() - startedAt < maxWait
            ) {
                delay(80L)
            }
        } catch (_: Exception) {
            // Skip corrupted chunk safely
        } finally {
            stopCurrentPlayer()
        }
    }

    private fun stopCurrentPlayer() {
        val enhancer = loudnessEnhancer
        loudnessEnhancer = null
        if (enhancer != null) {
            runCatching { enhancer.enabled = false }
            runCatching { enhancer.release() }
        }
        val mp = player
        player = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        currentPlayFile?.delete()
        currentPlayFile = null
    }

    private fun playChirp(tone: Int, durationMs: Int) {
        val vol = _volume.value
        if (vol <= 0.01f) return
        val toneVol = (25f + vol * 35f).toInt().coerceIn(0, 100)
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, toneVol)
            tg.startTone(tone, durationMs)
            scope.launch {
                delay(durationMs + 80L)
                runCatching { tg.release() }
            }
        }
    }

    fun release() {
        _isTransmitting.value = false
        _micLevel.value = 0f
        cleanupRecorder()
        playbackJob?.cancel()
        playbackJob = null
        incomingQueue.clear()
        stopCurrentPlayer()
        _activeSpeaker.value = null
    }

    companion object {
        const val DEFAULT_VOLUME = 1.5f
        const val MAX_VOLUME = 2.0f
        private const val MAX_BOOST_MB = 1500 // +15 dB boost at 200%
        private const val CHUNK_MAX_MS = 2200
        private const val MAX_BURST_BYTES = 180 * 1024
    }
}
