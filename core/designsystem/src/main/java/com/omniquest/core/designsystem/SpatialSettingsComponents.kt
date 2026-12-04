package com.omniquest.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.material3.Icon
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设置页分组卡片。
 *
 * 对应 Quest 移植规则第 1 节「同组设置用细分隔线」与 `interface-patterns.md`
 * 「设置项与分组卡片用 16dp 连续圆角、分组标题 19sp 粗体纯白」。
 * 分组标题位于卡片上方，卡片本体为内凹半透明玻璃。
 */
@Composable
fun SpatialSettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = LocalSpatialTokens.current
    val shape = SmoothRoundedCornerShape(SpatialDims.GroupCornerRadius)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 22.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = SpatialDims.SettingRowPaddingStart, end = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 分组标题：19sp 粗体纯白。
            Text(
                text = title,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.textPrimary
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    if (tokens.isDark) Color.Black.copy(alpha = 0.28f)
                    else Color.White.copy(alpha = 0.42f)
                )
        ) {
            content()
        }

        if (!description.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = SpatialDims.SettingRowPaddingStart, end = 20.dp, top = 8.dp)
            ) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = tokens.textTertiary)
            }
        }
    }
}

/**
 * 分组内的单条设置项。
 *
 * 规则 1：最小高度 60dp、上下各 12dp、左侧 20dp、右侧 16dp、标题 16sp Medium。
 */
@Composable
fun SpatialSettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showDivider: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null
) {
    val tokens = LocalSpatialTokens.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SpatialDims.SettingRowMinHeight)
                .padding(
                    start = SpatialDims.SettingRowPaddingStart,
                    end = SpatialDims.SettingRowPaddingEnd,
                    top = SpatialDims.SettingRowVerticalPadding,
                    bottom = SpatialDims.SettingRowVerticalPadding
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.textPrimary
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                }
            }
            trailing?.invoke()
        }
        content?.let {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = SpatialDims.SettingRowPaddingStart,
                        end = SpatialDims.SettingRowPaddingEnd,
                        bottom = SpatialDims.SettingRowVerticalPadding
                    )
            ) { it() }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = SpatialDims.SettingRowPaddingStart),
                thickness = 1.dp,
                color = tokens.divider
            )
        }
    }
}

data class SpatialSidebarItem(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val badge: String? = null,
    val group: String? = null
)

private val VisionSidebarIconBlue = Color(0xFF0091FF)

@Composable
fun SpatialCategorySidebar(
    title: String,
    items: List<SpatialSidebarItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    headerTrailing: (@Composable () -> Unit)? = null
) {
    val tokens = LocalSpatialTokens.current
    val sidebarTint = if (tokens.isDark) Color(0x38000000) else Color(0x14000000)
    Column(
        modifier
            .width(SpatialDims.SidebarWidth)
            .fillMaxHeight()
            .background(sidebarTint)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                title,
                color = tokens.textPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            headerTrailing?.invoke()
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items.forEachIndexed { index, entry ->
                if (entry.group != null && entry.group != items.getOrNull(index - 1)?.group) {
                    item(key = "group-${entry.id}") {
                        Text(entry.group, color = tokens.textSecondary, fontSize = 13.sp,
                            modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp))
                    }
                }
                item(key = entry.id) {
                    SpatialCategoryRow(
                        label = entry.label,
                        selected = entry.id == selectedId,
                        onClick = { onSelect(entry.id) },
                        icon = entry.icon,
                        badge = entry.badge
                    )
                }
            }
        }
    }
}

@Composable
fun SpatialCategoryRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    badge: String? = null
) {
    val tokens = LocalSpatialTokens.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val background by animateColorAsState(
        when {
            pressed -> tokens.textPrimary.copy(alpha = 0.18f)
            selected -> tokens.textPrimary.copy(alpha = 0.12f)
            hovered || focused -> tokens.textPrimary.copy(alpha = 0.07f)
            else -> Color.Transparent
        },
        label = "SpatialCategoryRowBg"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(CircleShape)
            .background(background)
            .hoverable(interaction)
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        icon?.let {
            Icon(
                it,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = VisionSidebarIconBlue
            )
        }
        Text(
            text = label,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        badge?.let {
            Text(
                text = it,
                fontSize = 15.sp,
                color = tokens.textSecondary,
                maxLines = 1
            )
        }
    }
}
