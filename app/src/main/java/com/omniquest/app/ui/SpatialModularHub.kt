package com.omniquest.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 跟踪当前是否处于二级详情页（引用计数），自动隐藏 MainActivity 外层一级标题，杜绝切换瞬间的双层标题栏。 */
object SpatialSubPageHostState {
    private val _activeCount = MutableStateFlow(0)
    private val _inSubPage = MutableStateFlow(false)
    val inSubPage: StateFlow<Boolean> = _inSubPage.asStateFlow()

    fun enter() {
        val next = _activeCount.value + 1
        _activeCount.value = next
        _inSubPage.value = next > 0
    }

    fun exit() {
        val next = (_activeCount.value - 1).coerceAtLeast(0)
        _activeCount.value = next
        _inSubPage.value = next > 0
    }

    fun setInSubPage(active: Boolean) {
        if (active) enter() else exit()
    }
}

@Composable
fun RegisterSpatialSubPageActive(active: Boolean) {
    DisposableEffect(active) {
        if (active) SpatialSubPageHostState.enter()
        onDispose {
            if (active) SpatialSubPageHostState.exit()
        }
    }
}

data class MasterDetailNavItem(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val countText: String = ""
)

data class SpatialHeroMetric(
    val value: String,
    val subtitle: String
)

data class SpatialRailSegment(
    val weight: Float,
    val color: Color,
    val label: String,
    val valueText: String
)

/**
 * 统一顶部无边框快捷 Hero（与智能总览顶部保持一致的空间视觉语言）：
 * - 上排 3 个核心实时指标 + 极细竖向分割线
 * - 下排分段容量/状态光轨 + 图例 + 右侧克制快捷按钮
 */
@Composable
fun SpatialModularHero(
    metrics: List<SpatialHeroMetric>,
    railSegments: List<SpatialRailSegment>,
    actionLabel: String,
    actionEnabled: Boolean = true,
    statusNotice: String? = null,
    onActionClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            metrics.take(3).forEachIndexed { index, m ->
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = if (index == 0) 0.dp else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = m.value,
                        color = Color.White,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.6).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = m.subtitle,
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    railSegments.forEach { seg ->
                        Box(
                            modifier = Modifier
                                .weight(seg.weight.coerceAtLeast(0.04f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(seg.color)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    railSegments.forEach { seg ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(seg.color))
                            Text(
                                text = "${seg.label} ${seg.valueText}",
                                color = Color.White.copy(alpha = 0.76f),
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
                if (!statusNotice.isNullOrBlank()) {
                    Text(
                        text = statusNotice,
                        color = Color(0xFFBAE6FD),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (actionEnabled) Color.White.copy(alpha = 0.22f)
                        else Color.White.copy(alpha = 0.08f)
                    )
                    .clickable(enabled = actionEnabled, onClick = onActionClick)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = actionLabel,
                    color = if (actionEnabled) Color.White else Color.White.copy(alpha = 0.45f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * 统一无硬边框丝绒大分类模块卡（点进去就是该大分类的二级详细功能页）。
 */
@Composable
fun SpatialCategoryModuleCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    badge: String? = null,
    height: Dp? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val velvetyCardBrush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.13f),
            Color.White.copy(alpha = 0.06f)
        )
    )
    Column(
        modifier = modifier
            .then(if (height != null) Modifier.height(height) else Modifier.fillMaxHeight())
            .clip(RoundedCornerShape(16.dp))
            .background(velvetyCardBrush)
            .clickable(onClick = onClick)
            .padding(22.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            if (!badge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.11f))
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = badge,
                        color = Color.White.copy(alpha = 0.86f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.66f),
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 二级详细功能页统一单行顶栏：
 * - 左：极简 `< 返回`（无厚重边框）
 * - 中：居中轻量模块名
 * - 右：搜索 / 刷新 / 快捷操作
 */
@Composable
fun SpatialSubPageTopBar(
    title: String,
    backLabel: String = "返回",
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    RegisterSpatialSubPageActive(true)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 10.dp)
            .height(40.dp)
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onBack)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.84f),
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = backLabel,
                color = Color.White.copy(alpha = 0.86f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Text(
            text = title,
            color = Color.White.copy(alpha = 0.86f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.Center)
        )

        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            trailing()
        }
    }
}

/**
 * CleanMyMac 风格二级页面无边框双栏 Master-Detail 骨架：
 * - 左侧细分类列（无卡片硬框，仅选中项有柔和丝绒高亮底 + 计数）
 * - 极细竖向微光分割线
 * - 右侧直接展示选中项内容，分类名称由左栏显示
 */
@Composable
fun SpatialMasterDetailShell(
    sectionTitle: String,
    backLabel: String = "返回",
    onBack: () -> Unit,
    topBarTrailing: @Composable () -> Unit = {},
    navItems: List<MasterDetailNavItem>,
    selectedId: String,
    onSelectNav: (String) -> Unit,
    detailContent: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SpatialSubPageTopBar(
            title = sectionTitle,
            backLabel = backLabel,
            onBack = onBack,
            trailing = topBarTrailing
        )

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(42.dp)
        ) {
            // 左侧分类导航列（无外框，选中项柔和丝绒高亮；项目多时支持纵向滚动）
            Column(
                modifier = Modifier
                    .weight(0.28f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                navItems.forEach { item ->
                    val selected = item.id == selectedId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { onSelectNav(item.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = if (selected) 0.96f else 0.66f),
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = item.title,
                            color = Color.White.copy(alpha = if (selected) 0.98f else 0.74f),
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.countText.isNotBlank()) {
                            Text(
                                text = item.countText,
                                color = Color.White.copy(alpha = if (selected) 0.82f else 0.48f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(0.72f)
                    .fillMaxHeight()
                    .padding(bottom = 18.dp)
            ) {
                detailContent()
            }
        }
    }
}
