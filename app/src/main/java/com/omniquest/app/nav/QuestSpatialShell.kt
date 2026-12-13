package com.omniquest.app.nav

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
    // 窗口尺寸永久固定为展开宽，避免 Horizon OS 改变 SpatialWindow 尺寸时触发 Surface 重建和居中位移卡顿；
    // - 收起态：z = -OffsetStep.Near（立即落回主窗口后方，零延迟交还主窗口左侧点击，防止收起过程误触其他 Tab）
    // - 展开态：z = OffsetStep.Near（上浮到主窗口前方），原位向右丝滑展开。
    val windowWidth = SpatialDims.NavPillExpandedWidth + shadowPad * 2
    val windowZ = if (QuestNavState.navExpanded) OffsetStep.Near else -OffsetStep.Near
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
                        .offset(
                            x = SpatialDims.AttachedWindowGap +
                                SpatialDims.NavPillCollapsedWidth +
                                shadowPad +
                                QuestNavState.navOffsetDx.dp,
                            y = 0.dp,
                            z = windowZ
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
