package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.audio.ActiveSpeaker
import com.example.model.ChatChannel
import com.example.model.PlayerRole
import com.example.ui.theme.AppPalette
import com.example.ui.theme.JetBrainsMonoFamily
import kotlin.math.roundToInt

@Composable
fun LiveSpeakerBanner(
    speaker: ActiveSpeaker?,
    modifier: Modifier = Modifier
) {
    if (speaker == null) return
    val palette = AppPalette.current
    val accent = if (speaker.channel == ChatChannel.GENERAL) palette.green else palette.cyan
    val chLabel = if (speaker.channel == ChatChannel.GENERAL) "General" else "Equipo (${speaker.senderRole.label})"
    val fg = if (palette.isDark) palette.bg else androidx.compose.ui.graphics.Color.White
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent,
        shadowElevation = 4.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Text(
                text = "${speaker.senderName} usando el canal · $chLabel",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun WalkieTalkieStrip(
    channel: ChatChannel,
    myRole: PlayerRole,
    isTransmitting: Boolean,
    micLevel: Float,
    liveSpeaker: ActiveSpeaker?,
    onChannelChange: (ChatChannel) -> Unit,
    onStartTalk: (ChatChannel) -> Unit,
    onStopTalk: () -> Unit,
    volume: Float = 1.5f,
    onVolumeChange: (Float) -> Unit = {},
    busyByOther: ActiveSpeaker? = null,
    showChannelToggle: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var micDenied by remember { mutableStateOf(false) }
    var lastNonZeroVolume by remember { mutableFloatStateOf(if (volume > 0.05f) volume else 1.5f) }
    if (volume > 0.05f) {
        lastNonZeroVolume = volume
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        micDenied = !granted
    }

    val palette = AppPalette.current
    val isBusy = busyByOther != null && !isTransmitting
    val accent = if (channel == ChatChannel.GENERAL) palette.green else palette.cyan
    val targetBg = when {
        isTransmitting -> palette.coral
        isBusy -> palette.amber.copy(alpha = 0.14f)
        else -> accent.copy(alpha = if (palette.isDark) 0.20f else 0.12f)
    }
    val btnColor by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(140),
        label = "ptt_bg"
    )
    val borderColor = when {
        isTransmitting -> palette.coral
        isBusy -> palette.amber
        else -> accent
    }
    val fgColor = when {
        isTransmitting -> androidx.compose.ui.graphics.Color.White
        isBusy -> palette.amber
        else -> accent
    }
    val ringScale by animateFloatAsState(
        targetValue = if (isTransmitting) 1.0f + micLevel * 0.28f else 1.0f,
        animationSpec = tween(90),
        label = "ptt_scale"
    )
    val volumePct = (volume * 100f).roundToInt().coerceIn(0, 200)
    val isBoosted = volumePct > 100

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (palette.isDark) palette.bg.copy(alpha = 0.85f) else palette.surfaceHigh,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            when {
                isTransmitting -> palette.coral
                isBusy -> palette.amber.copy(alpha = 0.7f)
                else -> palette.outline
            }
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showChannelToggle) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Radio, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Walkie-talkie en vivo",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = channel == ChatChannel.GENERAL,
                        onClick = { onChannelChange(ChatChannel.GENERAL) },
                        label = { Text("General") }
                    )
                    FilterChip(
                        selected = channel == ChatChannel.TEAM,
                        onClick = { onChannelChange(ChatChannel.TEAM) },
                        label = { Text("Equipo") }
                    )
                }
            }

            if (liveSpeaker != null && !isTransmitting) {
                LiveSpeakerBanner(speaker = liveSpeaker)
            }

            // Big tactile Push-to-Talk bar (Press & hold; strictly one speaker at a time)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(btnColor)
                    .border(
                        width = 1.5.dp,
                        color = borderColor,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .pointerInput(channel, isBusy) {
                        detectTapGestures(
                            onPress = {
                                if (isBusy) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onStartTalk(channel) // shows friendly "Canal ocupado" banner
                                    return@detectTapGestures
                                }
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!hasMic) {
                                    permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    return@detectTapGestures
                                }
                                micDenied = false
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onStartTalk(channel)
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    onStopTalk()
                                }
                            }
                        )
                    }
                    .testTag("walkie_ptt_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .scale(ringScale)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isTransmitting -> androidx.compose.ui.graphics.Color.White.copy(alpha = 0.25f)
                                    isBusy -> palette.amber.copy(alpha = 0.20f)
                                    else -> accent.copy(alpha = 0.20f)
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = when {
                                isTransmitting -> Icons.Filled.GraphicEq
                                isBusy -> Icons.Filled.Lock
                                else -> Icons.Filled.Mic
                            },
                            contentDescription = when {
                                isTransmitting -> "Transmitiendo en vivo"
                                isBusy -> "Canal ocupado"
                                else -> "Mantén pulsado para hablar en vivo"
                            },
                            tint = fgColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            isTransmitting -> "EN VIVO · SUELTA PARA CORTAR"
                            isBusy -> "OCUPADO · ${busyByOther?.senderName.orEmpty().uppercase()}"
                            else -> {
                                val dest = if (channel == ChatChannel.GENERAL) "GENERAL" else myRole.label.uppercase()
                                "MANTÉN PARA HABLAR ($dest)"
                            }
                        },
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = fgColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Compact Walkie-Talkie volume control (0% mute – 100% normal – 200% boost)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = {
                        if (volume > 0.05f) {
                            onVolumeChange(0f)
                        } else {
                            onVolumeChange(lastNonZeroVolume.coerceIn(0.5f, 2f))
                        }
                    },
                    modifier = Modifier.testTag("walkie_mute_button")
                ) {
                    Icon(
                        imageVector = if (volume <= 0.01f) {
                            Icons.AutoMirrored.Filled.VolumeOff
                        } else {
                            Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = if (volume <= 0.01f) "Activar volumen del walkie" else "Silenciar walkie",
                        tint = when {
                            volume <= 0.01f -> palette.textMuted
                            isBoosted -> palette.amber
                            else -> accent
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
                Slider(
                    value = volume.coerceIn(0f, 2f),
                    onValueChange = onVolumeChange,
                    valueRange = 0f..2f,
                    colors = SliderDefaults.colors(
                        thumbColor = if (isBoosted) palette.amber else accent,
                        activeTrackColor = if (isBoosted) palette.amber else accent,
                        inactiveTrackColor = palette.outline.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("walkie_volume_slider")
                )
                Text(
                    text = "$volumePct%",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = when {
                        volumePct == 0 -> palette.textMuted
                        isBoosted -> palette.amber
                        else -> palette.text
                    },
                    modifier = Modifier
                        .width(42.dp)
                        .padding(end = 2.dp)
                )
            }

            if (micDenied) {
                Text(
                    text = "Permite el acceso al micrófono para usar el walkie-talkie en vivo.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.amber
                )
            }
        }
    }
}
