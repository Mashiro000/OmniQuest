package dev.izumi.appopsnext.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.questui.QuestSelectionItem
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape

private val NavTextPrimary = Color(0xF5FFFFFF)
private val NavTextSecondary = Color(0xA6FFFFFF)
private val NavCircleGlass = Color.White.copy(alpha = 0.13f)
private val NavBadgeRed = Color(0xFFFF453A)

/**
 * VisionOS Navigation Bar（Controls / Toolbar Top / Default / Trailing Buttons + Trailing Search）。
 * 严格遵循 vision os design for quest 的 92dp 顶部栏规范：
 * - 左侧：可选 44dp 圆形返回按钮 + 28sp SemiBold 标题（及可选副标题/用户切换器）
 * - 右侧：Trailing Search（QuestTextField Pill，位于右侧按钮群左侧）+ Trailing Buttons（44dp 圆形玻璃按钮）
 */
@Composable
fun VisionTopNavBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitleContent: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    searchPlaceholder: String = "搜索",
    trailingButtons: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) {
            VisionCircleNavButton(
                label = "返回",
                onClick = onBack,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowBackIosNew,
                    contentDescription = null,
                    tint = NavTextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                color = NavTextPrimary,
                fontSize = 26.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitleContent?.invoke()
        }

        // Trailing Search placed directly to the left of Trailing Buttons
        if (searchQuery != null && onSearchQueryChange != null) {
            QuestTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                label = searchPlaceholder,
                placeholder = searchPlaceholder,
                shape = QuestTextFieldShape.Pill,
                horizontalPadding = 12.dp,
                trailingPadding = 8.dp,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.width(240.dp),
                leading = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = NavTextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailing = if (searchQuery.isNotEmpty()) {
                    {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable { onSearchQueryChange("") }
                                .semantics { contentDescription = "清除搜索" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = null,
                                tint = NavTextPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                } else {
                    null
                },
            )
        }

        // Trailing Buttons (44dp circular VisionOS glass buttons)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = trailingButtons,
        )
    }
}

/** 44dp VisionOS 圆形玻璃工具栏按钮（QuestSelectionItem + CircleShape）。 */
@Composable
fun VisionCircleNavButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    badgeCount: Int = 0,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.size(44.dp)) {
        QuestSelectionItem(
            selected = selected,
            label = label,
            onClick = onClick,
            enabled = enabled,
            role = Role.Button,
            modifier = Modifier
                .size(44.dp)
                .background(
                    color = if (selected) Color.White.copy(alpha = 0.24f) else NavCircleGlass,
                    shape = CircleShape,
                ),
        ) {
            content()
        }
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(NavBadgeRed),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badgeCount.coerceAtMost(99).toString(),
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}
