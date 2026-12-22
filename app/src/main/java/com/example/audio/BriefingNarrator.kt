package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "BriefingNarrator"
private const val PRIMARY_TTS_MODEL = "gemini-3.8-flash-tts"
private const val FALLBACK_TTS_MODEL = "gemini-3.8-flash-lite-tts"
private const val HUGO_VOICE_ID = "Puck"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val DEFAULT_PCM_SAMPLE_RATE = 24_000

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val RATE_REGEX = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE)
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

/**
 * Natural Spanish voice narrator locked to Hugo ("Puck") powered by Firebase AI Logic (Gemini TTS),
 * with disk caching, next-scene prefetching, synchronized MediaPlayer progress, queued live match
 * announcements, and split-timeout failover across TTS models.
 */
class BriefingNarrator(
    context: Context,
    private val scope: CoroutineScope,
    private val onUtteranceFinished: (utteranceId: String) -> Unit
) {
    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, "briefing_tts").apply { mkdirs() }
    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()
    private val inFlightFiles = ConcurrentHashMap<String, File>()
    private val announcementQueue = ArrayDeque<String>()

    private var mediaPlayer: MediaPlayer? = null
    private var currentUtteranceId: String? = null
    private var currentJob: Job? = null
    private var prefetchJob: Job? = null
    private var progressJob: Job? = null
    private var isPaused = false
    private var isReleased = false
    private var isAnnouncementMode = false

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress: StateFlow<Float> = _playbackProgress.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun clearError() {
        _errorMessage.value = null
    }

    @OptIn(PublicPreviewAPI::class)
    private fun getModel(modelName: String): GenerativeModel {
        return modelCache.getOrPut(modelName) {
            Firebase.ai.generativeModel(
                modelName = modelName,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(
                        voice = Voice(HUGO_VOICE_ID),
                        languageCode = "es-ES"
                    )
                }
            )
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private fun buildCacheFile(text: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${PRIMARY_TTS_MODEL}|v2_hugo_clean|$text".toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return File(cacheDir, "tts_hugo_$digest.wav")
    }

    private suspend fun synthesizeToCache(text: String): File {
        val cleanText = text.trim()
        val target = buildCacheFile(cleanText)
        if (target.exists() && target.length() > 100L) {
            return target
        }
        inFlightFiles[target.absolutePath]?.let {
            var waited = 0L
            while (inFlightFiles.containsKey(target.absolutePath) && waited < 25_000L) {
                delay(120L)
                waited += 120L
                if (target.exists() && target.length() > 100L) return target
            }
        }
        if (target.exists() && target.length() > 100L) return target

        inFlightFiles[target.absolutePath] = target
        try {
            // IMPORTANT: Send ONLY the exact Spanish text to read aloud (no meta-instructions).
            val response = try {
                withTimeout(PRIMARY_TIMEOUT_MS) {
                    getModel(PRIMARY_TTS_MODEL).generateContent(cleanText)
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Primary TTS model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    getModel(FALLBACK_TTS_MODEL).generateContent(cleanText)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransientAiFailure(e)) throw e
                Log.w(TAG, "Primary TTS model hit transient failure; falling back", e)
                withTimeout(FALLBACK_TIMEOUT_MS) {
                    getModel(FALLBACK_TTS_MODEL).generateContent(cleanText)
                }
            }

            val audioParts = response.candidates.firstOrNull()
                ?.content?.parts
                ?.filterIsInstance<InlineDataPart>()
                .orEmpty()
                .filter { it.inlineData.isNotEmpty() }

            if (audioParts.isEmpty()) {
                throw IllegalStateException("La síntesis de voz no devolvió audio.")
            }

            val wavBytes = combineAudioPartsToWav(audioParts)
            withContext(Dispatchers.IO) {
                val tmp = File(cacheDir, "${target.name}.tmp")
                tmp.writeBytes(wavBytes)
                tmp.renameTo(target)
                pruneAudioCache()
            }
            return target
        } finally {
            inFlightFiles.remove(target.absolutePath)
        }
    }

    private fun pruneAudioCache(maxFiles: Int = 48) {
        runCatching {
            val files = cacheDir.listFiles { f -> f.isFile && f.extension == "wav" } ?: return
            if (files.size <= maxFiles) return
            files.sortedBy { it.lastModified() }
                .take(files.size - maxFiles)
                .forEach { it.delete() }
        }
    }

    private fun combineAudioPartsToWav(parts: List<InlineDataPart>): ByteArray {
        val first = parts.first()
        val firstBytes = first.inlineData
        val firstMime = first.mimeType.lowercase()
        val hasRiffHeader = firstBytes.size >= 4 &&
            firstBytes[0] == 'R'.code.toByte() &&
            firstBytes[1] == 'I'.code.toByte() &&
            firstBytes[2] == 'F'.code.toByte() &&
            firstBytes[3] == 'F'.code.toByte()

        if (parts.size == 1 && (hasRiffHeader || firstMime.contains("wav") || firstMime.contains("mp3") || firstMime.contains("mpeg"))) {
            return firstBytes
        }

        val sampleRate = RATE_REGEX.find(firstMime)?.groupValues?.get(1)?.toIntOrNull()
            ?: DEFAULT_PCM_SAMPLE_RATE
        val pcmOut = ByteArrayOutputStream()
        parts.forEach { part ->
            val data = part.inlineData
            val isPartWav = data.size > 44 &&
                data[0] == 'R'.code.toByte() &&
                data[1] == 'I'.code.toByte() &&
                data[2] == 'F'.code.toByte() &&
                data[3] == 'F'.code.toByte()
            if (isPartWav) {
                pcmOut.write(data, 44, data.size - 44)
            } else {
                pcmOut.write(data)
            }
        }
        return wrapPcmAsWav(pcmOut.toByteArray(), sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
    }

    private fun wrapPcmAsWav(
        pcm: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalDataLen = pcm.size + 36
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte()); put('I'.code.toByte()); put('F'.code.toByte()); put('F'.code.toByte())
            putInt(totalDataLen)
            put('W'.code.toByte()); put('A'.code.toByte()); put('V'.code.toByte()); put('E'.code.toByte())
            put('f'.code.toByte()); put('m'.code.toByte()); put('t'.code.toByte()); put(' '.code.toByte())
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put('d'.code.toByte()); put('a'.code.toByte()); put('t'.code.toByte()); put('a'.code.toByte())
            putInt(pcm.size)
        }.array()
        return ByteArray(44 + pcm.size).apply {
            System.arraycopy(header, 0, this, 0, 44)
            System.arraycopy(pcm, 0, this, 44, pcm.size)
        }
    }

    fun prefetch(text: String) {
        if (isReleased || text.isBlank()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            try {
                synthesizeToCache(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Prefetch TTS failed", e)
            }
        }
    }

    /**
     * Queue-safe live match announcement spoken by Hugo (captures, radar reveals, power-ups, victory/defeat).
     */
    fun announce(text: String) {
        if (isReleased || text.isBlank()) return
        val clean = text.trim()
        synchronized(announcementQueue) {
            if (announcementQueue.size >= 4) {
                announcementQueue.pollFirst()
            }
            if (_isSpeaking.value || _isLoading.value) {
                announcementQueue.addLast(clean)
                return
            }
        }
        isAnnouncementMode = true
        playTransitionChime(isFinal = false)
        speak(utteranceId = "evt_${System.currentTimeMillis()}", text = clean)
    }

    private fun drainNextAnnouncementIfAny() {
        val next = synchronized(announcementQueue) { announcementQueue.pollFirst() } ?: return
        if (isReleased) return
        isAnnouncementMode = true
        speak(utteranceId = "evt_${System.currentTimeMillis()}", text = next)
    }

    fun speak(utteranceId: String, text: String) {
        if (isReleased) return
        if (isPaused && currentUtteranceId == utteranceId && mediaPlayer != null) {
            runCatching {
                mediaPlayer?.start()
                isPaused = false
                _isSpeaking.value = true
                startProgressLoop()
            }
            return
        }

        stopPlaybackAndJob()
        currentUtteranceId = utteranceId
        _errorMessage.value = null
        _playbackProgress.value = 0f

        currentJob = scope.launch {
            try {
                val cached = buildCacheFile(text.trim())
                val alreadyCached = cached.exists() && cached.length() > 100L
                if (!alreadyCached) _isLoading.value = true

                val audioFile = withContext(Dispatchers.IO) {
                    synthesizeToCache(text)
                }
                if (isReleased || currentUtteranceId != utteranceId) return@launch
                _isLoading.value = false
                playWavFile(utteranceId, audioFile)
            } catch (e: TimeoutCancellationException) {
                _isLoading.value = false
                _isSpeaking.value = false
                Log.e(TAG, "TTS timed out after fallback attempt", e)
                _errorMessage.value = "La voz de Hugo tardó demasiado en responder. Pulsa reintentar."
                if (isAnnouncementMode) {
                    isAnnouncementMode = false
                    drainNextAnnouncementIfAny()
                }
            } catch (e: CancellationException) {
                _isLoading.value = false
                throw e
            } catch (e: Exception) {
                _isLoading.value = false
                _isSpeaking.value = false
                Log.e(TAG, "Natural TTS synthesis failed", e)
                _errorMessage.value = "No se pudo generar la voz de Hugo. Revisa tu conexión e inténtalo de nuevo."
                if (isAnnouncementMode) {
                    isAnnouncementMode = false
                    drainNextAnnouncementIfAny()
                }
            }
        }
    }

    private fun playWavFile(utteranceId: String, file: File) {
        releasePlayerOnly()
        val player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setDataSource(file.absolutePath)
            setOnCompletionListener {
                if (currentUtteranceId == utteranceId && !isReleased) {
                    _isSpeaking.value = false
                    _playbackProgress.value = 1f
                    isPaused = false
                    stopProgressLoop()
                    val wasAnnouncement = isAnnouncementMode
                    isAnnouncementMode = false
                    onUtteranceFinished(utteranceId)
                    if (wasAnnouncement) {
                        drainNextAnnouncementIfAny()
                    }
                }
            }
            setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                _isSpeaking.value = false
                stopProgressLoop()
                _errorMessage.value = "Error al reproducir el audio del narrador."
                if (isAnnouncementMode) {
                    isAnnouncementMode = false
                    drainNextAnnouncementIfAny()
                }
                true
            }
            prepare()
            start()
        }
        mediaPlayer = player
        isPaused = false
        _isSpeaking.value = true
        startProgressLoop()
    }

    private fun startProgressLoop() {
        stopProgressLoop()
        progressJob = scope.launch {
            var lastEmitted = -1f
            while (!isReleased && _isSpeaking.value) {
                val player = mediaPlayer
                if (player != null) {
                    val dur = runCatching { player.duration }.getOrDefault(0)
                    val pos = runCatching { player.currentPosition }.getOrDefault(0)
                    if (dur > 0) {
                        val next = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                        if (kotlin.math.abs(next - lastEmitted) >= 0.008f || next >= 0.999f) {
                            lastEmitted = next
                            _playbackProgress.value = next
                        }
                    }
                }
                delay(100L)
            }
        }
    }

    private fun stopProgressLoop() {
        progressJob?.cancel()
        progressJob = null
    }

    fun pause() {
        currentJob?.cancel()
        currentJob = null
        _isLoading.value = false
        val player = mediaPlayer
        if (player != null && runCatching { player.isPlaying }.getOrDefault(false)) {
            runCatching { player.pause() }
            isPaused = true
        }
        _isSpeaking.value = false
        stopProgressLoop()
    }

    fun stop() {
        synchronized(announcementQueue) { announcementQueue.clear() }
        isAnnouncementMode = false
        stopPlaybackAndJob()
        currentUtteranceId = null
        _playbackProgress.value = 0f
    }

    private fun stopPlaybackAndJob() {
        currentJob?.cancel()
        currentJob = null
        isPaused = false
        _isLoading.value = false
        _isSpeaking.value = false
        stopProgressLoop()
        releasePlayerOnly()
    }

    private fun releasePlayerOnly() {
        val player = mediaPlayer
        mediaPlayer = null
        if (player != null) {
            runCatching {
                if (player.isPlaying) player.stop()
            }
            runCatching { player.release() }
        }
    }

    fun playTransitionChime(isFinal: Boolean = false) {
        if (isReleased) return
        runCatching {
            val tone = if (isFinal) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 38)
            tg.startTone(tone, if (isFinal) 140 else 75)
            scope.launch {
                delay(240L)
                runCatching { tg.release() }
            }
        }
    }

    fun release() {
        isReleased = true
        prefetchJob?.cancel()
        prefetchJob = null
        synchronized(announcementQueue) { announcementQueue.clear() }
        stopPlaybackAndJob()
        currentUtteranceId = null
    }
}
