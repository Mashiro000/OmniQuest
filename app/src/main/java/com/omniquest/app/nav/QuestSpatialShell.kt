package com.omniquest.app.nav

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omniquest.core.designsystem.SpatialDims
import metavrx.layout.compose.SpatialScene
import metavrx.layout.window.compose.SpatialWindow
import metavrx.layout.window.compose.layout.OffsetStep
import metavrx.layout.window.compose.layout.WindowAnchor
import metavrx.layout.window.compose.layout.WindowEdge
import metavrx.layout.window.compose.layout.WindowModifier
import metavrx.layout.window.compose.layout.anchor
import metavrx.layout.window.compose.layout.offset
import metavrx.layout.window.compose.layout.size

/**
 * 规则 1：一级导航必须锚定在主窗口**外侧**，并随主窗口移动/旋转/缩放一起跟随。
 *
 * 独立 Activity 窗口（[QuestAccessoryWindow]）只能让系统把它甩在自己的默认位置，
 * 表达不了「贴着主窗口左边」这种空间关系。所以正式路径改走 Meta Spatial SDK：
 * [SpatialScene] 让当前 Activity 成为空间场景宿主，[SpatialWindow] 把导航胶囊作为
 * **贴附子窗口**挂在主面板（parent）的 Start 边外侧。
 *
 * `SpatialWindow` 一旦创建，key 稳定、窗口尺寸固定，页面切换只换窗口内的内容，
 * 既不会销毁重建空间窗口，也不会推着主窗口位移——这正是 m01174 三的要求。
 */
@Composable
fun QuestSpatialScene(
    selected: TopLevelCategory,
    onSelect: (TopLevelCategory) -> Unit,
    content: @Composable () -> Unit
) {
    val panelBaseColor = com.omniquest.core.designsystem.LocalSpatialTokens.current.panelBaseColor
    val shadowPad = SpatialDims.NavWindowShadowPad
    // 规则 2：SpatialWindow 尺寸与位置永久固定，仅在内部做展开/收起宽度动画，
    // 保证外侧左边缘纹丝不动且展开流畅无卡顿。
    val windowWidth = SpatialDims.NavPillExpandedWidth + shadowPad * 2
    val entries = TopLevelCategory.entries.size
    val windowHeight = SpatialDims.NavPillItemHeight * entries +
        SpatialDims.NavPillItemSpacing * (entries + 1) + shadowPad * 2

    SpatialScene {
        Box(Modifier.fillMaxSize()) {
            content()

            val accessoryContext = rememberAccessoryContext()
            CompositionLocalProvider(LocalContext provides accessoryContext) {
                SpatialWindow(
                    key = NAV_WINDOW_KEY,
                    modifier = WindowModifier
                        .size(windowWidth, windowHeight)
                        // 子窗口 Start 边锚主面板 Start 边：左边缘锁死，展开只向右长。
                        .anchor(WindowAnchor(parent = WindowEdge.Start, child = WindowEdge.Start))
                        // 往主窗口左外侧推一个「可见胶囊宽 + 标准 17dp 间距 + 投影留白」，
                        // 让胶囊视觉上正好贴在主窗口外沿左侧。
                        // 关键几何：窗口宽 188dp 里，胶囊只占左侧 16dp 留白之后的 68dp（收起态），
                        // 右边还剩 ~87dp 是刻意留出来跟主窗口重叠的。窗口左边缘推到
                        // 「标准 17dp 间距 + 收起胶囊宽 + 16dp 阴影留白」之外，
                        // 效果就是：收起时胶囊右缘距主窗口 17dp，展开时向右长进重叠区，
                        // 那一块正好盖住主窗口内容，双层 Haze 的模糊才有东西可糊。
                        //
                        // x 的正方向实测：锚在 Start 边时正 x 朝窗口外侧（左），负值往内侧跑。
                        .offset(
                            x = SpatialDims.AttachedWindowGap +
                                SpatialDims.NavPillCollapsedWidth +
                                shadowPad +
                                QuestNavState.navOffsetDx.dp,
                            y = 0.dp,
                            z = OffsetStep.Near
                        )
                ) {
                    QuestNavPill(
                        selected = selected,
                        onSelect = onSelect,
                        panelBaseColorOverride = panelBaseColor
                    )
                }
            }
        }
    }
}

/**
 * 贴附窗口需要一个透明背景的 Context：窗口本身不该有底色，
 * 材质完全由窗口内的双层 Haze 决定。
 */
@Composable
private fun rememberAccessoryContext(): Context {
    val context = LocalContext.current
    return androidx.compose.runtime.remember(context) {
        ContextThemeWrapperTransparent(context)
    }
}

private fun ContextThemeWrapperTransparent(base: Context): Context =
    android.view.ContextThemeWrapper(base, com.omniquest.app.R.style.Theme_OmniQuest_SpatialGlass)

private const val NAV_WINDOW_KEY = "omniquest_left_nav"
