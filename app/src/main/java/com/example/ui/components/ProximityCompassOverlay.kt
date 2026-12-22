package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.geo.GeoMath
import com.example.ui.theme.AppPalette
import com.example.ui.theme.JetBrainsMonoFamily
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ProximityCompassOverlay(
    azimuthDeg: Float,
    targetBearingDeg: Double?,
    targetDistanceMeters: Double?,
    remainingSeconds: Int,
    sensorAvailable: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = AppPalette.current
    val rawRelativeAngle = if (targetBearingDeg != null) {
        ((targetBearingDeg - azimuthDeg + 540.0) % 360.0 - 180.0).toFloat()
    } else {
        0f
    }
    val smoothArrowAngle by animateFloatAsState(
        targetValue = rawRelativeAngle,
        animationSpec = tween(durationMillis = 120),
        label = "compass_arrow"
    )
    val smoothNorthAngle by animateFloatAsState(
        targetValue = -azimuthDeg,
        animationSpec = tween(durationMillis = 120),
        label = "compass_north"
    )
    val dialBg = if (palette.isDark) Color(0xFF0A121C) else Color(0xFFE9F1F6)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("proximity_compass_overlay"),
        shape = RoundedCornerShape(22.dp),
        color = palette.surface.copy(alpha = if (palette.isDark) 0.96f else 0.98f),
        border = BorderStroke(1.dp, palette.cyan.copy(alpha = 0.5f)),
        shadowElevation = 10.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(90.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = size.minDimension / 2f - 4f

                    drawCircle(
                        color = dialBg,
                        radius = radius,
                        center = center
                    )
                    drawCircle(
                        color = palette.cyan.copy(alpha = 0.55f),
                        radius = radius,
                        center = center,
                        style = Stroke(width = 2.5f)
                    )
                    drawCircle(
                        color = palette.outline.copy(alpha = 0.65f),
                        radius = radius * 0.62f,
                        center = center,
                        style = Stroke(width = 1.2f)
                    )

                    // Rotating cardinal ticks anchored to magnetic north
                    rotate(degrees = smoothNorthAngle, pivot = center) {
                        for (i in 0 until 12) {
                            val angleRad = Math.toRadians((i * 30).toDouble() - 90.0)
                            val isCardinal = i % 3 == 0
                            val inner = if (isCardinal) radius * 0.72f else radius * 0.84f
                            val outer = radius * 0.93f
                            drawLine(
                                color = if (i == 0) palette.coral else palette.textMuted.copy(alpha = 0.65f),
                                start = Offset(
                                    center.x + (cos(angleRad) * inner).toFloat(),
                                    center.y + (sin(angleRad) * inner).toFloat()
                                ),
                                end = Offset(
                                    center.x + (cos(angleRad) * outer).toFloat(),
                                    center.y + (sin(angleRad) * outer).toFloat()
                                ),
                                strokeWidth = if (i == 0) 4f else 2f,
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    // Target arrow rotated relative to phone heading
                    if (targetBearingDeg != null) {
                        rotate(degrees = smoothArrowAngle, pivot = center) {
                            val tip = Offset(center.x, center.y - radius * 0.68f)
                            val left = Offset(center.x - radius * 0.24f, center.y + radius * 0.22f)
                            val notch = Offset(center.x, center.y + radius * 0.04f)
                            val right = Offset(center.x + radius * 0.24f, center.y + radius * 0.22f)
                            val path = Path().apply {
                                moveTo(tip.x, tip.y)
                                lineTo(right.x, right.y)
                                lineTo(notch.x, notch.y)
                                lineTo(left.x, left.y)
                                close()
                            }
                            drawPath(path, color = palette.amber)
                            drawCircle(color = palette.green, radius = 5f, center = tip)
                        }
                    }

                    drawCircle(color = palette.cyan, radius = 5f, center = center)
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Explore,
                        contentDescription = "Brújula de proximidad",
                        tint = palette.cyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Brújula de proximidad",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.text,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = when {
                        targetDistanceMeters != null -> "Señal más cercana: ~${GeoMath.formatDistance(targetDistanceMeters)}"
                        else -> "Buscando señal de escondidos..."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (targetDistanceMeters != null) palette.amber else palette.textMuted,
                    fontWeight = FontWeight.SemiBold
                )
                if (!sensorAvailable) {
                    Text(
                        text = "Sin giroscopio: orienta el norte arriba",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.coral
                    )
                } else {
                    Text(
                        text = "Gira el móvil siguiendo la flecha",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                }
                Spacer(Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .background(palette.cyan.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${remainingSeconds}s restantes",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.cyan
                    )
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(48.dp)
                    .background(palette.surfaceHigh, CircleShape)
                    .testTag("dismiss_compass_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cerrar brújula",
                    tint = palette.text,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
