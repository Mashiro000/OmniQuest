package com.omniquest.app.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector

/** 二级导航条目：主窗口内部左侧边栏的分类项。 */
data class SubNav(val id: String, val label: String, val icon: ImageVector? = null, val group: String? = null)

/** 主窗口外部胶囊导航的模块。 */
enum class TopLevelCategory(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val subNav: List<SubNav>
) {
    Overview(
        "overview", "概览", Icons.Rounded.SpaceDashboard,
        listOf(
            SubNav("device", "设备概览", Icons.Rounded.Info),
            SubNav("status", "设备状态", Icons.Rounded.MonitorHeart),
            SubNav("quick", "快捷操作", Icons.Rounded.Bolt)
        )
    ),
    Apps(
        "apps", "应用", Icons.Rounded.Apps,
        listOf(
            SubNav("drawer", "应用抽屉", Icons.Rounded.GridView),
            SubNav("all", "应用管理", Icons.Rounded.Apps),
            SubNav("games", "游戏库", Icons.Rounded.SportsEsports),
            SubNav("appusage", "使用记录", Icons.Rounded.History),
            SubNav("usage", "使用统计", Icons.Rounded.BarChart)
        )
    ),
    Performance(
        "performance", "性能", Icons.Rounded.Speed,
        listOf(
            SubNav("game", "游戏优化", Icons.Rounded.SportsEsports, group = "优化与配置"),
            SubNav("presets", "推荐配置库", Icons.Rounded.LibraryBooks, group = "优化与配置"),
            SubNav("custom", "自定义配置", Icons.Rounded.Tune, group = "优化与配置"),
            SubNav("monitor", "实时性能监控", Icons.Rounded.MonitorHeart, group = "监控与测试"),
            SubNav("benchmark", "性能测试", Icons.Rounded.Speed, group = "监控与测试"),
            SubNav("report", "性能分析报告", Icons.Rounded.Assessment, group = "监控与测试")
        )
    ),
    Files(
        "files", "文件", Icons.Rounded.Folder,
        listOf(
            SubNav("local", "本地文件", Icons.Rounded.Folder, group = "存储"),
            SubNav("external", "外部存储", Icons.Rounded.Usb, group = "存储"),
            SubNav("network", "网络存储", Icons.Rounded.Lan, group = "存储"),
            SubNav("downloads", "下载管理", Icons.Rounded.Download, group = "下载与备份"),
            SubNav("backup", "备份与恢复", Icons.Rounded.Backup, group = "下载与备份"),
            SubNav("gallery", "媒体图库", Icons.Rounded.PhotoLibrary, group = "相册与录屏"),
            SubNav("captures", "截图与录屏", Icons.Rounded.Screenshot, group = "相册与录屏"),
            SubNav("storage", "存储分析", Icons.Rounded.Storage, group = "空间管理"),
            SubNav("cleanup", "空间清理", Icons.Rounded.CleaningServices, group = "空间管理")
        )
    ),
    Tools(
        "tools", "工具", Icons.Rounded.Build,
        listOf(
            SubNav("home", "工具", Icons.Rounded.Build),
            SubNav("homescreen", "Omni启动器", Icons.Rounded.Home),
            SubNav("qgo", "OmniBoost", Icons.Rounded.RocketLaunch),
            SubNav("phonecast", "OmniLink", Icons.Rounded.Smartphone),
            SubNav("keymapper", "按键映射", Icons.Rounded.Gamepad),
            SubNav("appvolume", "应用音量", Icons.Rounded.GraphicEq),
            SubNav("toolbox", "系统工具箱", Icons.Rounded.Build),
            SubNav("terminal", "ADB 终端", Icons.Rounded.Terminal),
            SubNav("automation", "自动化任务", Icons.Rounded.Bolt),
            SubNav("controlcenter", "空间控制中心", Icons.Rounded.Tune),
            SubNav("widgets", "空间小组件", Icons.Rounded.Widgets),
            SubNav("ai", "AI 智能助手", Icons.Rounded.AutoAwesome),
            SubNav("devices", "已连接设备", Icons.Rounded.Devices),
            SubNav("cast", "无线投屏", Icons.Rounded.Cast),
            SubNav("remote", "远程控制", Icons.Rounded.SettingsRemote),
            SubNav("pair", "设备配对", Icons.Rounded.QrCode),
            SubNav("transfer", "无线文件传输", Icons.Rounded.SwapHoriz),
            SubNav("clipboard", "跨设备剪贴板", Icons.Rounded.ContentPaste),
            SubNav("input", "跨设备输入", Icons.Rounded.Keyboard),
            SubNav("desktop", "手机与电脑互联", Icons.Rounded.Computer)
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
