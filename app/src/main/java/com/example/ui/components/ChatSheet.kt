package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.audio.ActiveSpeaker
import com.example.geo.GeoMath
import com.example.model.ChatChannel
import com.example.model.ChatMessage
import com.example.model.ChatMessageType
import com.example.model.PlayerRole
import com.example.ui.theme.AppPalette
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatBottomSheet(
    messages: List<ChatMessage>,
    activeChannel: ChatChannel,
    myPlayerId: String,
    myRole: PlayerRole,
    isRecording: Boolean,
    recordingElapsedMs: Int,
    playingMessageId: String?,
    isTransmittingLive: Boolean,
    liveMicLevel: Float,
    liveSpeaker: ActiveSpeaker?,
    walkieVolume: Float = 1.5f,
    busyByOther: ActiveSpeaker? = null,
    onWalkieVolumeChange: (Float) -> Unit = {},
    onSelectChannel: (ChatChannel) -> Unit,
    onSendText: (String) -> Unit,
    onStartLiveTalk: (ChatChannel) -> Unit,
    onStopLiveTalk: () -> Unit,
    onStartVoice: () -> Unit,
    onStopAndSendVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onTogglePlayVoice: (ChatMessage) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = AppPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var inputText by remember { mutableStateOf("") }
    var micDeniedMsg by remember { mutableStateOf<String?>(null) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micDeniedMsg = null
            onStartVoice()
        } else {
            micDeniedMsg = "Necesitas permitir el micrófono para enviar notas de voz."
        }
    }

    val filtered = remember(messages, activeChannel) {
        messages.filter { it.channel == activeChannel }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(filtered.size, activeChannel) {
        if (filtered.isNotEmpty()) {
            listState.animateScrollToItem(filtered.lastIndex)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.text
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.78f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Forum, contentDescription = null, tint = palette.green)
                    Text(
                        text = "Chat de partida",
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.text
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar chat", tint = palette.textMuted)
                }
            }

            // Channel Tabs: General / Equipo
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = activeChannel == ChatChannel.GENERAL,
                    onClick = { onSelectChannel(ChatChannel.GENERAL) },
                    leadingIcon = {
                        Icon(Icons.Filled.Forum, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    label = { Text("General") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_tab_general")
                )
                FilterChip(
                    selected = activeChannel == ChatChannel.TEAM,
                    onClick = { onSelectChannel(ChatChannel.TEAM) },
                    leadingIcon = {
                        Icon(Icons.Filled.Group, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    label = { Text("Equipo · ${myRole.label}") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_tab_team")
                )
            }

            Text(
                text = if (activeChannel == ChatChannel.GENERAL) {
                    "Todos los jugadores ven y oyen este canal."
                } else {
                    "Canal privado: solo visible para tu equipo (${myRole.label.lowercase()}s)."
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (activeChannel == ChatChannel.GENERAL) palette.textMuted else palette.cyan,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
            )

            // Message List
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.bg)
            ) {
                if (filtered.isEmpty()) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Filled.Forum, contentDescription = null, tint = palette.textMuted.copy(alpha = 0.5f), modifier = Modifier.size(34.dp))
                        Text(
                            text = "Sin mensajes todavía",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textMuted
                        )
                        Text(
                            text = "Escribe un texto o mantén/pulsa el micro",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted.copy(alpha = 0.7f)
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { msg ->
                            ChatBubble(
                                message = msg,
                                isMine = msg.senderId == myPlayerId,
                                isPlaying = playingMessageId == msg.id,
                                onTogglePlay = { onTogglePlayVoice(msg) }
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = !micDeniedMsg.isNullOrBlank()) {
                Text(
                    text = micDeniedMsg.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.coral,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Spacer(Modifier.height(8.dp))

            // Instant Live Walkie-Talkie Push-to-Talk strip
            WalkieTalkieStrip(
                channel = activeChannel,
                myRole = myRole,
                isTransmitting = isTransmittingLive,
                micLevel = liveMicLevel,
                liveSpeaker = liveSpeaker,
                onChannelChange = onSelectChannel,
                onStartTalk = onStartLiveTalk,
                onStopTalk = onStopLiveTalk,
                volume = walkieVolume,
                onVolumeChange = onWalkieVolumeChange,
                busyByOther = busyByOther,
                showChannelToggle = false
            )

            Spacer(Modifier.height(8.dp))

            // Composer / Recording Bar
            if (isRecording) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.coral.copy(alpha = 0.16f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, palette.coral),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(onClick = onCancelVoice) {
                            Icon(Icons.Filled.Delete, contentDescription = "Cancelar audio", tint = palette.coral)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = palette.coral)
                            Text(
                                text = "Grabando ${GeoMath.formatClock(recordingElapsedMs / 1000)}",
                                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                                color = palette.text
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = palette.green
                        ) {
                            IconButton(
                                onClick = onStopAndSendVoice,
                                modifier = Modifier.testTag("chat_stop_send_voice")
                            ) {
                                Icon(Icons.Filled.Stop, contentDescription = "Enviar nota de voz", tint = palette.onGreen)
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it.take(320) },
                        placeholder = {
                            Text(
                                if (activeChannel == ChatChannel.GENERAL) "Mensaje general..." else "Mensaje a tu equipo...",
                                color = palette.textMuted
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.green,
                            unfocusedBorderColor = palette.outline,
                            focusedContainerColor = palette.bg,
                            unfocusedContainerColor = palette.bg,
                            focusedTextColor = palette.text,
                            unfocusedTextColor = palette.text
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_text_input")
                    )

                    if (inputText.isNotBlank()) {
                        Surface(shape = CircleShape, color = palette.green) {
                            IconButton(
                                onClick = {
                                    onSendText(inputText)
                                    inputText = ""
                                },
                                modifier = Modifier.testTag("chat_send_text_button")
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Enviar mensaje",
                                    tint = palette.onGreen
                                )
                            }
                        }
                    } else {
                        Surface(shape = CircleShape, color = palette.cyan.copy(alpha = 0.20f)) {
                            IconButton(
                                onClick = {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        micDeniedMsg = null
                                        onStartVoice()
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                modifier = Modifier.testTag("chat_record_voice_button")
                            ) {
                                Icon(
                                    Icons.Filled.Mic,
                                    contentDescription = "Grabar nota de voz",
                                    tint = palette.cyan
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    isMine: Boolean,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit
) {
    val palette = AppPalette.current
    val timeStr = remember(message.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.timestampMs))
    }
    val roleColor = if (message.senderRole == PlayerRole.HUNTER) palette.coral else palette.green
    val bubbleColor = when {
        isMine -> palette.green.copy(alpha = if (palette.isDark) 0.16f else 0.12f)
        else -> palette.surfaceHigh
    }
    val borderColor = when {
        isMine -> palette.green.copy(alpha = 0.45f)
        message.channel == ChatChannel.TEAM -> palette.cyan.copy(alpha = 0.35f)
        else -> palette.outline
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 14.dp,
                topEnd = 14.dp,
                bottomStart = if (isMine) 14.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 14.dp
            ),
            color = bubbleColor,
            border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isMine) "Tú" else message.senderName,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = roleColor
                    )
                    Text(
                        text = "· ${message.senderRole.label} · $timeStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                }
                Spacer(Modifier.height(3.dp))
                if (message.type == ChatMessageType.TEXT) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.text
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(onClick = onTogglePlay) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pausar nota de voz" else "Reproducir nota de voz",
                                tint = if (isPlaying) palette.amber else palette.cyan
                            )
                        }
                        Icon(
                            Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = if (isPlaying) palette.amber else palette.textMuted,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Voz · ${GeoMath.formatClock((message.audioDurationMs / 1000).coerceAtLeast(1))}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                            color = if (isPlaying) palette.amber else palette.text
                        )
                    }
                }
            }
        }
    }
}
