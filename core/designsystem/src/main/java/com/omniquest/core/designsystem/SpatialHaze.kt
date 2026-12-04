package com.omniquest.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/**
 * 规则 2 的「双层 Haze」材质所共享的 [HazeState]。
 *
 * 只在主窗口提供：页面内容用 [spatialGlassSource] 注册为模糊源，
 * 侧栏与底部悬浮工具栏用 [spatialGlassEffect] 消费它。
 */
val LocalSpatialHazeState = staticCompositionLocalOf<HazeState?> { null }

/**
 * 把本节点标记为下层（被模糊）画面。
 *
 * 必须是 [spatialGlassEffect] 节点的**兄弟节点**而非父节点，
 * Haze 无法模糊嵌套在自己内部的源。
 *
 * @param backgroundColor 铺在内容下方的不透明底色，让被记录的模糊层不透出未模糊的 XR 背景。
 */
@Composable
fun Modifier.spatialGlassSource(backgroundColor: Color = Color.Unspecified): Modifier {
    val state = LocalSpatialHazeState.current ?: return this
    return hazeSource(state)
        .then(
            if (backgroundColor.alpha > 0f) Modifier.background(backgroundColor) else Modifier
        )
}

/**
 * 把本节点渲染成磨砂玻璃面板，模糊由 [spatialGlassSource] 标记的下层画面。
 *
 * 参数取值照 Quest 移植规则节 2：`backgroundColor = animatedPanelBaseColor`、
 * `blurRadius = 26.dp`、`tints = listOf(HazeTint(base.copy(alpha = 0.45f)))`、`noiseFactor = 0f`。
 * 系统不支持窗口级模糊时退化为足够对比度的不透明底色，仍保留导航与选中态。
 *
 * @param panelBaseColor 环境玻璃底色，用于防止透出未模糊的 XR 背景。
 * @param enabled 关闭时（例如低性能开销模式）退回纯底色。
 */
@Composable
fun Modifier.spatialGlassEffect(
    panelBaseColor: Color,
    enabled: Boolean = true,
    blurRadius: Dp = SpatialDims.GlassBlurRadius
): Modifier {
    val state = LocalSpatialHazeState.current
    if (state == null || !enabled) {
        return this.background(panelBaseColor)
    }
    return hazeEffect(state = state) {
        backgroundColor = panelBaseColor
        this.blurRadius = blurRadius
        tints = listOf(HazeTint(panelBaseColor.copy(alpha = 0.45f)))
        noiseFactor = 0f
    }
}
