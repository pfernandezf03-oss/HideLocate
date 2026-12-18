package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class RecordedAudio(
    val bytes: ByteArray,
    val durationMs: Int,
    val mimeType: String = "audio/mp4"
)

class VoiceChatHelper(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentRecordFile: File? = null
    private var recordStartMs: Long = 0L
    private var recordTimerJob: Job? = null

    private var player: MediaPlayer? = null
    private var currentPlayFile: File? = null

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingElapsedMs = MutableStateFlow(0)
    val recordingElapsedMs: StateFlow<Int> = _recordingElapsedMs.asStateFlow()

    private val _playingMessageId = MutableStateFlow<String?>(null)
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    fun startRecording(scope: CoroutineScope, maxDurationMs: Int = MAX_DURATION_MS, onAutoStop: (RecordedAudio) -> Unit): Boolean {
        if (_isRecording.value) return false
        stopPlayback()
        return try {
            val outFile = File(context.cacheDir, "vc_rec_${System.currentTimeMillis()}.m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(16000)
            mr.setAudioEncodingBitRate(32000)
            mr.setAudioChannels(1)
            mr.setOutputFile(outFile.absolutePath)
            mr.setMaxDuration(maxDurationMs)
            mr.prepare()
            mr.start()

            recorder = mr
            currentRecordFile = outFile
            recordStartMs = System.currentTimeMillis()
            _isRecording.value = true
            _recordingElapsedMs.value = 0

            recordTimerJob?.cancel()
            recordTimerJob = scope.launch {
                while (_isRecording.value) {
                    val elapsed = (System.currentTimeMillis() - recordStartMs).toInt()
                    _recordingElapsedMs.value = elapsed
                    if (elapsed >= maxDurationMs) {
                        val audio = stopRecording()
                        if (audio != null) onAutoStop(audio)
                        break
                    }
                    delay(120L)
                }
            }
            true
        } catch (_: Exception) {
            cancelRecording()
            false
        }
    }

    fun stopRecording(): RecordedAudio? {
        recordTimerJob?.cancel()
        recordTimerJob = null
        val mr = recorder ?: return null
        val file = currentRecordFile
        val duration = (System.currentTimeMillis() - recordStartMs).toInt().coerceAtLeast(300)
        recorder = null
        currentRecordFile = null
        _isRecording.value = false
        _recordingElapsedMs.value = 0

        return try {
            mr.stop()
            mr.release()
            if (file != null && file.exists() && file.length() in 100..MAX_AUDIO_BYTES) {
                val bytes = file.readBytes()
                file.delete()
                RecordedAudio(bytes = bytes, durationMs = duration, mimeType = "audio/mp4")
            } else {
                file?.delete()
                null
            }
        } catch (_: Exception) {
            runCatching { mr.release() }
            file?.delete()
            null
        }
    }

    fun cancelRecording() {
        recordTimerJob?.cancel()
        recordTimerJob = null
        val mr = recorder
        recorder = null
        val file = currentRecordFile
        currentRecordFile = null
        _isRecording.value = false
        _recordingElapsedMs.value = 0
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.release() }
        }
        file?.delete()
    }

    fun playAudioBytes(messageId: String, bytes: ByteArray, mimeType: String = "audio/mp4") {
        if (_playingMessageId.value == messageId) {
            stopPlayback()
            return
        }
        stopPlayback()
        try {
            val ext = when {
                mimeType.contains("webm", ignoreCase = true) -> ".webm"
                mimeType.contains("ogg", ignoreCase = true) -> ".ogg"
                else -> ".m4a"
            }
            val tmp = File(context.cacheDir, "vc_play_${messageId.filter { it.isLetterOrDigit() }}$ext")
            tmp.writeBytes(bytes)
            currentPlayFile = tmp

            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(tmp.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                }
                setOnErrorListener { _, _, _ ->
                    stopPlayback()
                    true
                }
                prepare()
                start()
            }
            player = mp
            _playingMessageId.value = messageId
        } catch (_: Exception) {
            stopPlayback()
        }
    }

    fun stopPlayback() {
        val mp = player
        player = null
        _playingMessageId.value = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
            }
            runCatching { mp.release() }
        }
        currentPlayFile?.delete()
        currentPlayFile = null
    }

    fun release() {
        cancelRecording()
        stopPlayback()
    }

    companion object {
        const val MAX_DURATION_MS = 30_000
        const val MAX_AUDIO_BYTES = 512 * 1024
    }
}
