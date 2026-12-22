package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCodeScanner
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.PlayerRole
import com.example.qr.QrCodeUtil
import com.example.ui.theme.AppPalette
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.viewmodel.AppUiState

@Composable
fun JoinScreen(
    state: AppUiState,
    onBack: () -> Unit,
    onOpenScanner: () -> Unit,
    onJoinByCode: (code: String, role: PlayerRole, extraCompanions: List<Pair<String, PlayerRole>>) -> Unit,
    onJoin: (linkOrHost: String, codeOverride: String, role: PlayerRole, extraCompanions: List<Pair<String, PlayerRole>>) -> Unit,
    onClearPending: () -> Unit,
    onClearError: () -> Unit = {}
) {
    BackHandler {
        onClearError()
        onBack()
    }
    val palette = AppPalette.current
    var quickCode by remember { mutableStateOf("") }
    var linkText by remember { mutableStateOf("") }
    var codeText by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf(PlayerRole.HIDER) }
    var showAdvancedLink by remember { mutableStateOf(false) }
    var showCompanions by remember { mutableStateOf(false) }
    var extraName by remember { mutableStateOf("") }
    var extraRole by remember { mutableStateOf(PlayerRole.HIDER) }
    val extraPlayers = remember { mutableStateListOf<Pair<String, PlayerRole>>() }

    LaunchedEffect(Unit) {
        onClearError()
    }

    LaunchedEffect(state.pendingJoinPayload) {
        state.pendingJoinPayload?.let { payload ->
            linkText = QrCodeUtil.buildAppJoinLink(payload.hostIp, payload.hostPort, payload.roomCode)
            codeText = payload.roomCode
            quickCode = payload.roomCode.filter { it.isDigit() }.take(5)
            showAdvancedLink = true
            onClearError()
            onClearPending()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Volver", tint = palette.text)
            }
            Text("Unirse a partida", style = MaterialTheme.typography.headlineSmall, color = palette.text)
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
                color = palette.surface,
                border = BorderStroke(1.dp, palette.green.copy(alpha = 0.55f)),
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Dialpad, contentDescription = null, tint = palette.green, modifier = Modifier.size(20.dp))
                        Text("Entrar con código de 5 dígitos", style = MaterialTheme.typography.titleLarge, color = palette.text)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Introduce el código de 5 números del admin. Funciona desde cualquier lugar por 4G/5G o cualquier Wi-Fi.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = quickCode,
                        onValueChange = {
                            quickCode = it.filter { ch -> ch.isDigit() }.take(5)
                            if (state.joinError != null) onClearError()
                        },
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
                            color = palette.green
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.green,
                            unfocusedBorderColor = palette.outline,
                            focusedContainerColor = palette.bg,
                            unfocusedContainerColor = palette.bg,
                            focusedTextColor = palette.green,
                            unfocusedTextColor = palette.green
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("join_code_input")
                    )

                    Spacer(Modifier.height(12.dp))
                    Text("Tu rol", style = MaterialTheme.typography.titleMedium, color = palette.text)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedRole == PlayerRole.HIDER,
                            onClick = { selectedRole = PlayerRole.HIDER },
                            label = { Text("Escondido") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = selectedRole == PlayerRole.HUNTER,
                            onClick = { selectedRole = PlayerRole.HUNTER },
                            label = { Text("Cazador") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }

                    if (!state.joinError.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = state.joinError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.coral
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { onJoinByCode(quickCode, selectedRole, extraPlayers.toList()) },
                        enabled = !state.isJoining && quickCode.length == 5,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.green, contentColor = palette.onGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("join_with_code_button")
                    ) {
                        if (state.isJoining) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = palette.onGreen)
                        } else {
                            Text(
                                text = if (extraPlayers.isEmpty()) "Buscar sala y entrar" else "Entrar (${extraPlayers.size + 1} en este móvil)",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Optional multi-player-per-phone card before joining
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, if (extraPlayers.isNotEmpty()) palette.cyan.copy(alpha = 0.6f) else palette.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { showCompanions = !showCompanions },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.GroupAdd, contentDescription = null, tint = palette.cyan, modifier = Modifier.size(20.dp))
                            Column {
                                Text("¿Juega alguien más en este móvil?", style = MaterialTheme.typography.titleMedium, color = palette.text)
                                Text(
                                    text = if (extraPlayers.isEmpty()) "Hasta 6 jugadores adicionales compartiendo GPS"
                                    else "${extraPlayers.size} adicional(es) listo(s) para entrar",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (extraPlayers.isEmpty()) palette.textMuted else palette.cyan
                                )
                            }
                        }
                        Icon(
                            if (showCompanions) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = palette.textMuted
                        )
                    }
                    AnimatedVisibility(visible = showCompanions) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = extraName,
                                    onValueChange = { extraName = it.take(24) },
                                    placeholder = { Text("Nombre (ej. Leo)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("join_extra_name_input")
                                )
                                Button(
                                    onClick = {
                                        if (extraName.isNotBlank() && extraPlayers.size < 6) {
                                            extraPlayers.add(extraName.trim() to extraRole)
                                            extraName = ""
                                        }
                                    },
                                    enabled = extraName.isNotBlank() && extraPlayers.size < 6,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.cyan,
                                        contentColor = if (palette.isDark) Color(0xFF041A24) else Color.White
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("join_add_extra_button")
                                ) {
                                    Icon(Icons.Rounded.PersonAdd, contentDescription = "Añadir", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Añadir")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = extraRole == PlayerRole.HIDER,
                                    onClick = { extraRole = PlayerRole.HIDER },
                                    label = { Text("Escondido") },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                                FilterChip(
                                    selected = extraRole == PlayerRole.HUNTER,
                                    onClick = { extraRole = PlayerRole.HUNTER },
                                    label = { Text("Cazador") },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                            extraPlayers.forEachIndexed { idx, (name, role) ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.bg,
                                    border = BorderStroke(1.dp, palette.outline),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "$name · ${role.label}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = palette.text
                                        )
                                        IconButton(onClick = { extraPlayers.removeAt(idx) }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Quitar $name", tint = palette.textMuted)
                                        }
                                    }
                                }
                            }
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
                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(22.dp), tint = palette.green)
                Spacer(Modifier.width(10.dp))
                Text(
                    "O escanear QR del administrador",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text
                )
            }

            Spacer(Modifier.height(12.dp))

            // Collapsible manual link / IP fallback
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { showAdvancedLink = !showAdvancedLink },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
                            Text("Enlace o dirección IP manual", style = MaterialTheme.typography.titleMedium, color = palette.text)
                        }
                        Icon(
                            if (showAdvancedLink) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = palette.textMuted
                        )
                    }
                    AnimatedVisibility(visible = showAdvancedLink) {
                        Column(modifier = Modifier.padding(top = 8.dp)) {
                            OutlinedTextField(
                                value = linkText,
                                onValueChange = { linkText = it },
                                placeholder = { Text("escondite://join?... o 192.168.43.1:8765", color = palette.textMuted) },
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.green,
                                    unfocusedBorderColor = palette.outline,
                                    focusedContainerColor = palette.bg,
                                    unfocusedContainerColor = palette.bg,
                                    focusedTextColor = palette.text,
                                    unfocusedTextColor = palette.text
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
                                    focusedBorderColor = palette.green,
                                    unfocusedBorderColor = palette.outline,
                                    focusedContainerColor = palette.bg,
                                    unfocusedContainerColor = palette.bg,
                                    focusedTextColor = palette.text,
                                    unfocusedTextColor = palette.text
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { onJoin(linkText, codeText, selectedRole, extraPlayers.toList()) },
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
                color = palette.textMuted
            )
        }
    }
}
