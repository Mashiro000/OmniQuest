package com.omniquest.app.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import com.omniquest.core.designsystem.SpatialDims
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 主窗口骨架 + 一级导航宿主。
 *
 * 规则 1 要求一级导航锚在**主窗口外侧**。这里按设备能力选择实现：
 * 1. 头显面板（Horizon OS / Quest）：走 [QuestSpatialScene]，用 Meta Spatial SDK 的
 *    `SpatialScene` + `SpatialWindow` 把导航胶囊作为贴附子窗口钉在主面板左侧，
 *    主窗口移动/旋转/缩放时窗口跟随，页面切换只换内容不重建空间窗口。
 * 2. 普通 Android 设备 / Spatial SDK 不可用时：退回主窗口内嵌布局。同一套胶囊视觉
 *    与全部交互能力都保留，只是位置退到主窗口左下角——功能不降级。
 */
@Composable
fun QuestNavShell(
    selected: TopLevelCategory,
    onSelect: (TopLevelCategory) -> Unit,
    content: @Composable (startInset: Dp) -> Unit
) {
    val context = LocalContext.current
    val canDetach = remember(context) { QuestNavState.isXrHeadset() }

    if (canDetach) {
        QuestSpatialScene(selected = selected, onSelect = onSelect) {
            content(0.dp)
        }
    } else {
        // Reserve the collapsed rail only. Hover expansion must not relayout the page.
        val pad = SpatialDims.NavWindowShadowPad
        val count = TopLevelCategory.entries.size
        val height = SpatialDims.NavPillItemHeight * count +
            SpatialDims.NavPillItemSpacing * (count + 1) + pad * 2
        Box(Modifier.fillMaxSize()) {
            content(SpatialDims.NavPillCollapsedWidth + pad * 2)
            QuestNavPill(
                selected = selected,
                onSelect = onSelect,
                modifier = Modifier.align(Alignment.BottomStart)
                    .size(SpatialDims.NavPillExpandedWidth + pad * 2, height)
            )
        }
    }
}
