package com.omniquest.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.questui.QuestButton
import dev.questui.QuestButtonShape
import dev.questui.QuestButtonSize
import dev.questui.QuestScrollIndicator
import dev.questui.QuestSectionHeader
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTheme
import dev.questui.QuestToggle

/**
 * 与 ShizukuScreen 完全统一的 VisionOS 独立工具窗口设计原语：
 * - 宽敞的 92dp 顶部标题栏 + 56dp 两侧呼吸留白
 * - 268dp 半透明左侧导航栏（CircleShape 选中态 + #0091FF 图标 + 分组标题）
 * - 分组标题位于卡片外部（19sp SemiBold），卡片内部采用 Inset Grouped Table（Color(0x1F000000) + 1dp 细分隔线）
 * - 干净克制的控件密度，拒绝堆砌彩色标签与冗余按钮
 */
internal val LocalVelvetSurfaceMode = staticCompositionLocalOf { false }

internal object VisionTokens {
    val TextPrimary = Color(0xF5FFFFFF)
    val TextSecondary = Color(0xA6FFFFFF)
    val TextTertiary = Color(0x73FFFFFF)
    val Divider = Color(0x12FFFFFF)
    val SidebarTint = Color(0x38000000)
    val TableSurface = Color(0x1F000000)
    val SidebarIconBlue = Color(0xFF0091FF)
    val Green = Color(0xFF30D158)
    val Amber = Color(0xFFFFB340)
    val Red = Color(0xFFFF5A52)
    val Blue = Color(0xFF5AC8FA)
    val Purple = Color(0xFFBF5AF2)
    val PromptSurface = Color(0xEB262626)
}

internal data class VisionNavEntry(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val count: String? = null,
    val group: String = ""
)

internal enum class VisionButtonStyle { Primary, Secondary, Destructive }

@Composable
internal fun VisionToolSplitPane(
    windowTitle: String,
    pageTitle: String,
    navEntries: List<VisionNavEntry>,
    selectedId: String,
    onSelectNav: (String) -> Unit,
    showBackButton: Boolean = false,
    onBack: (() -> Unit)? = null,
    bannerMessage: String? = null,
    onDismissBanner: (() -> Unit)? = null,
    titleAlignStart: Boolean = false,
    headerLeading: @Composable RowScope.() -> Unit = {},
    headerActions: @Composable RowScope.() -> Unit = {},
    sidebarFooter: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    QuestTheme {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxWidth < 740.dp
            var showCompactDetail by rememberSaveable { mutableStateOf(false) }
            val tableInset = when {
                maxWidth >= 960.dp -> 56.dp
                maxWidth >= 740.dp -> 36.dp
                else -> 24.dp
            }

            BackHandler(enabled = showBackButton || (compact && showCompactDetail)) {
                if (showBackButton && onBack != null) onBack()
                else showCompactDetail = false
            }

            Row(Modifier.fillMaxSize()) {
                if (!compact || !showCompactDetail) {
                    Column(
                        Modifier
                            .then(if (compact) Modifier.fillMaxWidth() else Modifier.width(268.dp))
                            .fillMaxHeight()
                            .background(VisionTokens.SidebarTint)
                            .selectableGroup()
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(92.dp)
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = windowTitle,
                                color = VisionTokens.TextPrimary,
                                fontSize = 28.sp,
                                lineHeight = 34.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val sidebarScroll = rememberScrollState()
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(sidebarScroll)
                            ) {
                                var lastGroup = ""
                                navEntries.forEach { entry ->
                                    if (entry.group.isNotBlank() && entry.group != lastGroup) {
                                        lastGroup = entry.group
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .height(52.dp)
                                                .padding(horizontal = 24.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                entry.group,
                                                color = VisionTokens.TextPrimary,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    VisionSidebarItemRow(
                                        label = entry.label,
                                        icon = entry.icon,
                                        selected = selectedId == entry.id,
                                        count = entry.count,
                                        onClick = {
                                            onSelectNav(entry.id)
                                            showCompactDetail = true
                                        }
                                    )
                                }
                                Spacer(Modifier.height(16.dp))
                            }
                            QuestScrollIndicator(
                                state = sidebarScroll,
                                label = "侧栏滚动",
                                modifier = Modifier.align(Alignment.CenterEnd).padding(vertical = 8.dp)
                            )
                        }

                        if (sidebarFooter != null) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                color = VisionTokens.Divider
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                content = sidebarFooter
                            )
                        }
                    }
                }

                if (!compact || showCompactDetail) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        // 92dp 标题栏 + 右上角操作区
                        if (titleAlignStart) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(92.dp)
                                    .padding(horizontal = tableInset),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (showBackButton && onBack != null) {
                                    VisionCircleGlassButton(contentDescription = "返回", onClick = onBack) {
                                        Icon(
                                            Icons.Rounded.ArrowBackIosNew,
                                            contentDescription = null,
                                            tint = VisionTokens.TextPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else if (compact) {
                                    VisionCircleGlassButton(contentDescription = "返回", onClick = { showCompactDetail = false }) {
                                        Icon(
                                            Icons.Rounded.ArrowBackIosNew,
                                            contentDescription = null,
                                            tint = VisionTokens.TextPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = pageTitle,
                                    modifier = Modifier.weight(1f),
                                    color = VisionTokens.TextPrimary,
                                    fontSize = 28.sp,
                                    lineHeight = 34.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    content = headerActions
                                )
                            }
                        } else {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(92.dp)
                                    .padding(horizontal = 28.dp)
                            ) {
                                if (showBackButton && onBack != null) {
                                    Row(
                                        Modifier.align(Alignment.CenterStart),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        VisionCircleGlassButton(contentDescription = "返回", onClick = onBack) {
                                            Icon(
                                                Icons.Rounded.ArrowBackIosNew,
                                                contentDescription = null,
                                                tint = VisionTokens.TextPrimary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                } else if (compact) {
                                    Row(
                                        Modifier.align(Alignment.CenterStart),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        VisionCircleGlassButton(contentDescription = "返回", onClick = { showCompactDetail = false }) {
                                            Icon(
                                                Icons.Rounded.ArrowBackIosNew,
                                                contentDescription = null,
                                                tint = VisionTokens.TextPrimary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Row(
                                        Modifier.align(Alignment.CenterStart),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        content = headerLeading
                                    )
                                }

                                Text(
                                    text = pageTitle,
                                    modifier = Modifier.align(Alignment.Center),
                                    color = VisionTokens.TextPrimary,
                                    fontSize = 28.sp,
                                    lineHeight = 34.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                Row(
                                    Modifier.align(Alignment.CenterEnd),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    content = headerActions
                                )
                            }
                        }

                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = tableInset)
                        ) {
                            AnimatedVisibility(
                                visible = !bannerMessage.isNullOrBlank(),
                                enter = fadeIn(),
                                exit = fadeOut()
                            ) {
                                bannerMessage?.let { text ->
                                    VisionMessageBanner(
                                        text = text,
                                        onDismiss = onDismissBanner ?: {},
                                        modifier = Modifier.padding(bottom = 18.dp)
                                    )
                                }
                            }

                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                content()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VisionContentList(
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 72.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
        content = content
    )
}

@Composable
internal fun VisionSidebarItemRow(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    count: String?,
    onClick: () -> Unit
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
        label = "VisionSidebarBg"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(CircleShape)
            .background(bg)
            .selectable(
                selected = selected,
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = VisionTokens.SidebarIconBlue,
            modifier = Modifier.size(21.dp)
        )
        Text(
            label,
            Modifier.weight(1f),
            color = VisionTokens.TextPrimary,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        count?.let {
            Text(it, color = VisionTokens.TextSecondary, fontSize = 14.sp)
        }
    }
}

/** 顶部状态 Hero 卡片（完全对齐 ShizukuStatusCard）。 */
@Composable
internal fun VisionHeroStatusCard(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    badgeText: String? = null,
    badgeColor: Color = accent,
    trailing: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null
) {
    val velvet = LocalVelvetSurfaceMode.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (velvet) Color.White.copy(alpha = 0.11f) else VisionTokens.TableSurface)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (leading != null) {
                leading()
            } else {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        title,
                        color = VisionTokens.TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!badgeText.isNullOrBlank()) {
                        VisionStatusBadge(badgeText, badgeColor)
                    }
                }
                Text(
                    subtitle,
                    color = VisionTokens.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            trailing?.invoke()
        }
    }
}

/** 分组容器：标题采用 dev.questui.QuestSectionHeader，内容在统一 16dp 圆角深玻璃表格中。 */
@Composable
internal fun VisionGroup(
    title: String? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val velvet = LocalVelvetSurfaceMode.current
    Column {
        if (!title.isNullOrBlank() || trailingHeader != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 8.dp, bottom = if (velvet) 8.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (!title.isNullOrBlank()) {
                    if (velvet) {
                        Text(
                            text = title,
                            color = Color.White.copy(alpha = 0.76f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        QuestSectionHeader(
                            title = title,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                trailingHeader?.invoke()
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (velvet) Color.White.copy(alpha = 0.09f) else VisionTokens.TableSurface),
            content = content
        )
    }
}

/** 标准单行列表项（对齐 ShizukuRow：干净、留白充足、单右侧控件）。 */
@Composable
internal fun VisionRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = VisionTokens.Blue,
    showDivider: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val bg by animateColorAsState(
        if (onClick != null && (hovered || focused)) Color.White.copy(alpha = 0.06f) else Color.Transparent,
        label = "VisionRowBg"
    )
    Column(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactions,
                        indication = null,
                        onClick = onClick
                    )
                } else Modifier
            )
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (leading != null) {
                leading()
            } else if (icon != null) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(iconTint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    color = VisionTokens.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        color = VisionTokens.TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            trailing?.invoke()
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = if (leading != null || icon != null) 68.dp else 20.dp, end = 20.dp),
                color = VisionTokens.Divider
            )
        }
    }
}

@Composable
internal fun VisionToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    showDivider: Boolean = false
) {
    VisionRow(
        title = title,
        subtitle = subtitle,
        showDivider = showDivider,
        trailing = {
            QuestToggle(checked = checked, onCheckedChange = onCheckedChange)
        }
    )
}

@Composable
internal fun VisionSliderTableRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    subtitle: String? = null,
    steps: Int = 0,
    showDivider: Boolean = false
) {
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, color = VisionTokens.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, color = VisionTokens.TextSecondary, fontSize = 13.sp)
                    }
                }
                Text(valueLabel, color = VisionTokens.TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            QuestSlider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = onValueChange,
                valueRange = valueRange,
                steps = steps,
                onValueChangeFinished = onValueChangeFinished,
                size = QuestSliderSize.Regular,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (showDivider) {
            HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), color = VisionTokens.Divider)
        }
    }
}

@Composable
internal fun VisionChevronTrailing(label: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!label.isNullOrBlank()) {
            Text(label, color = VisionTokens.TextSecondary, fontSize = 14.sp)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = VisionTokens.TextTertiary, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun VisionStatusBadge(text: String, color: Color) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(
            text,
            color = if (color == VisionTokens.TextSecondary) VisionTokens.TextSecondary else color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
internal fun VisionGlassActionButton(
    label: String,
    style: VisionButtonStyle = VisionButtonStyle.Secondary,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    if (style != VisionButtonStyle.Destructive) {
        QuestButton(
            label = label,
            onClick = onClick,
            modifier = modifier,
            size = QuestButtonSize.Regular,
            buttonShape = QuestButtonShape.Pill,
            selected = style == VisionButtonStyle.Primary,
            enabled = enabled,
            showBackground = true,
            leadingIcon = icon?.let { vec ->
                { tint -> Icon(vec, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp)) }
            }
        )
        return
    }
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val pressed by interactions.collectIsPressedAsState()
    val bg by animateColorAsState(
        when {
            !enabled -> VisionTokens.Red.copy(alpha = 0.16f)
            pressed || hovered || focused -> VisionTokens.Red.copy(alpha = 0.34f)
            else -> VisionTokens.Red.copy(alpha = 0.22f)
        },
        label = "VisionGlassDestructiveBg"
    )
    val textColor = Color(0xFFFF7A73)
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.38f)
            .height(44.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = textColor, modifier = Modifier.size(17.dp))
        }
        Text(
            label,
            color = textColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
internal fun VisionCircleGlassButton(
    contentDescription: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    QuestSymbolButton(
        onClick = onClick,
        size = QuestSymbolButtonSize.Regular,
        enabled = enabled,
        showBackground = true,
        contentDescription = contentDescription
    ) { _ ->
        content()
    }
}

@Composable
internal fun VisionMessageBanner(
    text: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.11f))
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(Icons.Rounded.Info, contentDescription = null, tint = VisionTokens.Blue, modifier = Modifier.size(18.dp))
        Text(text, color = VisionTokens.TextPrimary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
        QuestSymbolButton(
            onClick = onDismiss,
            size = QuestSymbolButtonSize.Small,
            showBackground = false,
            contentDescription = "关闭"
        ) { tint ->
            Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}
