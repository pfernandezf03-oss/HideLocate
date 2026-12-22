package com.example.ui.components

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.qr.QrCodeUtil
import com.example.ui.theme.AppPalette
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun JoinQrShareDialog(
    hostIp: String,
    hostPort: Int,
    roomCode: String,
    onDismiss: () -> Unit
) {
    val palette = AppPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var webMode by remember { mutableStateOf(false) }

    val isCloud = hostIp.equals("NUBE", ignoreCase = true) || hostIp.isBlank()
    val link = remember(hostIp, hostPort, roomCode, webMode, isCloud) {
        if (isCloud) QrCodeUtil.buildCloudJoinLink(roomCode)
        else if (webMode) QrCodeUtil.buildWebJoinLink(hostIp, hostPort, roomCode)
        else QrCodeUtil.buildAppJoinLink(hostIp, hostPort, roomCode)
    }
    val qrBitmap = remember(link) { QrCodeUtil.generateQrBitmap(link, 640) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.outline),
            shadowElevation = 10.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Invitar jugadores",
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isCloud) {
                        "Código ${roomCode.toCharArray().joinToString(" ")} · 4G/5G y Wi-Fi"
                    } else {
                        "Código ${roomCode.toCharArray().joinToString(" ")} · Red local"
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.green
                )
                if (!isCloud) {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !webMode,
                            onClick = { webMode = false },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.greenContainer,
                                selectedLabelColor = palette.green
                            ),
                            label = { Text("QR App") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = webMode,
                            onClick = { webMode = true },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.greenContainer,
                                selectedLabelColor = palette.green
                            ),
                            label = { Text("QR Navegador") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .size(216.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Código QR para unirse a la sala $roomCode",
                            modifier = Modifier.size(196.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = link,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.textMuted,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(link))
                            Toast.makeText(context, "Enlace copiado", Toast.LENGTH_SHORT).show()
                        },
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = palette.text, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Copiar", color = palette.text)
                    }
                    Button(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Únete a mi partida de HideLocate (sala $roomCode):\n$link"
                                )
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Compartir enlace"))
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.green,
                            contentColor = palette.onGreen
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Enviar")
                    }
                }
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cerrar", color = palette.textMuted)
                }
            }
        }
    }
}

@Composable
fun PingQrShareDialog(
    pingLink: String,
    playerName: String,
    onDismiss: () -> Unit
) {
    val palette = AppPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val qrBitmap = remember(pingLink) { QrCodeUtil.generateQrBitmap(pingLink, 640) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.outline),
            shadowElevation = 10.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Tu posición (QR / Enlace)",
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Envíalo al admin si jugáis sin la misma Wi-Fi",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textMuted,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .size(216.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR de ubicación GPS de $playerName",
                            modifier = Modifier.size(196.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(pingLink))
                            Toast.makeText(context, "Enlace GPS copiado", Toast.LENGTH_SHORT).show()
                        },
                        border = BorderStroke(1.dp, palette.outline),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = palette.text, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Copiar", color = palette.text)
                    }
                    Button(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Posición actual de $playerName en HideLocate:\n$pingLink"
                                )
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Enviar posición"))
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.green,
                            contentColor = palette.onGreen
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Enviar")
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cerrar", color = palette.textMuted)
                }
            }
        }
    }
}
