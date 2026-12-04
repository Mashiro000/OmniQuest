package com.omniquest.app.keymapper

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialPillShape
import com.omniquest.core.designsystem.StatusChip
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.VisionGlassSurface

@Composable
internal fun KmSelectablePill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    Box(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(SpatialPillShape)
            .background(if (selected) accent.copy(alpha = 0.28f) else tokens.cardElevated)
            .border(
                width = 1.dp,
                color = if (selected) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f),
                shape = SpatialPillShape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) accent else tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun CapabilityBadge(status: ActionCapabilityStatus) {
    val tokens = LocalSpatialTokens.current
    val color = when (status) {
        ActionCapabilityStatus.AVAILABLE -> tokens.accentGreen
        ActionCapabilityStatus.NEEDS_PERMISSION -> tokens.accentAmber
        ActionCapabilityStatus.UNSUPPORTED -> tokens.accentRed
    }
    StatusChip(label = status.label, color = color)
}

/** 动作菜单浮层（3.3 动作菜单被触发时展示）。 */
@Composable
internal fun ActionMenuOverlayModal(
    menu: KeyActionMenu,
    onSelectItem: (ActionMenuItem) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSpatialTokens.current
    val alignment = when (menu.position) {
        ActionMenuPosition.CENTER -> Alignment.Center
        ActionMenuPosition.BOTTOM -> Alignment.BottomCenter
        ActionMenuPosition.SIDE -> Alignment.CenterEnd
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(onClick = onDismiss)
            .padding(32.dp),
        contentAlignment = alignment
    ) {
        SpatialGlassSurface(
            modifier = Modifier
                .widthIn(min = 320.dp, max = 440.dp)
                .clickable(enabled = false, onClick = {}),
            elevated = true,
            padding = PaddingValues(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(menu.name, style = MaterialTheme.typography.titleLarge, color = tokens.textPrimary)
                dev.questui.QuestSymbolButton(
                    onClick = onDismiss,
                    size = dev.questui.QuestSymbolButtonSize.Small,
                    contentDescription = "关闭"
                ) { tint ->
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                menu.items.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SmoothRoundedCornerShape(14.dp))
                            .background(tokens.cardElevated)
                            .clickable { onSelectItem(item) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.label, style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                            Text(item.action.summary(), style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                        }
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = tokens.accentBlue)
                    }
                }
            }
        }
    }
}

/** 跨页面影响范围确认弹窗（删除/停用场景、宏、菜单前列出受影响的规则）。 */
@Composable
internal fun ImpactConfirmOverlay(
    title: String,
    affectedRules: List<KeyMappingRule>,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    com.omniquest.app.phonecast.OmniLinkPromptDialog(
        title = title,
        message = if (affectedRules.isEmpty()) {
            "当前没有规则引用此项，可安全操作。"
        } else {
            "以下 ${affectedRules.size} 条规则引用了此项，继续操作将影响它们：\n" +
                affectedRules.take(5).joinToString("\n") { "• ${it.displayTitle()}" }
        },
        onDismissRequest = onCancel,
        actions = listOf(
            com.omniquest.app.phonecast.OmniLinkAction(
                label = confirmLabel,
                destructive = true,
                onClick = onConfirm
            ),
            com.omniquest.app.phonecast.OmniLinkAction(label = "取消", onClick = onCancel)
        )
    )
}
