package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.PlayerRole
import com.example.qr.QrCodeUtil
import com.example.ui.theme.HunterCoral
import com.example.ui.theme.IceText
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MutedSlateText
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RadarGreen
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.SlateSurface
import com.example.viewmodel.AppUiState

@Composable
fun JoinScreen(
    state: AppUiState,
    onBack: () -> Unit,
    onOpenScanner: () -> Unit,
    onJoinByCode: (code: String, role: PlayerRole) -> Unit,
    onJoin: (linkOrHost: String, codeOverride: String, role: PlayerRole) -> Unit,
    onClearPending: () -> Unit
) {
    BackHandler { onBack() }
    var quickCode by remember { mutableStateOf("") }
    var linkText by remember { mutableStateOf("") }
    var codeText by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf(PlayerRole.HIDER) }
    var showAdvancedLink by remember { mutableStateOf(false) }

    LaunchedEffect(state.pendingJoinPayload) {
        state.pendingJoinPayload?.let { payload ->
            linkText = QrCodeUtil.buildAppJoinLink(payload.hostIp, payload.hostPort, payload.roomCode)
            codeText = payload.roomCode
            quickCode = payload.roomCode.filter { it.isDigit() }.take(5)
            showAdvancedLink = true
            onClearPending()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = IceText)
            }
            Text("Unirse a partida", style = MaterialTheme.typography.headlineSmall, color = IceText)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            // Primary 5-Digit Code Card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = SlateSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, RadarGreen.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Dialpad, contentDescription = null, tint = RadarGreen, modifier = Modifier.size(20.dp))
                        Text("Entrar con código de 5 dígitos", style = MaterialTheme.typography.titleLarge, color = IceText)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Introduce el código de 5 números del admin. Funciona desde cualquier lugar por 4G/5G o cualquier Wi-Fi.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedSlateText
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = quickCode,
                        onValueChange = { quickCode = it.filter { ch -> ch.isDigit() }.take(5) },
                        placeholder = {
                            Text(
                                "00000",
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    letterSpacing = 8.sp
                                )
                            )
                        },
                        textStyle = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 8.sp,
                            textAlign = TextAlign.Center,
                            color = RadarGreen
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RadarGreen,
                            unfocusedBorderColor = SlateOutline,
                            focusedContainerColor = ObsidianBg,
                            unfocusedContainerColor = ObsidianBg
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("join_code_input")
                    )

                    Spacer(Modifier.height(12.dp))
                    Text("Tu rol", style = MaterialTheme.typography.titleMedium, color = IceText)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedRole == PlayerRole.HIDER,
                            onClick = { selectedRole = PlayerRole.HIDER },
                            label = { Text("Escondido") }
                        )
                        FilterChip(
                            selected = selectedRole == PlayerRole.HUNTER,
                            onClick = { selectedRole = PlayerRole.HUNTER },
                            label = { Text("Cazador") }
                        )
                    }

                    if (!state.joinError.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = state.joinError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = HunterCoral
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { onJoinByCode(quickCode, selectedRole) },
                        enabled = !state.isJoining && quickCode.length == 5,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RadarGreen, contentColor = ObsidianBg),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("join_with_code_button")
                    ) {
                        if (state.isJoining) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = ObsidianBg)
                        } else {
                            Text(
                                "Buscar sala y entrar",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Secondary QR Scan button
            OutlinedButton(
                onClick = onOpenScanner,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("scan_qr_button")
            ) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(22.dp), tint = RadarGreen)
                Spacer(Modifier.width(10.dp))
                Text(
                    "O escanear QR del administrador",
                    style = MaterialTheme.typography.titleMedium,
                    color = IceText
                )
            }

            Spacer(Modifier.height(12.dp))

            // Collapsible manual link / IP fallback
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SlateSurface,
                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvancedLink = !showAdvancedLink }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Link, contentDescription = null, tint = MutedSlateText, modifier = Modifier.size(18.dp))
                            Text("Enlace o dirección IP manual", style = MaterialTheme.typography.titleMedium, color = IceText)
                        }
                        Icon(
                            if (showAdvancedLink) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MutedSlateText
                        )
                    }
                    AnimatedVisibility(visible = showAdvancedLink) {
                        Column(modifier = Modifier.padding(top = 8.dp)) {
                            OutlinedTextField(
                                value = linkText,
                                onValueChange = { linkText = it },
                                placeholder = { Text("escondite://join?... o 192.168.43.1:8765") },
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = RadarGreen,
                                    unfocusedBorderColor = SlateOutline,
                                    focusedContainerColor = ObsidianBg,
                                    unfocusedContainerColor = ObsidianBg
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("join_link_input")
                            )
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = codeText,
                                onValueChange = { codeText = it.filter { ch -> ch.isDigit() }.take(5) },
                                label = { Text("Código de 5 dígitos (opcional si va en el enlace)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = RadarGreen,
                                    unfocusedBorderColor = SlateOutline,
                                    focusedContainerColor = ObsidianBg,
                                    unfocusedContainerColor = ObsidianBg
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { onJoin(linkText, codeText, selectedRole) },
                                enabled = !state.isJoining && linkText.isNotBlank(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("connect_host_button")
                            ) {
                                Text("Conectar con enlace")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = "Gracias al modo nube podéis moveros libremente por todo un centro comercial o ciudad usando datos móviles (4G/5G) o redes Wi-Fi distintas.",
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSlateText
            )
        }
    }
}
