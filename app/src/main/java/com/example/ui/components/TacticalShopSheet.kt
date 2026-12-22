package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.PlayerRole
import com.example.model.ShopItemType
import com.example.ui.theme.AppPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TacticalShopSheet(
    coins: Int,
    myRole: PlayerRole,
    shrinkEnabled: Boolean,
    playerName: String = "",
    onBuy: (ShopItemType) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = AppPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Hide items that are not available for the player's team or current match rules
    val visibleItems = ShopItemType.entries.filter { item ->
        val roleAllowed = item.roleFilter == null || item.roleFilter == myRole
        val shrinkAllowed = item != ShopItemType.FLASH_SHRINK || shrinkEnabled
        roleAllowed && shrinkAllowed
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
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(palette.gold.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MonetizationOn,
                            contentDescription = "Monedas tácticas",
                            tint = palette.gold,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Tienda táctica",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = palette.text
                        )
                        val subtitle = if (playerName.isNotBlank()) {
                            "$playerName · ${myRole.label}"
                        } else {
                            "Artículos para ${myRole.label.lowercase()}s"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.gold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, palette.gold.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MonetizationOn,
                                contentDescription = null,
                                tint = palette.gold,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "$coins",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.gold
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_shop_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cerrar tienda",
                            tint = palette.textMuted
                        )
                    }
                }
            }

            visibleItems.forEach { item ->
                val canAfford = coins >= item.cost
                val (icon, tint) = shopItemVisual(item, palette)

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.surfaceHigh,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (canAfford) tint.copy(alpha = 0.4f) else palette.outline.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(tint.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.text
                            )
                            Text(
                                text = item.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                        }

                        Button(
                            onClick = { onBuy(item) },
                            enabled = canAfford,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.gold,
                                contentColor = if (palette.isDark) Color(0xFF1A1400) else Color.White,
                                disabledContainerColor = palette.outline.copy(alpha = 0.35f),
                                disabledContentColor = palette.textMuted
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("shop_buy_${item.id.lowercase()}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MonetizationOn,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "${item.cost}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
            Text(
                text = "Monedas válidas solo en esta partida. Acércate a menos de 15 m de una moneda en el mapa para recogerla.",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
        }
    }
}

private fun shopItemVisual(
    item: ShopItemType,
    palette: com.example.ui.theme.HideLocatePalette
): Pair<ImageVector, Color> = when (item) {
    ShopItemType.FLASH_SHRINK -> Icons.Rounded.Bolt to palette.flashOrange
    ShopItemType.RADAR_BLACKOUT -> Icons.Rounded.WifiOff to palette.cyan
    ShopItemType.SHADOW_ZONE -> Icons.Rounded.VisibilityOff to palette.green
    ShopItemType.RECHARGE_POWERUP -> Icons.Rounded.Refresh to palette.violet
}
