package com.omniquest.app.nav

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.core.designsystem.LocalSpatialHazeState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialDims
import com.omniquest.core.designsystem.SpatialPanelSnapshot
import com.omniquest.core.designsystem.spatialGlassEffect
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val TabBarLabelColor = Color(0xF5FFFFFF)

/**
 * 主窗口之外、钉在左侧的纵向悬浮导航胶囊（对齐 `quest-ui` Tab Bar，同时保留双层 Haze 模糊）。
 *
 * 1. 窗口尺寸永久固定，展开/收起只做内部宽度动画（68dp ↔ 156dp），左边缘锚定不动。
 * 2. 底层 `hazeSource` 铺环境玻璃底 + 主窗口重叠区位图快照；上层 `spatialGlassEffect` 用 26dp 模糊消费。
 * 3. 在 Horizon OS 的 `SpatialWindow` 上不依赖每项独立的 `MutableInteractionSource` 悬停状态
 *    （系统在跨窗移出时常丢 `ACTION_HOVER_EXIT` 导致多项高亮卡死），改为单一坐标级悬停状态 +
 *    主窗口指针通知 + 空闲兜底收起，保证任意时刻最多只高亮 1 项且移出立刻收起。
 */
@Composable
fun QuestNavPill(
    selected: TopLevelCategory,
    onSelect: (TopLevelCategory) -> Unit,
    modifier: Modifier = Modifier,
    panelBaseColorOverride: Color? = null
) {
    val tokens = LocalSpatialTokens.current
    val density = LocalDensity.current

    val shape = RoundedCornerShape(34.dp)
    val panelBaseColor = panelBaseColorOverride ?: tokens.panelBaseColor

    val entries = TopLevelCategory.entries
    var pointerHovered by remember { mutableStateOf(false) }
    var hoveredCategory by remember { mutableStateOf<TopLevelCategory?>(null) }
    var pressedCategory by remember { mutableStateOf<TopLevelCategory?>(null) }
    var lastPointerEventMs by remember { mutableLongStateOf(0L) }

    // 主窗口收到任何指针事件时立即收起并清除残留悬停高亮。
    val clearToken = QuestNavState.navHoverClearToken
    LaunchedEffect(clearToken) {
        if (clearToken > 0L) {
            pointerHovered = false
            hoveredCategory = null
            pressedCategory = null
        }
    }

    // 兜底：若指针直接移出到空白空间且 Horizon OS 丢了 ACTION_HOVER_EXIT，
    // 超过 1.2s 无任何指针事件且未按下时自动收起并清除高亮。
    LaunchedEffect(pointerHovered, lastPointerEventMs, pressedCategory) {
        if (pointerHovered && pressedCategory == null) {
            delay(1200L)
            if (SystemClock.uptimeMillis() - lastPointerEventMs >= 1150L && pressedCategory == null) {
                pointerHovered = false
                hoveredCategory = null
            }
        }
    }

    val expanded = pointerHovered
    LaunchedEffect(expanded) {
        QuestNavState.navExpanded = expanded
    }

    val navWidth by animateDpAsState(
        targetValue = if (expanded) SpatialDims.NavPillExpandedWidth else SpatialDims.NavPillCollapsedWidth,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "omni_nav_width"
    )
    val labelAlpha by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f),
        label = "omni_nav_label_alpha"
    )

    val hazeState = remember { HazeState() }
    val overlapStartPx = with(density) {
        (SpatialDims.AttachedWindowGap + SpatialDims.NavPillCollapsedWidth).toPx()
    }
    val collapsedWidthPx = with(density) { SpatialDims.NavPillCollapsedWidth.toPx() }
    val itemPadPx = with(density) { SpatialDims.NavPillItemSpacing.toPx() }
    val itemHeightPx = with(density) { SpatialDims.NavPillItemHeight.toPx() }
    val itemStepPx = itemHeightPx + itemPadPx

    fun categoryAtY(y: Float): TopLevelCategory? {
        val relY = y - itemPadPx
        if (relY < 0f) return null
        val index = (relY / itemStepPx).toInt()
        if (index !in entries.indices) return null
        val withinItem = relY - index * itemStepPx
        return if (withinItem in 0f..itemHeightPx) entries[index] else null
    }

    CompositionLocalProvider(LocalSpatialHazeState provides hazeState) {
        // 外层容器占满固定 188dp 窗口，但不挂 pointerInput：
        // 避免指针仅滑过主窗口左边缘（右侧透明重叠区）时误触展开或抢占点击。
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(SpatialDims.NavWindowShadowPad),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(navWidth)
                    .fillMaxSize()
                    .clip(shape)
                    .pointerInput(entries) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull()
                                val now = SystemClock.uptimeMillis()
                                when (event.type) {
                                    PointerEventType.Enter, PointerEventType.Move -> {
                                        val x = change?.position?.x ?: Float.MAX_VALUE
                                        // 未展开时仅响应主窗口外侧 68dp 胶囊区，防止收起动画残影被移向主窗口的光标重新激活。
                                        if (!pointerHovered && x > collapsedWidthPx) continue
                                        lastPointerEventMs = now
                                        pointerHovered = true
                                        hoveredCategory = change?.let { categoryAtY(it.position.y) }
                                    }
                                    PointerEventType.Press -> {
                                        val x = change?.position?.x ?: Float.MAX_VALUE
                                        if (!pointerHovered && x > collapsedWidthPx) continue
                                        lastPointerEventMs = now
                                        pointerHovered = true
                                        hoveredCategory = change?.let { categoryAtY(it.position.y) }
                                    }
                                    PointerEventType.Exit -> {
                                        pointerHovered = false
                                        hoveredCategory = null
                                        pressedCategory = null
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
            ) {
                // 第 1 层：Haze 模糊输入源（环境玻璃底 + 主窗口重叠区位图快照）
                Box(
                    Modifier
                        .matchParentSize()
                        .hazeSource(hazeState)
                        .drawBehind {
                            drawRect(panelBaseColor)
                            val snapshot = SpatialPanelSnapshot.bitmap
                            val panelSize = SpatialPanelSnapshot.sizePx
                            if (snapshot != null &&
                                panelSize.width > 0 &&
                                panelSize.height > 0 &&
                                size.width > overlapStartPx
                            ) {
                                val overlapW = (size.width - overlapStartPx).roundToInt().coerceAtLeast(1)
                                val navH = size.height.roundToInt().coerceAtLeast(1)
                                val scaleX = snapshot.width.toFloat() / panelSize.width
                                val scaleY = snapshot.height.toFloat() / panelSize.height
                                val srcY = (((panelSize.height - navH) * 0.5f) * scaleY)
                                    .roundToInt()
                                    .coerceIn(0, (snapshot.height - 1).coerceAtLeast(0))
                                val srcW = (overlapW * scaleX)
                                    .roundToInt()
                                    .coerceIn(1, snapshot.width.coerceAtLeast(1))
                                val srcH = (navH * scaleY)
                                    .roundToInt()
                                    .coerceIn(1, snapshot.height.coerceAtLeast(1))
                                drawImage(
                                    image = snapshot,
                                    srcOffset = IntOffset(0, srcY),
                                    srcSize = IntSize(srcW, srcH),
                                    dstOffset = IntOffset(overlapStartPx.roundToInt(), 0),
                                    dstSize = IntSize(overlapW, navH)
                                )
                            }
                        }
                )

                // 第 2 层：Haze 磨砂面板 + 单一状态驱动的导航条目
                Column(
                    modifier = Modifier
                        .matchParentSize()
                        .spatialGlassEffect(
                            panelBaseColor = panelBaseColor,
                            enabled = true,
                            blurRadius = SpatialDims.GlassBlurRadius
                        )
                        .selectableGroup()
                        .padding(SpatialDims.NavPillItemSpacing),
                    verticalArrangement = Arrangement.spacedBy(SpatialDims.NavPillItemSpacing, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.Start
                ) {
                    entries.forEach { cat ->
                        val isSelected = cat == selected
                        val isHovered = cat == hoveredCategory
                        val isPressed = cat == pressedCategory
                        val active = isHovered || isPressed
                        val fill by animateColorAsState(
                            targetValue = Color.White.copy(
                                alpha = when {
                                    isPressed -> 0.22f
                                    isSelected && active -> 0.18f
                                    isSelected -> 0.12f
                                    active -> 0.08f
                                    else -> 0f
                                }
                            ),
                            label = "omni_nav_item_fill"
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(SpatialDims.NavPillItemHeight)
                                .clip(CircleShape)
                                .background(fill)
                                .semantics {
                                    contentDescription = cat.label
                                    role = Role.Tab
                                    semanticsSelected = isSelected
                                }
                                .pointerInput(cat) {
                                    detectTapGestures(
                                        onPress = { offset ->
                                            if (!pointerHovered && offset.x > collapsedWidthPx) {
                                                return@detectTapGestures
                                            }
                                            pressedCategory = cat
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                if (pressedCategory == cat) pressedCategory = null
                                            }
                                        },
                                        onTap = { offset ->
                                            if (!pointerHovered && offset.x > collapsedWidthPx) {
                                                return@detectTapGestures
                                            }
                                            onSelect(cat)
                                        }
                                    )
                                },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier
                                        .size(44.dp)
                                        .graphicsLayer {
                                            alpha = if (isSelected || active) 0.96f else 0.62f
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = cat.icon,
                                        contentDescription = null,
                                        tint = TabBarLabelColor,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                if (expanded || labelAlpha > 0.01f) {
                                    Text(
                                        text = cat.label,
                                        color = TabBarLabelColor,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 6.dp)
                                            .graphicsLayer { alpha = labelAlpha }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
