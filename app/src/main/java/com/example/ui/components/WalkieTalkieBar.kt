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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.audio.ActiveSpeaker
import com.example.model.ChatChannel
import com.example.model.PlayerRole
import com.example.ui.theme.HunterCoral
import com.example.ui.theme.IceText
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MutedSlateText
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RadarGreen
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.SlateSurfaceHigh

@Composable
fun LiveSpeakerBanner(
    speaker: ActiveSpeaker?,
    modifier: Modifier = Modifier
) {
    if (speaker == null) return
    val accent = if (speaker.channel == ChatChannel.GENERAL) RadarGreen else SkyCyan
    val chLabel = if (speaker.channel == ChatChannel.GENERAL) "General" else "Equipo (${speaker.senderRole.label})"
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Filled.VolumeUp, contentDescription = null, tint = ObsidianBg, modifier = Modifier.size(20.dp))
            Text(
                text = "${speaker.senderName} hablando en vivo · $chLabel",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = ObsidianBg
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
    showChannelToggle: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var micDenied by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        micDenied = !granted
    }

    val accent = if (channel == ChatChannel.GENERAL) RadarGreen else SkyCyan
    val btnColor by animateColorAsState(
        targetValue = if (isTransmitting) HunterCoral else accent.copy(alpha = 0.20f),
        animationSpec = tween(140),
        label = "ptt_bg"
    )
    val ringScale by animateFloatAsState(
        targetValue = if (isTransmitting) 1.0f + micLevel * 0.28f else 1.0f,
        animationSpec = tween(90),
        label = "ptt_scale"
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ObsidianBg.copy(alpha = 0.85f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isTransmitting) HunterCoral else SlateOutline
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
                        color = IceText,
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

            // Big tactile Push-to-Talk bar (Press & hold to transmit live PCM audio!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(btnColor)
                    .border(
                        width = 1.5.dp,
                        color = if (isTransmitting) HunterCoral else accent,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .pointerInput(channel) {
                        detectTapGestures(
                            onPress = {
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
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .scale(ringScale)
                            .clip(CircleShape)
                            .background(if (isTransmitting) IceText.copy(alpha = 0.25f) else accent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isTransmitting) Icons.Filled.GraphicEq else Icons.Filled.Mic,
                            contentDescription = "Mantén pulsado para hablar en vivo",
                            tint = if (isTransmitting) IceText else accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (isTransmitting) {
                            "EN VIVO · SUELTA PARA CORTAR"
                        } else {
                            val dest = if (channel == ChatChannel.GENERAL) "GENERAL" else myRole.label.uppercase()
                            "MANTÉN PARA HABLAR ($dest)"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (isTransmitting) IceText else accent
                    )
                }
            }

            if (micDenied) {
                Text(
                    text = "Permite el acceso al micrófono para usar el walkie-talkie en vivo.",
                    style = MaterialTheme.typography.labelSmall,
                    color = SignalAmber
                )
            }
        }
    }
}
