package com.omniquest.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import dev.questui.QuestActivityIndicator
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.omniquest.core.model.CapabilityStatus

@Composable
fun GlassLoadingState(
    message: String = "正在读取真实设备数据…",
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    SpatialGlassSurface(modifier = modifier.fillMaxWidth(), padding = PaddingValues(28.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            QuestActivityIndicator(size = 28.dp, animated = true)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = tokens.textSecondary)
        }
    }
}

@Composable
fun GlassEmptyState(
    title: String,
    subtitle: String,
    icon: ImageVector = Icons.Rounded.Inbox,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    SpatialGlassSurface(modifier = modifier.fillMaxWidth(), padding = PaddingValues(28.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tokens.textTertiary, modifier = Modifier.size(34.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = tokens.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(6.dp))
                SpatialActionButton(text = actionLabel, onClick = onAction, accent = tokens.accentBlue)
            }
        }
    }
}

@Composable
fun GlassErrorState(
    title: String,
    detail: String,
    retryLabel: String = "重试",
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    SpatialGlassSurface(modifier = modifier.fillMaxWidth(), padding = PaddingValues(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = tokens.accentRed, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = tokens.accentRed)
                Spacer(Modifier.height(2.dp))
                Text(detail, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
            }
            if (onRetry != null) {
                SpatialActionButton(text = retryLabel, onClick = onRetry, compact = true)
            }
        }
    }
}

@Composable
fun PermissionRequiredCard(
    title: String,
    description: String,
    actionLabel: String = "前往授权",
    onGrantClick: () -> Unit,
    isAdbRequirement: Boolean = false,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    val accent = if (isAdbRequirement) tokens.accentCyan else tokens.accentAmber
    SpatialGlassSurface(modifier = modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (isAdbRequirement) Icons.Rounded.Terminal else Icons.Rounded.Lock,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                Spacer(Modifier.height(2.dp))
                Text(description, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
            }
            Spacer(Modifier.width(12.dp))
            SpatialActionButton(text = actionLabel, onClick = onGrantClick, accent = accent, compact = true)
        }
    }
}

@Composable
fun UnsupportedCapabilityBanner(
    title: String,
    reason: String,
    modifier: Modifier = Modifier
) {
    val tokens = LocalSpatialTokens.current
    SpatialGlassSurface(modifier = modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = tokens.textTertiary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                Text(reason, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
            }
        }
    }
}

@Composable
fun CapabilityBadge(status: CapabilityStatus) {
    val tokens = LocalSpatialTokens.current
    val (label, color) = when (status) {
        CapabilityStatus.AVAILABLE -> "可用" to tokens.accentGreen
        CapabilityStatus.REQUIRES_ADB -> "需 ADB 授权" to tokens.accentCyan
        CapabilityStatus.REQUIRES_PERMISSION -> "需系统权限" to tokens.accentAmber
        CapabilityStatus.NEEDS_VERIFICATION -> "需真机验证" to tokens.accentPurple
        CapabilityStatus.UNSUPPORTED -> "平台限制" to tokens.accentRed
    }
    StatusChip(label = label, color = color)
}

@Composable
fun DangerousConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "确认执行",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalSpatialTokens.current
    Dialog(onDismissRequest = onDismiss) {
        QuestPrompt(
            title = title,
            message = message,
            containerColor = tokens.panelBaseColor,
            modifier = Modifier.widthIn(max = 320.dp),
            badge = {
                Icon(
                    Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = tokens.accentRed,
                    modifier = Modifier.size(44.dp)
                )
            },
            border = null
        ) {
            HorizontalDivider(thickness = 1.dp, color = Color.White.copy(alpha = 0.19f))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                QuestPromptAction(
                    label = confirmLabel,
                    role = QuestPromptRole.DESTRUCTIVE,
                    onClick = onConfirm
                )
                QuestPromptAction(
                    label = "取消",
                    role = QuestPromptRole.SECONDARY,
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
fun GrantedBadge(granted: Boolean) {
    val tokens = LocalSpatialTokens.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
            contentDescription = null,
            tint = if (granted) tokens.accentGreen else tokens.accentAmber,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = if (granted) "已授权" else "未授权",
            style = MaterialTheme.typography.labelMedium,
            color = if (granted) tokens.accentGreen else tokens.accentAmber
        )
    }
}
