package com.omniquest.app.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector

/** 二级导航条目：主窗口内部左侧边栏的分类项。 */
data class SubNav(val id: String, val label: String, val icon: ImageVector? = null, val group: String? = null, val labelRes: Int? = null)

/** 主窗口外部胶囊导航的模块。 */
enum class TopLevelCategory(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val subNav: List<SubNav>
) {
    Tools(
        "tools", "工具", Icons.Rounded.Build,
        listOf(
            SubNav("home", "工具", Icons.Rounded.Build),
            SubNav("homescreen", "Omni启动器", Icons.Rounded.Home),
            SubNav("qgo", "OmniBoost", Icons.Rounded.RocketLaunch),
            SubNav("phonecast", "OmniLink", Icons.Rounded.Smartphone),
            SubNav("keymapper", "", Icons.Rounded.Gamepad, labelRes = com.omniquest.app.R.string.omnikey_name),
            SubNav("accessibility", "无障碍管理", Icons.Rounded.AccessibilityNew),
            SubNav("omniguard", "智域守护", Icons.Rounded.Shield),
            SubNav("appvolume", "应用音量", Icons.Rounded.GraphicEq),
            SubNav("omnifiles", "文件管理", Icons.Rounded.Folder)
        )
    ),
    Overview(
        "overview", "设备", Icons.Rounded.SpaceDashboard,
        listOf(
            SubNav("device", "设备概览", Icons.Rounded.Info, group = "设备"),
            SubNav("status", "设备状态", Icons.Rounded.MonitorHeart, group = "设备"),
            SubNav("quick", "快捷操作", Icons.Rounded.Bolt, group = "设备"),
            SubNav("apps", "应用管理", Icons.Rounded.Apps, group = "应用"),
            SubNav("usage", "使用统计", Icons.Rounded.BarChart, group = "应用"),
            SubNav("monitor", "实时性能监控", Icons.Rounded.MonitorHeart, group = "监控与测试"),
            SubNav("benchmark", "性能测试", Icons.Rounded.Speed, group = "监控与测试"),
            SubNav("report", "性能分析报告", Icons.Rounded.Assessment, group = "监控与测试")
        )
    ),
    Settings(
        "settings", "设置", Icons.Rounded.Settings,
        listOf(SubNav("settings", "设置中心"))
    );

    companion object {
        fun byId(id: String?): TopLevelCategory =
            entries.firstOrNull { it.id == id } ?: Tools
    }
}

@androidx.compose.runtime.Composable
internal fun SubNav.localizedLabel(): String =
    labelRes?.let { androidx.compose.ui.res.stringResource(it) } ?: label
