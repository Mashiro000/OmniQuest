package com.omniquest.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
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
import androidx.compose.foundation.border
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
    val group: String? = null,
    val selectionAccent: Color? = null
)

private val VisionSidebarIconBlue = Color(0xFF0091FF)

@Composable
fun SpatialCategorySidebar(
    title: String,
    items: List<SpatialSidebarItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    seamless: Boolean = false,
    subtitle: String? = null,
    centerItems: Boolean = false,
    headerTrailing: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null
) {
    val tokens = LocalSpatialTokens.current
    val sidebarTint = when {
        seamless -> Color.Transparent
        tokens.isDark -> Color(0x38000000)
        else -> Color(0x14000000)
    }
    Column(
        modifier
            .width(SpatialDims.SidebarWidth)
            .fillMaxHeight()
            .background(sidebarTint)
    ) {
        if (title.isNotBlank() || !subtitle.isNullOrBlank() || headerTrailing != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        color = tokens.textPrimary,
                        fontSize = if (subtitle != null) 22.sp else 28.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            subtitle,
                            color = tokens.textSecondary.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                headerTrailing?.invoke()
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = if (centerItems) {
                androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)
            } else {
                androidx.compose.foundation.layout.PaddingValues(bottom = if (footer != null) 16.dp else 72.dp)
            },
            verticalArrangement = if (centerItems) {
                Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
            } else {
                Arrangement.spacedBy(2.dp)
            }
        ) {
            items.forEachIndexed { index, entry ->
                if (entry.group != null && entry.group != items.getOrNull(index - 1)?.group) {
                    item(key = "group-${entry.id}") {
                        Text(
                            text = entry.group,
                            color = Color.White.copy(alpha = 0.45f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(
                                start = 24.dp,
                                top = if (index == 0) 6.dp else 18.dp,
                                bottom = 6.dp
                            )
                        )
                    }
                }
                item(key = entry.id) {
                    SpatialCategoryRow(
                        label = entry.label,
                        selected = entry.id == selectedId,
                        onClick = { onSelect(entry.id) },
                        icon = entry.icon,
                        badge = entry.badge,
                        selectionAccent = entry.selectionAccent
                    )
                }
            }
        }
        footer?.invoke()
    }
}

// The capsule clips the reflections. Only the leading edge catches the light.
@Composable
private fun Modifier.deviceSelection(accent: Color, selected: Boolean): Modifier {
    val strength by animateFloatAsState(if (selected) 1f else 0f, tween(180), label = "deviceSelection")
    return drawWithCache {
        val tint = lerp(accent, Color.White, 0.50f)
        val fill = Brush.horizontalGradient(listOf(
            tint.copy(alpha = 0.18f), Color.White.copy(alpha = 0.065f), tint.copy(alpha = 0.10f)
        ))
        val glow = Brush.radialGradient(
            listOf(accent.copy(alpha = 0.24f), accent.copy(alpha = 0f)),
            center = Offset(26.dp.toPx(), size.height / 2), radius = size.height * 1.4f
        )
        val rim = Brush.linearGradient(
            listOf(tint.copy(alpha = 0.48f), tint.copy(alpha = 0.12f), tint.copy(alpha = 0f)),
            end = Offset(size.width * 0.62f, size.height * 1.8f)
        )
        val stroke = Stroke(1.6.dp.toPx())
        onDrawBehind {
            val alpha = strength
            if (alpha > 0f) {
                drawRect(fill, alpha = alpha)
                drawRect(glow, alpha = alpha)
                drawRoundRect(rim, cornerRadius = CornerRadius(size.height / 2), style = stroke, alpha = alpha)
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
    badge: String? = null,
    selectionAccent: Color? = null
) {
    val tokens = LocalSpatialTokens.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val background by animateColorAsState(
        when {
            selectionAccent != null && pressed -> tokens.textPrimary.copy(alpha = 0.14f)
            selectionAccent != null && (hovered || focused) -> tokens.textPrimary.copy(alpha = 0.07f)
            selectionAccent != null -> Color.Transparent
            pressed -> tokens.textPrimary.copy(alpha = 0.22f)
            selected -> tokens.textPrimary.copy(alpha = 0.16f)
            hovered || focused -> tokens.textPrimary.copy(alpha = 0.08f)
            else -> Color.Transparent
        },
        label = "SpatialCategoryRowBg"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .padding(horizontal = 14.dp, vertical = 2.dp)
            .clip(CircleShape)
            .background(background)
            .then(
                if (selectionAccent != null) {
                    Modifier.deviceSelection(selectionAccent, selected)
                } else if (selected) {
                    Modifier.border(
                        width = 1.dp,
                        brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.36f),
                                Color.White.copy(alpha = 0.10f)
                            )
                        ),
                        shape = CircleShape
                    )
                } else Modifier
            )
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
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        icon?.let {
            Icon(
                it,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (selected && selectionAccent != null) {
                    if (tokens.isDark) lerp(selectionAccent, Color.White, 0.55f)
                    else lerp(selectionAccent, Color.Black, 0.25f)
                } else if (tokens.isDark) {
                    if (selected) Color.White else Color.White.copy(alpha = 0.72f)
                } else {
                    if (selected) tokens.textPrimary else tokens.textSecondary
                }
            )
        }
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) tokens.textPrimary else tokens.textPrimary.copy(alpha = 0.80f),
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
