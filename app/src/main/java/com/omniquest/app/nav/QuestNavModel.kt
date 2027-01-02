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
    Overview(
        "overview", "设备", Icons.Rounded.SpaceDashboard,
        listOf(
            SubNav("device", "智能优化", Icons.Rounded.SpaceDashboard, group = "优化与清理"),
            SubNav("cleaner", "垃圾清理", Icons.Rounded.CleaningServices, group = "优化与清理"),
            SubNav("cleaner_tools", "清理工具", Icons.Rounded.Layers, group = "优化与清理"),
            SubNav("spacelens", "空间透镜", Icons.Rounded.DonutLarge, group = "优化与清理"),
            SubNav("omniguard_hub", "后台管理", Icons.Rounded.Shield, group = "系统与性能"),
            SubNav("accessibility", "无障碍管理", Icons.Rounded.AccessibilityNew, group = "系统与性能"),
            SubNav("qgo_hub", "游戏调校", Icons.Rounded.RocketLaunch, group = "系统与性能"),
            SubNav("apps", "应用管理", Icons.Rounded.Apps, group = "设备与应用"),
            SubNav("permissions", "权限管理", Icons.Rounded.Security, group = "设备与应用"),
            SubNav("status", "设备状态", Icons.Rounded.Info, group = "设备与应用")
        )
    ),
    Tools(
        "tools", "工具", Icons.Rounded.Build,
        listOf(
            SubNav("home", "工具", Icons.Rounded.Build),
            SubNav("homescreen", "Omni启动器", Icons.Rounded.Home),
            SubNav("phonecast", "OmniLink", Icons.Rounded.Smartphone),
            SubNav("keymapper", "", Icons.Rounded.Gamepad, labelRes = com.omniquest.app.R.string.omnikey_name),
            SubNav("accessibility", "无障碍管理", Icons.Rounded.AccessibilityNew),
            SubNav("appvolume", "应用音量", Icons.Rounded.GraphicEq),
            SubNav("omnifiles", "文件管理", Icons.Rounded.Folder),
            SubNav("keyboard", "输入法", Icons.Rounded.Keyboard)
        )
    ),
    Settings(
        "settings", "设置", Icons.Rounded.Settings,
        listOf(SubNav("settings", "设置中心"))
    );

    companion object {
        fun byId(id: String?): TopLevelCategory =
            entries.firstOrNull { it.id == id } ?: Overview
    }
}

@androidx.compose.runtime.Composable
internal fun SubNav.localizedLabel(): String =
    labelRes?.let { androidx.compose.ui.res.stringResource(it) } ?: label
