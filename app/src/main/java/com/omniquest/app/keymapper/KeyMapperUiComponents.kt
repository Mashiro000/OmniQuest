package com.omniquest.app.keymapper

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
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
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.OmniVisionMenuSurface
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
        OmniVisionMenuSurface(
            modifier = Modifier
                .widthIn(min = 320.dp, max = 440.dp)
                .clickable(interactionSource = null, indication = null, onClick = {}),
            drawOwnBackdrop = false
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(menu.name, style = MaterialTheme.typography.titleLarge, color = Color.White, modifier = Modifier.padding(start = 14.dp))
                dev.questui.QuestSymbolButton(
                    onClick = onDismiss,
                    size = dev.questui.QuestSymbolButtonSize.Small,
                    contentDescription = "关闭"
                ) { tint ->
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                }
            }
            OmniVisionMenuDivider()
            menu.items.forEach { item ->
                OmniVisionMenuRow(
                    label = item.label,
                    subtitle = item.action.summary(),
                    leadingIcon = Icons.Rounded.PlayArrow,
                    onClick = { onSelectItem(item) }
                )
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

/** 统一的「风险键 / 按键冲突」二次确认强制开启弹窗。 */
@Composable
internal fun ForceEnableConfirmOverlay(
    title: String,
    check: KeyProtection.ConfirmationCheck,
    onForceEnableCoexist: () -> Unit,
    onForceEnableDisableConflicts: (() -> Unit)? = null,
    onCancel: () -> Unit
) {
    val hasConflicts = check.conflictingRules.isNotEmpty()
    val actions = buildList {
        if (hasConflicts && onForceEnableDisableConflicts != null) {
            add(
                com.omniquest.app.phonecast.OmniLinkAction(
                    label = "强制开启并停用冲突规则",
                    destructive = false,
                    onClick = onForceEnableDisableConflicts
                )
            )
            add(
                com.omniquest.app.phonecast.OmniLinkAction(
                    label = "强制开启并共存",
                    destructive = false,
                    onClick = onForceEnableCoexist
                )
            )
        } else {
            add(
                com.omniquest.app.phonecast.OmniLinkAction(
                    label = "确认并强制开启",
                    destructive = false,
                    onClick = onForceEnableCoexist
                )
            )
        }
        add(com.omniquest.app.phonecast.OmniLinkAction(label = "取消", onClick = onCancel))
    }

    com.omniquest.app.phonecast.OmniLinkPromptDialog(
        title = title,
        message = check.summaryMessage().ifBlank { "确认后将立即启用该映射规则，随时可在侧边栏点击「暂停全部映射」恢复。" },
        onDismissRequest = onCancel,
        actions = actions
    )
}
