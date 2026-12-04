package com.omniquest.core.designsystem

import androidx.compose.ui.unit.dp

/**
 * Quest 移植规则的尺寸常量，集中在一处以便审计。
 *
 * 所有数值直接取自 `quest-porting-rules.md`：
 * 第 1 节（侧栏 268dp / 行高 48dp / 14dp 行内边距 / 4dp 间隔 / 60dp 设置项 /
 * 右区 36dp 外边距 / 20dp 左内边距 / 16dp 右内边距）、
 * 第 2 节（子窗口 17dp 标准间距）、第 3 节（48dp 最小热区）。
 */
object SpatialDims {
    /** 设置类页面的左侧分类栏参考宽度（规则 1）。 */
    val SidebarWidth = 268.dp

    /** 左侧分类行高（规则 1）。 */
    val SidebarRowHeight = 48.dp

    /** 左侧分类行内横向边距（规则 1）。 */
    val SidebarRowHorizontalPadding = 14.dp

    /** 相邻分类项间隔（规则 1）。 */
    val SidebarItemSpacing = 4.dp

    /** 右侧内容区两侧外边距（规则 1）。 */
    val ContentHorizontalMargin = 36.dp

    /** 右侧设置项最小高度（规则 1）。 */
    val SettingRowMinHeight = 60.dp

    /** 设置项上下内边距（规则 1）。 */
    val SettingRowVerticalPadding = 12.dp

    /** 设置项左侧内边距（规则 1）。 */
    val SettingRowPaddingStart = 20.dp

    /** 设置项右侧内边距（规则 1）。 */
    val SettingRowPaddingEnd = 16.dp

    /** 贴附子窗口与主窗口的标准间距（规则 2）。 */
    val AttachedWindowGap = 17.dp

    /** 主要操作的最小命中热区（规则 3）。 */
    val MinTouchTarget = 48.dp

    /** 空间面板与卡片的默认连续平滑圆角。 */
    val PanelCornerRadius = 28.dp

    /** 分组卡片（内凹表格）的连续平滑圆角。 */
    val GroupCornerRadius = 16.dp

    /** 底部悬浮工具栏与主窗口底边的重叠量（interface-patterns 第 10 行 `y = 20.dp`）。 */
    val ToolbarBottomOverlap = 20.dp

    /** 子窗口 Haze 模糊半径（规则 2）。 */
    val GlassBlurRadius = 26.dp

    // ---------------------------------------------------------------------
    // 外部悬浮导航栏（参考 Animeko QuestCameraGlass 的 leftNav 常量）
    // ---------------------------------------------------------------------

    /** 导航胶囊收起时的宽度（visionOS TabBar 风格图标列）。 */
    val NavPillCollapsedWidth = 68.dp

    /** 导航胶囊展开时（显示文字标签）的宽度。 */
    val NavPillExpandedWidth = 156.dp

    /** 导航胶囊的圆角，与 Animeko 的 SmoothRoundedCornerShape(34.dp) 一致。 */
    val NavPillCornerRadius = 34.dp

    /** 外部导航窗口四周的阴影留白，窗口本身固定为 expandedWidth + 2 * shadowPad。 */
    val NavWindowShadowPad = 16.dp

    /** 导航胶囊单项高度（Animeko 为 44dp 的圆形热区）。 */
    val NavPillItemHeight = 44.dp

    /** 导航胶囊内部纵向条目间距。 */
    val NavPillItemSpacing = 12.dp

    /** 主窗口的参考逻辑设计尺寸（16:9，非固定渲染分辨率）。 */
    const val DESIGN_WIDTH_DP = 1280
    const val DESIGN_HEIGHT_DP = 720
}
