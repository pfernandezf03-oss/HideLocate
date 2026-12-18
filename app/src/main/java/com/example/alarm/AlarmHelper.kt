package com.example.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object AlarmHelper {
    private const val TAG = "AlarmHelper"
    private const val CHANNEL_ID = "escondite_alarm_channel"
    private const val NOTIFICATION_ID = 7701

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing != null) return
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Alarma HideLocate",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notificación sonora potente del power-up Alarma"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 150, 400, 150, 600)
                setSound(alarmUri, attrs)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun triggerLoudAlarm(context: Context, triggeredBy: String, scope: CoroutineScope) {
        val appContext = context.applicationContext
        ensureChannel(appContext)

        // 1. Show high-priority notification (if permitted on Android 13+)
        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (canNotify) {
            runCatching {
                val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("¡ALARMA ACTIVADA!")
                    .setContentText("$triggeredBy ha activado el power-up sonoro")
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setAutoCancel(true)
                    .setVibrate(longArrayOf(0, 400, 150, 400, 150, 600))
                    .build()
                NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
            }.onFailure { Log.w(TAG, "Notification failed: ${it.message}") }
        }

        // 2. Strong vibration pattern
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                val pattern = longArrayOf(0, 400, 150, 400, 150, 600)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(pattern, -1)
                }
            }
        }

        // 3. Play loud alarm sound on ALARM stream for ~3.5 seconds
        scope.launch(Dispatchers.IO) {
            var player: MediaPlayer? = null
            var tone: ToneGenerator? = null
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                if (uri != null) {
                    player = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        setDataSource(appContext, uri)
                        isLooping = true
                        setVolume(1.0f, 1.0f)
                        prepare()
                        start()
                    }
                    delay(3500L)
                } else {
                    throw IllegalStateException("No alarm ringtone URI")
                }
            } catch (_: Exception) {
                runCatching {
                    tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
                    repeat(6) {
                        tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 400)
                        delay(520L)
                    }
                }
            } finally {
                runCatching { player?.stop() }
                runCatching { player?.release() }
                runCatching { tone?.release() }
            }
        }
    }
}
