package dev.izumi.appopsnext.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val VisionTextPrimary = Color(0xF5FFFFFF)
private val VisionTextSecondary = Color(0xA6FFFFFF)
private val VisionSidebarTint = Color(0x38000000)
private val VisionSidebarIconBlue = Color(0xFF0091FF)
private val VisionGreen = Color(0xFF30D158)
private val VisionAmber = Color(0xFFFFB340)
private val VisionRed = Color(0xFFFF5A52)

internal enum class AppOpsSidebarSection(
    val label: String,
    val icon: ImageVector,
    val advancedGroup: Boolean = false,
) {
    Apps("应用权限", Icons.Rounded.Apps),
    Permissions("按权限查看", Icons.Rounded.Security),
    Templates("权限模板", Icons.Rounded.Tune),
    History("权限历史", Icons.Rounded.History),
    Notifications("通知动态", Icons.Rounded.NotificationsActive),
    Experimental("高级功能", Icons.Rounded.Shield, advancedGroup = true),
    SavedHistory("历史持久化", Icons.Rounded.SaveAlt, advancedGroup = true),
    Settings("偏好与诊断", Icons.Rounded.Settings, advancedGroup = true),
}

/**
 * VisionOS Sidebar and Table 分栏容器，与 ShizukuScreen / InstallerXScreen / OpenSourceLicensesWindow
 * 保持完全一致的空间玻璃视觉规范（左侧半透明 Sidebar + 右侧内容 Table 视图）。
 */
@Composable
internal fun AppOpsVisionSplitPane(
    activeSection: AppOpsSidebarSection,
    connected: Boolean,
    connecting: Boolean,
    appCount: Int,
    templateCount: Int,
    notificationCount: Int,
    onSelectSection: (AppOpsSidebarSection) -> Unit,
    content: @Composable () -> Unit,
) {
    val statusColor = when {
        connected -> VisionGreen
        connecting -> VisionAmber
        else -> VisionRed
    }
    val statusLabel = when {
        connected -> "已连接"
        connecting -> "连接中"
        else -> "未连接"
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sidebarWidth = (maxWidth / 4).coerceIn(220.dp, 290.dp)
        val tableInset = ((maxWidth - sidebarWidth) * 0.03f).coerceIn(10.dp, 32.dp)

        Row(Modifier.fillMaxSize()) {
            // Left VisionOS Sidebar
            Column(
                Modifier
                    .width(sidebarWidth)
                    .fillMaxHeight()
                    .background(VisionSidebarTint)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "AppOpsNext",
                        Modifier.weight(1f),
                        color = VisionTextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        shape = CircleShape,
                        color = statusColor.copy(alpha = 0.20f),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusColor),
                            )
                            Text(statusLabel, color = VisionTextPrimary, fontSize = 12.sp)
                        }
                    }
                }

                AppOpsSidebarSection.entries
                    .filterNot { it.advancedGroup }
                    .forEach { section ->
                        val count = when (section) {
                            AppOpsSidebarSection.Apps -> appCount.takeIf { it > 0 }?.toString()
                            AppOpsSidebarSection.Templates -> templateCount.takeIf { it > 0 }?.toString()
                            AppOpsSidebarSection.Notifications -> notificationCount.takeIf { it > 0 }?.toString()
                            else -> null
                        }
                        AppOpsSidebarLabel(
                            label = section.label,
                            icon = section.icon,
                            selected = activeSection == section,
                            count = count,
                            onClick = { onSelectSection(section) },
                        )
                    }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "高级与系统",
                        color = VisionTextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                AppOpsSidebarSection.entries
                    .filter { it.advancedGroup }
                    .forEach { section ->
                        AppOpsSidebarLabel(
                            label = section.label,
                            icon = section.icon,
                            selected = activeSection == section,
                            count = null,
                            onClick = { onSelectSection(section) },
                        )
                    }

                Spacer(Modifier.height(24.dp))
            }

            // Right Table Pane
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = tableInset),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun AppOpsSidebarLabel(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    count: String?,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val bg by animateColorAsState(
        when {
            selected -> Color.White.copy(alpha = 0.12f)
            hovered || focused -> Color.White.copy(alpha = 0.07f)
            else -> Color.Transparent
        },
        label = "AppOpsSidebarItemBg",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(58.dp)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(CircleShape)
            .background(bg)
            .selectable(
                selected = selected,
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = VisionSidebarIconBlue,
            modifier = Modifier.size(22.dp),
        )
        Text(
            label,
            Modifier.weight(1f),
            color = VisionTextPrimary,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        count?.let {
            Text(it, color = VisionTextSecondary, fontSize = 14.sp)
        }
    }
}
