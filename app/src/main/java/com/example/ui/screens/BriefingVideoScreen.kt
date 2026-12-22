package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.audio.BriefingNarrator
import com.example.geo.GeoMath
import com.example.model.AreaType
import com.example.model.MatchSnapshot
import com.example.ui.theme.HunterCoral
import com.example.ui.theme.IceText
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MutedSlateText
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RadarGreen
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.SlateOutline
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceHigh
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class BriefingVisualType {
    INTRO_RADAR,
    HIDE_COUNTDOWN,
    REVEAL_PULSE,
    PLAY_AREA,
    RULES_POWERUPS,
    MEETING_ZONE
}

private data class BriefingScene(
    val id: String,
    val chapterLabel: String,
    val title: String,
    val keyHighlight: String,
    val narration: String,
    val accentColor: Color,
    val icon: ImageVector,
    val visualType: BriefingVisualType,
    val fallbackDurationMs: Long
)

private fun buildBriefingScenes(match: MatchSnapshot): List<BriefingScene> {
    val rules = match.rules
    val area = match.area
    val hideMin = (rules.hideDurationSeconds / 60).coerceAtLeast(1)
    val hideText = if (hideMin == 1) "1 minuto" else "$hideMin minutos"
    val revealIntervalMin = (rules.revealIntervalSeconds / 60).coerceAtLeast(1)
    val revealIntervalText = if (revealIntervalMin == 1) "cada minuto" else "cada $revealIntervalMin minutos"
    val totalText = GeoMath.formatMinutes(rules.matchDurationSeconds / 60)

    val areaNarration = when (area.type) {
        AreaType.CITY ->
            "El modo de juego es Pueblo o Ciudad: toda la zona urbana está abierta sin cierre automático. No salgáis de los límites acordados."
        AreaType.CIRCLE ->
            if (area.shrinkEnabled) {
                "El área de juego es circular y se irá cerrando progresivamente, desde ${GeoMath.formatDistance(area.initialRadiusMeters)} hasta ${GeoMath.formatDistance(area.finalRadiusMeters)}. Además, en una de cada cinco partidas se activa el Cierre Invertido: el borde exterior permanece fijo y un círculo interior prohibido se expande hacia fuera. Y en una de cada cuatro partidas ocurre un Cierre Relámpago que acelera el cierre antes de tiempo."
            } else {
                "El área de juego es un círculo fijo de ${GeoMath.formatDistance(area.initialRadiusMeters)} de radio."
            }
        AreaType.CUSTOM ->
            if (area.shrinkEnabled) {
                "Jugáis en un área personalizada con cierre progresivo hasta el ${(area.customFinalScale * 100).toInt()} por ciento de su tamaño. Puede activarse el Cierre Invertido, con un círculo prohibido que crece desde el centro, o un Cierre Relámpago aleatorio que acelera la fase."
            } else {
                "Jugáis en un área personalizada fija dibujada en el mapa. Manteneos dentro del polígono."
            }
    }

    val areaHighlight = when (area.type) {
        AreaType.CITY -> "Pueblo / Ciudad · Zona abierta"
        AreaType.CIRCLE -> if (area.shrinkEnabled) {
            "${GeoMath.formatDistance(area.initialRadiusMeters)} → ${GeoMath.formatDistance(area.finalRadiusMeters)} · Invertido 1/5 · Relámpago 1/4"
        } else "Radio fijo ${GeoMath.formatDistance(area.initialRadiusMeters)}"
        AreaType.CUSTOM -> if (area.shrinkEnabled) {
            "Polígono · Cierre al ${(area.customFinalScale * 100).toInt()}% · Invertido 1/5"
        } else "Polígono personalizado fijo"
    }

    val powerUpsText = buildString {
        append("Normas clave: una vez iniciada la partida no puede entrar nadie nuevo, y el administrador juega sin ventajas. ")
        if (rules.hunterSeparationEnabled) {
            append("Los cazadores no pueden separarse más de ${rules.maxHunterSeparationMeters.toInt()} metros. ")
        }
        if (rules.soundPowerUpEnabled && rules.soundPowerUpUsesPerHunter > 0) {
            val unlockTxt = if (rules.soundPowerUpUnlockAfterSeconds > 0) {
                "a partir de los ${GeoMath.formatMinutes(rules.soundPowerUpUnlockAfterSeconds / 60)}"
            } else "desde el principio"
            append("Alarma sonora: ${rules.soundPowerUpUsesPerHunter} usos $unlockTxt. ")
        }
        if (rules.compassPowerUpEnabled && rules.compassPowerUpUsesPerHunter > 0) {
            append("Brújula de Proximidad: los cazadores tienen ${rules.compassPowerUpUsesPerHunter} usos para orientarse con el giroscopio antes de los dos tercios de la partida. ")
        }
        if (rules.multiCloneEnabled && rules.multiCloneUsesPerHider > 0) {
            append("Multiclón GPS: los escondidos tienen ${rules.multiCloneUsesPerHider} usos para desplegar diez ubicaciones falsas en la zona segura. ")
        }
        if (rules.coinsShopEnabled) {
            append("Durante la partida aparecerán pocas monedas doradas en la zona segura: recógelas a menos de quince metros para abrir la Tienda táctica e invocar eventos como Cierre Relámpago, Apagón de Radar, Zona de Sombra o recargar un power-up. ")
        }
        append("Además, en una de cada tres partidas aparece el Círculo de Sigilo durante un radar aleatorio para ocultar a quien entre dentro. Y tenéis chat y walkie-talkie en vivo.")
    }

    val powerHighlight = buildString {
        val badges = buildList {
            if (rules.soundPowerUpEnabled && rules.soundPowerUpUsesPerHunter > 0) {
                add("Alarma ×${rules.soundPowerUpUsesPerHunter}")
            }
            if (rules.compassPowerUpEnabled && rules.compassPowerUpUsesPerHunter > 0) {
                add("Brújula ×${rules.compassPowerUpUsesPerHunter}")
            }
            if (rules.multiCloneEnabled && rules.multiCloneUsesPerHider > 0) {
                add("Multiclón ×${rules.multiCloneUsesPerHider}")
            }
            if (rules.coinsShopEnabled) {
                add("Tienda")
            }
            add("Sigilo 1/3")
        }
        append(badges.joinToString(" · "))
    }

    val meetingNarration = if (area.meetingZoneEnabled && area.meetingPoint != null) {
        "Al ser encontrado o al acabar la partida, todos debéis dirigiros a la zona de reunión: ${area.meetingLabel}. ¡Muchísima suerte y que empiece la caza!"
    } else {
        "Cuando encuentren a todos los escondidos ganan los cazadores; si se agota el tiempo, ganan los escondidos. ¡Mucha suerte y que empiece la caza!"
    }

    val meetingHighlight = if (area.meetingZoneEnabled && area.meetingPoint != null) {
        "${area.meetingLabel} (${area.meetingRadiusMeters.toInt()} m)"
    } else "Fin por tiempo o captura total"

    return listOf(
        BriefingScene(
            id = "s1_intro",
            chapterLabel = "01 / 06 · OBJETIVO",
            title = "¿En qué consiste HideLocate?",
            keyHighlight = "Escondidos vs. Cazadores",
            narration = "Bienvenidos a HideLocate. Los escondidos deben permanecer ocultos dentro de la zona de juego mientras los cazadores los buscan con el radar en tiempo real.",
            accentColor = RadarGreen,
            icon = Icons.Filled.Radar,
            visualType = BriefingVisualType.INTRO_RADAR,
            fallbackDurationMs = 9500L
        ),
        BriefingScene(
            id = "s2_hide",
            chapterLabel = "02 / 06 · ESCONDITE",
            title = "Tiempo para esconderse",
            keyHighlight = "$hideText sin ser vistos",
            narration = "Al empezar tendréis $hideText para esconderos. Durante esta fase, la ubicación de los escondidos permanece totalmente oculta para los cazadores.",
            accentColor = SignalAmber,
            icon = Icons.Filled.Timer,
            visualType = BriefingVisualType.HIDE_COUNTDOWN,
            fallbackDurationMs = 8500L
        ),
        BriefingScene(
            id = "s3_reveal",
            chapterLabel = "03 / 06 · PULSOS DE RADAR",
            title = "Ubicación en tiempo real",
            keyHighlight = "${rules.revealDurationSeconds}s $revealIntervalText · Total $totalText",
            narration = "Cuando termine el escondite, la ubicación de los escondidos se mostrará en tiempo real durante ${rules.revealDurationSeconds} segundos, $revealIntervalText. La partida dura $totalText en total.",
            accentColor = HunterCoral,
            icon = Icons.Filled.Radar,
            visualType = BriefingVisualType.REVEAL_PULSE,
            fallbackDurationMs = 10500L
        ),
        BriefingScene(
            id = "s4_area",
            chapterLabel = "04 / 06 · ÁREA DE JUEGO",
            title = "Respeta los límites del mapa",
            keyHighlight = areaHighlight,
            narration = areaNarration,
            accentColor = RadarGreen,
            icon = Icons.Filled.Shield,
            visualType = BriefingVisualType.PLAY_AREA,
            fallbackDurationMs = 8500L
        ),
        BriefingScene(
            id = "s5_rules",
            chapterLabel = "05 / 06 · NORMAS Y POWER-UPS",
            title = "Juego limpio y comunicaciones",
            keyHighlight = powerHighlight,
            narration = powerUpsText,
            accentColor = SignalAmber,
            icon = Icons.Filled.NotificationsActive,
            visualType = BriefingVisualType.RULES_POWERUPS,
            fallbackDurationMs = 13500L
        ),
        BriefingScene(
            id = "s6_meeting",
            chapterLabel = "06 / 06 · REUNIÓN Y VICTORIA",
            title = "Zona de reunión y final",
            keyHighlight = meetingHighlight,
            narration = meetingNarration,
            accentColor = SkyCyan,
            icon = Icons.Filled.Flag,
            visualType = BriefingVisualType.MEETING_ZONE,
            fallbackDurationMs = 8500L
        )
    )
}

@Composable
fun BriefingVideoScreen(
    match: MatchSnapshot,
    primaryActionLabel: String,
    secondaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scenes = remember(match.roomCode, match.rules, match.area) { buildBriefingScenes(match) }

    var currentIndex by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var isFinished by remember { mutableStateOf(false) }
    var sceneProgress by remember { mutableStateOf(0f) }

    val currentScene = scenes[currentIndex]

    val narrator = remember(context) {
        BriefingNarrator(context = context, scope = scope) { finishedId ->
            val idx = scenes.indexOfFirst { it.id == finishedId }
            if (idx == currentIndex && isPlaying && !isMuted) {
                if (currentIndex < scenes.lastIndex) {
                    currentIndex += 1
                    sceneProgress = 0f
                } else {
                    isFinished = true
                    isPlaying = false
                    sceneProgress = 1f
                }
            }
        }
    }

    var retryNonce by remember { mutableIntStateOf(0) }
    val isSpeaking by narrator.isSpeaking.collectAsStateWithLifecycle()
    val isLoadingAudio by narrator.isLoading.collectAsStateWithLifecycle()
    val audioProgress by narrator.playbackProgress.collectAsStateWithLifecycle()
    val ttsError by narrator.errorMessage.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        onDispose { narrator.release() }
    }

    // Trigger natural Hugo TTS narration whenever scene / playing / mute / retry changes
    LaunchedEffect(currentIndex, isPlaying, isMuted, retryNonce) {
        if (!isPlaying) {
            narrator.pause()
            return@LaunchedEffect
        }
        if (!isMuted) {
            narrator.playTransitionChime(isFinal = currentIndex == scenes.lastIndex)
            narrator.speak(currentScene.id, currentScene.narration)
            if (currentIndex < scenes.lastIndex) {
                narrator.prefetch(scenes[currentIndex + 1].narration)
            }
        } else {
            narrator.stop()
        }
    }

    // Keep timeline bar synced with real MediaPlayer progress when unmuted, or fallback timer when muted
    LaunchedEffect(audioProgress, isMuted, isPlaying) {
        if (!isMuted && isPlaying) {
            sceneProgress = audioProgress
        }
    }

    LaunchedEffect(currentIndex, isPlaying, isMuted) {
        if (!isPlaying || !isMuted) return@LaunchedEffect
        val duration = currentScene.fallbackDurationMs.coerceAtLeast(4000L)
        val startedAt = System.currentTimeMillis()
        while (isPlaying && isMuted) {
            val elapsed = System.currentTimeMillis() - startedAt
            sceneProgress = (elapsed.toFloat() / duration.toFloat()).coerceIn(0f, 0.99f)
            if (elapsed >= duration) {
                if (currentIndex < scenes.lastIndex) {
                    currentIndex += 1
                    sceneProgress = 0f
                } else {
                    isFinished = true
                    isPlaying = false
                    sceneProgress = 1f
                }
                break
            }
            delay(60L)
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "briefing_anim")
    val animPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart),
        label = "anim_phase"
    )
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Ambient hero backdrop
        Image(
            painter = painterResource(id = R.drawable.img_hero_radar_1797618709314),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.22f,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            ObsidianBg.copy(alpha = 0.88f),
                            ObsidianBg.copy(alpha = 0.65f),
                            ObsidianBg.copy(alpha = 0.96f)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.Center)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Top bar: Video badge + chapter progress segments + Skip
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SlateSurface.copy(alpha = 0.9f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, currentScene.accentColor.copy(alpha = 0.7f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isLoadingAudio && !isMuted) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = currentScene.accentColor,
                                modifier = Modifier.size(12.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isPlaying && (isSpeaking || isMuted)) currentScene.accentColor else MutedSlateText)
                            )
                        }
                        Text(
                            text = when {
                                isFinished -> "VÍDEO FINALIZADO"
                                isMuted -> "SILENCIADO · SUBTÍTULOS"
                                isLoadingAudio -> "PREPARANDO VOZ DE HUGO..."
                                else -> "VOZ NATURAL · HUGO"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = IceText
                        )
                    }
                }
                TextButton(
                    onClick = {
                        narrator.stop()
                        onPrimaryAction()
                    },
                    modifier = Modifier.testTag("skip_briefing_button")
                ) {
                    Text(
                        text = "Saltar",
                        style = MaterialTheme.typography.labelLarge,
                        color = IceText
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Multi-segment video timeline bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                scenes.forEachIndexed { idx, scene ->
                    val segProgress = when {
                        idx < currentIndex -> 1f
                        idx == currentIndex -> if (isFinished) 1f else sceneProgress
                        else -> 0f
                    }
                    LinearProgressIndicator(
                        progress = { segProgress },
                        color = scene.accentColor,
                        trackColor = SlateOutline.copy(alpha = 0.6f),
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                narrator.stop()
                                currentIndex = idx
                                isFinished = false
                                isPlaying = true
                                sceneProgress = 0f
                            }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Surface genuine TTS errors with retry action
            val currentError = ttsError
            if (!currentError.isNullOrBlank() && !isMuted) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = HunterCoral.copy(alpha = 0.16f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, HunterCoral.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = currentError,
                            style = MaterialTheme.typography.bodySmall,
                            color = IceText,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                narrator.clearError()
                                isPlaying = true
                                retryNonce += 1
                            },
                            modifier = Modifier.testTag("briefing_retry_voice_button")
                        ) {
                            Text("Reintentar", color = HunterCoral)
                        }
                    }
                }
            }

            // Video Player Viewport
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = SlateSurface.copy(alpha = 0.92f),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, currentScene.accentColor.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                AnimatedContent(
                    targetState = currentScene,
                    transitionSpec = { fadeIn(tween(380)) togetherWith fadeOut(tween(260)) },
                    label = "briefing_scene"
                ) { scene ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = scene.chapterLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = scene.accentColor
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = scene.title,
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = IceText,
                                textAlign = TextAlign.Center
                            )
                        }

                        // Animated vector canvas illustration for the scene
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            SceneMotionGraphic(
                                type = scene.visualType,
                                accent = scene.accentColor,
                                animPhase = animPhase,
                                pulseScale = pulseScale,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                shape = CircleShape,
                                color = ObsidianBg.copy(alpha = 0.85f),
                                border = androidx.compose.foundation.BorderStroke(1.5.dp, scene.accentColor),
                                modifier = Modifier.size(64.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = scene.icon,
                                        contentDescription = null,
                                        tint = scene.accentColor,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }

                        // Key highlight pill + synchronized subtitle box
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = scene.accentColor.copy(alpha = 0.16f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, scene.accentColor.copy(alpha = 0.6f))
                            ) {
                                Text(
                                    text = scene.keyHighlight,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = scene.accentColor,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ObsidianBg.copy(alpha = 0.88f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = scene.narration,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = IceText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Media Player Controls Row
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SlateSurfaceHigh,
                border = androidx.compose.foundation.BorderStroke(1.dp, SlateOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    IconButton(
                        onClick = { isMuted = !isMuted },
                        modifier = Modifier.testTag("briefing_mute_button")
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Activar audio" else "Silenciar audio",
                            tint = if (isMuted) MutedSlateText else RadarGreen
                        )
                    }
                    IconButton(
                        onClick = {
                            if (currentIndex > 0) {
                                currentIndex -= 1
                                isFinished = false
                                isPlaying = true
                            }
                        },
                        enabled = currentIndex > 0
                    ) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = "Escena anterior",
                            tint = if (currentIndex > 0) IceText else MutedSlateText.copy(alpha = 0.4f)
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = RadarGreen,
                        modifier = Modifier.size(52.dp)
                    ) {
                        IconButton(
                            onClick = {
                                if (isFinished) {
                                    narrator.stop()
                                    currentIndex = 0
                                    isFinished = false
                                    isPlaying = true
                                    sceneProgress = 0f
                                    retryNonce += 1
                                } else {
                                    isPlaying = !isPlaying
                                }
                            },
                            modifier = Modifier.testTag("briefing_play_pause_button")
                        ) {
                            Icon(
                                imageVector = when {
                                    isFinished -> Icons.Filled.Replay
                                    isPlaying -> Icons.Filled.Pause
                                    else -> Icons.Filled.PlayArrow
                                },
                                contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                                tint = ObsidianBg,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            if (currentIndex < scenes.lastIndex) {
                                narrator.stop()
                                currentIndex += 1
                                isFinished = false
                                isPlaying = true
                                sceneProgress = 0f
                            }
                        },
                        enabled = currentIndex < scenes.lastIndex
                    ) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = "Escena siguiente",
                            tint = if (currentIndex < scenes.lastIndex) IceText else MutedSlateText.copy(alpha = 0.4f)
                        )
                    }
                    IconButton(
                        onClick = {
                            narrator.stop()
                            currentIndex = 0
                            isFinished = false
                            isPlaying = true
                            sceneProgress = 0f
                            retryNonce += 1
                        }
                    ) {
                        Icon(
                            Icons.Filled.Replay,
                            contentDescription = "Repetir desde el inicio",
                            tint = SkyCyan
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Primary / Secondary Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        narrator.stop()
                        onBack()
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text(secondaryActionLabel, color = IceText)
                }
                Button(
                    onClick = {
                        narrator.stop()
                        onPrimaryAction()
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RadarGreen,
                        contentColor = ObsidianBg
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("briefing_start_button")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = primaryActionLabel,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }
}

@Composable
private fun SceneMotionGraphic(
    type: BriefingVisualType,
    accent: Color,
    animPhase: Float,
    pulseScale: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = (size.minDimension / 2f) * 0.88f

        when (type) {
            BriefingVisualType.INTRO_RADAR -> {
                for (i in 1..3) {
                    drawCircle(
                        color = accent.copy(alpha = 0.22f),
                        radius = maxR * (i / 3f),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
                val sweepStart = animPhase * 360f
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to Color.Transparent,
                        0.75f to Color.Transparent,
                        1f to accent.copy(alpha = 0.45f),
                        center = Offset(cx, cy)
                    ),
                    startAngle = sweepStart,
                    sweepAngle = 70f,
                    useCenter = true,
                    topLeft = Offset(cx - maxR, cy - maxR),
                    size = Size(maxR * 2f, maxR * 2f)
                )
                // Moving player blips
                listOf(0.55f to 0.4f, 0.80f to 2.2f, 0.48f to 4.1f).forEachIndexed { idx, (dist, angle) ->
                    val a = angle + animPhase * 0.4f * (if (idx % 2 == 0) 1f else -1f)
                    val px = cx + cos(a) * maxR * dist
                    val py = cy + sin(a) * maxR * dist
                    drawCircle(
                        color = if (idx == 1) HunterCoral else RadarGreen,
                        radius = 7.dp.toPx() * pulseScale,
                        center = Offset(px, py)
                    )
                }
            }

            BriefingVisualType.HIDE_COUNTDOWN -> {
                drawCircle(
                    color = accent.copy(alpha = 0.16f),
                    radius = maxR * 0.82f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 8.dp.toPx())
                )
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = (1f - animPhase) * 360f,
                    useCenter = false,
                    topLeft = Offset(cx - maxR * 0.82f, cy - maxR * 0.82f),
                    size = Size(maxR * 1.64f, maxR * 1.64f),
                    style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                )
                // Hiders scattering outward from center
                for (i in 0 until 4) {
                    val angle = (i * PI / 2.0 + 0.6).toFloat()
                    val dist = maxR * (0.28f + animPhase * 0.56f)
                    drawCircle(
                        color = RadarGreen.copy(alpha = 1f - animPhase * 0.35f),
                        radius = 6.dp.toPx(),
                        center = Offset(cx + cos(angle) * dist, cy + sin(angle) * dist)
                    )
                }
            }

            BriefingVisualType.REVEAL_PULSE -> {
                for (i in 0..2) {
                    val ringFrac = (animPhase + i * 0.33f) % 1f
                    drawCircle(
                        color = accent.copy(alpha = (1f - ringFrac) * 0.7f),
                        radius = maxR * (0.18f + ringFrac * 0.82f),
                        center = Offset(cx, cy),
                        style = Stroke(width = 3.dp.toPx())
                    )
                }
                val pins = listOf(
                    Offset(cx - maxR * 0.55f, cy - maxR * 0.30f),
                    Offset(cx + maxR * 0.48f, cy - maxR * 0.42f),
                    Offset(cx + maxR * 0.35f, cy + maxR * 0.48f)
                )
                pins.forEach { p ->
                    drawCircle(color = HunterCoral.copy(alpha = 0.25f), radius = 14.dp.toPx() * pulseScale, center = p)
                    drawCircle(color = HunterCoral, radius = 6.dp.toPx(), center = p)
                }
            }

            BriefingVisualType.PLAY_AREA -> {
                val outerR = maxR * 0.92f
                val curR = maxR * (0.90f - animPhase * 0.42f)
                drawCircle(
                    color = accent.copy(alpha = 0.28f),
                    radius = outerR,
                    center = Offset(cx, cy),
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                    )
                )
                drawCircle(
                    color = accent.copy(alpha = 0.14f),
                    radius = curR,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = accent,
                    radius = curR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 3.dp.toPx())
                )
            }

            BriefingVisualType.RULES_POWERUPS -> {
                // Hunter separation tether + pulsing sound waves
                val left = Offset(cx - maxR * 0.62f, cy)
                val right = Offset(cx + maxR * 0.62f, cy)
                drawLine(
                    color = RadarGreen.copy(alpha = 0.7f),
                    start = left,
                    end = right,
                    strokeWidth = 3.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                )
                drawCircle(color = HunterCoral, radius = 8.dp.toPx(), center = left)
                drawCircle(color = HunterCoral, radius = 8.dp.toPx(), center = right)
                // Audio wave bars
                val barCount = 9
                val spacing = 14.dp.toPx()
                val startX = cx - ((barCount - 1) * spacing) / 2f
                for (i in 0 until barCount) {
                    val h = (16f + 42f * kotlin.math.abs(sin(animPhase * 2 * PI + i * 0.75).toFloat())).dp.toPx()
                    drawLine(
                        color = accent.copy(alpha = 0.45f),
                        start = Offset(startX + i * spacing, cy - h / 2f),
                        end = Offset(startX + i * spacing, cy + h / 2f),
                        strokeWidth = 4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            BriefingVisualType.MEETING_ZONE -> {
                drawCircle(
                    color = accent.copy(alpha = 0.18f),
                    radius = maxR * 0.65f * pulseScale,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = accent,
                    radius = maxR * 0.65f,
                    center = Offset(cx, cy),
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                    )
                )
                // Converging player paths toward the meeting zone
                for (i in 0 until 4) {
                    val angle = (i * PI / 2.0 + 0.78).toFloat()
                    val dist = maxR * (0.95f - animPhase * 0.52f)
                    val pt = Offset(cx + cos(angle) * dist, cy + sin(angle) * dist)
                    val path = Path().apply {
                        moveTo(cx + cos(angle) * maxR * 0.95f, cy + sin(angle) * maxR * 0.95f)
                        lineTo(cx, cy)
                    }
                    drawPath(path, color = accent.copy(alpha = 0.25f), style = Stroke(width = 2.dp.toPx()))
                    drawCircle(
                        color = if (i % 2 == 0) RadarGreen else HunterCoral,
                        radius = 6.dp.toPx(),
                        center = pt
                    )
                }
            }
        }
    }
}
