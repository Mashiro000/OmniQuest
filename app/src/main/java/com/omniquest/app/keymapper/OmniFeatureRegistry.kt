package com.omniquest.app.keymapper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import com.omniquest.app.MainActivity
import com.omniquest.app.appvolume.AppVolumePopupWindowActivity
import com.omniquest.app.homescreen.ControlCenterCaptureManager
import com.omniquest.app.homescreen.HomeMenuSettingsWindow
import com.omniquest.app.homescreen.HomeScreenWindow
import com.omniquest.app.service.ScreenCastService
import com.omniquest.app.service.SpatialOverlayService
import com.omniquest.app.ui.openToolWindow
import com.omniquest.app.webcast.QuestWebCast

enum class OmniFeatureGroup(val label: String) {
    QUICK_CONTROL("控制与状态切换"),
    TOOLS("工具与窗口"),
    SETTINGS("设置页面")
}

enum class OmniFeatureActionKind(val badge: String) {
    OPEN("打开"),
    CLOSE("关闭"),
    TOGGLE("切换")
}

data class OmniFeatureDescriptor(
    val id: String,
    val title: String,
    val subtitle: String,
    val group: OmniFeatureGroup,
    val actionKind: OmniFeatureActionKind,
    val icon: ImageVector,
    val requiresPrivilegedShell: Boolean = false,
    val keywords: List<String> = emptyList(),
    val execute: suspend (Context) -> Result<String>
)

/**
 * 统一的 OmniQuest 内部功能注册表。
 *
 * 新增工具、控制中心、状态切换或设置页时只需在此注册一次，
 * 按键映射（动作选择、搜索、试运行、模板）自动同步，不再多处硬编码。
 */
object OmniFeatureRegistry {
    val features: List<OmniFeatureDescriptor> = listOf(
        // --- 控制与状态切换 ---
        OmniFeatureDescriptor(
            id = "open_control_center",
            title = "打开控制中心",
            subtitle = "呼出三联悬浮控制中心（多任务、通知、快捷操作与独立音量）",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Tune,
            keywords = listOf("控制中心", "control", "center", "快捷", "面板", "多任务"),
            execute = { ctx ->
                runCatching {
                    openToolWindow(ctx, "controlcenter")
                    "已打开控制中心"
                }
            }
        ),
        OmniFeatureDescriptor(
            id = "toggle_screen_record",
            title = "开始 / 停止录屏",
            subtitle = "切换头显录屏并保存到 Movies/OmniQuest",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.TOGGLE,
            icon = Icons.Rounded.FiberManualRecord,
            requiresPrivilegedShell = true,
            keywords = listOf("录屏", "录制", "视频", "record", "screenrecord"),
            execute = { ctx -> ControlCenterCaptureManager.toggleRecording(ctx) }
        ),
        OmniFeatureDescriptor(
            id = "take_screenshot_omniquest",
            title = "立即截图",
            subtitle = "截取当前画面并保存到 Pictures/OmniQuest",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.PhotoCamera,
            requiresPrivilegedShell = true,
            keywords = listOf("截图", "截屏", "screenshot", "screencap"),
            execute = { ctx ->
                ControlCenterCaptureManager.takeScreenshot(ctx).map { "截图已保存：${it.substringAfterLast('/')}" }
            }
        ),
        OmniFeatureDescriptor(
            id = "toggle_volume_panel",
            title = "切换独立音量面板",
            subtitle = "弹出或收起应用独立音量调节浮窗",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.TOGGLE,
            icon = Icons.Rounded.GraphicEq,
            keywords = listOf("音量", "独立音量", "混音", "volume", "mixer"),
            execute = { ctx ->
                runCatching {
                    AppVolumePopupWindowActivity.toggle(ctx)
                    "已切换独立音量面板"
                }
            }
        ),
        OmniFeatureDescriptor(
            id = "toggle_perf_hud",
            title = "切换性能监控 HUD",
            subtitle = "开启或关闭悬浮帧率 / 温度 / 电量条",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.TOGGLE,
            icon = Icons.Rounded.MonitorHeart,
            keywords = listOf("性能", "监控", "hud", "帧率", "fps"),
            execute = { ctx ->
                runCatching {
                    SpatialOverlayService.request(ctx, SpatialOverlayService.ACTION_TOGGLE_HUD)
                    "已切换性能监控 HUD"
                }
            }
        ),
        OmniFeatureDescriptor(
            id = "open_perf_hud",
            title = "开启性能监控 HUD",
            subtitle = "显示悬浮性能监控条",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.MonitorHeart,
            keywords = listOf("开启", "性能", "hud"),
            execute = { ctx ->
                runCatching {
                    SpatialOverlayService.request(ctx, SpatialOverlayService.ACTION_SHOW_HUD)
                    "已开启性能监控 HUD"
                }
            }
        ),
        OmniFeatureDescriptor(
            id = "close_perf_hud",
            title = "关闭性能监控 HUD",
            subtitle = "隐藏悬浮性能监控条",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.CLOSE,
            icon = Icons.Rounded.StopCircle,
            keywords = listOf("关闭", "性能", "hud"),
            execute = { ctx ->
                runCatching {
                    SpatialOverlayService.request(ctx, SpatialOverlayService.ACTION_HIDE_HUD)
                    "已关闭性能监控 HUD"
                }
            }
        ),
        OmniFeatureDescriptor(
            id = "stop_screen_cast",
            title = "停止当前投屏",
            subtitle = "立即结束正在进行的网页或头显投屏",
            group = OmniFeatureGroup.QUICK_CONTROL,
            actionKind = OmniFeatureActionKind.CLOSE,
            icon = Icons.Rounded.Cast,
            keywords = listOf("投屏", "停止", "cast", "webcast"),
            execute = { ctx ->
                runCatching {
                    val web = QuestWebCast.state.value
                    if (web.running || web.starting) QuestWebCast.stop(ctx).getOrThrow()
                    val stoppedLegacy = ctx.stopService(Intent(ctx, ScreenCastService::class.java))
                    if (web.running || web.starting || stoppedLegacy) "已停止投屏" else "当前没有运行中的投屏"
                }
            }
        ),

        // --- 工具与窗口 ---
        OmniFeatureDescriptor(
            id = "tool_homescreen",
            title = "打开 Omni 启动器",
            subtitle = "呼出空间应用启动器主屏幕",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Home,
            keywords = listOf("启动器", "主屏幕", "桌面", "home", "launcher"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "homescreen"); "已打开 Omni 启动器" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_home_tools",
            title = "打开工具箱",
            subtitle = "直接进入 Omni 启动器的工具页",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Build,
            keywords = listOf("工具", "工具箱", "tools"),
            execute = { ctx -> runCatching { HomeScreenWindow.openTools(ctx); "已打开工具箱" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_main_window",
            title = "打开 OmniQuest 主界面",
            subtitle = "回到 OmniQuest 主应用窗口",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.SpaceDashboard,
            keywords = listOf("主界面", "omniquest", "main"),
            execute = { ctx ->
                runCatching {
                    ctx.startActivity(
                        Intent(ctx, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                    "已打开 OmniQuest 主界面"
                }
            }
        ),
        OmniFeatureDescriptor(
            id = "tool_phonecast",
            title = "打开 OmniLink（手机互联与投屏）",
            subtitle = "手机画面镜像、文件互传与网页投屏",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Smartphone,
            keywords = listOf("omnilink", "手机", "投屏", "phonecast", "互联"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "phonecast"); "已打开 OmniLink" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_qgo",
            title = "打开游戏调校",
            subtitle = "调整 Quest 分辨率、刷新率与性能档位",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.RocketLaunch,
            keywords = listOf("omniboost", "qgo", "画质", "性能", "超频", "游戏调校"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "qgo"); "已打开游戏调校" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_omnifiles",
            title = "打开文件管理",
            subtitle = "浏览头显本地文件与网盘",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Folder,
            keywords = listOf("文件", "files", "omnifiles"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "omnifiles"); "已打开文件管理" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_appvolume",
            title = "打开应用音量",
            subtitle = "管理各应用的独立音量、场景与规则",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.GraphicEq,
            keywords = listOf("应用音量", "appvolume", "混音"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "appvolume"); "已打开应用音量" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_omniguard",
            title = "打开后台守护",
            subtitle = "后台应用休眠与内存清理",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Shield,
            keywords = listOf("智域守护", "后台", "后台守护", "休眠", "清理", "omniguard"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "omniguard"); "已打开后台守护" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_accessibility",
            title = "打开无障碍管理",
            subtitle = "管理与保活无障碍服务",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.AccessibilityNew,
            keywords = listOf("无障碍", "accessibility"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "accessibility"); "已打开无障碍管理" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_shizuku",
            title = "打开 Shizuku",
            subtitle = "查看或启动本地 Shizuku 授权服务",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Terminal,
            keywords = listOf("shizuku", "adb", "授权"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "shizuku"); "已打开 Shizuku" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_installerx",
            title = "打开 InstallerX",
            subtitle = "安装与管理 APK / XAPK 安装包",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.InstallMobile,
            keywords = listOf("installerx", "安装", "apk"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "installerx"); "已打开 InstallerX" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_appops",
            title = "打开 AppOpsNext",
            subtitle = "精细化管理应用权限",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Security,
            keywords = listOf("appops", "权限"),
            execute = { ctx -> runCatching { openToolWindow(ctx, "appops"); "已打开 AppOpsNext" } }
        ),
        OmniFeatureDescriptor(
            id = "tool_omnispace",
            title = "打开 OmniSpace HUD",
            subtitle = "启动混合现实空间悬浮扩展",
            group = OmniFeatureGroup.TOOLS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.AutoAwesome,
            keywords = listOf("omnispace", "hud", "空间"),
            execute = { ctx ->
                runCatching {
                    val intent = Intent(Intent.ACTION_MAIN)
                        .setClassName("com.mashiro.omniquest.omnispace", "com.omniquest.omnispace.OmniSpaceHudActivity")
                        .addCategory("com.oculus.intent.category.VR")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("com.omniquest.omnispace.RETURN_PACKAGE", ctx.packageName)
                    try {
                        ctx.startActivity(intent)
                        "已打开 OmniSpace HUD"
                    } catch (_: ActivityNotFoundException) {
                        error("未安装 OmniSpace HUD 扩展")
                    }
                }
            }
        ),

        // --- 设置页面 ---
        OmniFeatureDescriptor(
            id = "settings_control_center",
            title = "打开控制中心设置",
            subtitle = "自定义控制中心快捷项、通知与面板",
            group = OmniFeatureGroup.SETTINGS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Tune,
            keywords = listOf("控制中心设置", "设置", "control"),
            execute = { ctx -> openSettingsCategory(ctx, "control_center", "已打开控制中心设置") }
        ),
        OmniFeatureDescriptor(
            id = "settings_launcher",
            title = "打开启动器设置",
            subtitle = "调整 Omni 启动器图标、布局与动效",
            group = OmniFeatureGroup.SETTINGS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Settings,
            keywords = listOf("启动器设置", "图标", "桌面设置"),
            execute = { ctx ->
                runCatching {
                    ctx.startActivity(
                        Intent(ctx, HomeMenuSettingsWindow::class.java)
                            .setData(android.net.Uri.parse("omniquest://home/settings"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    "已打开启动器设置"
                }
            }
        ),
        OmniFeatureDescriptor(
            id = "settings_glass",
            title = "打开空间玻璃设置",
            subtitle = "调整环境取色、玻璃不透明度与高光描边",
            group = OmniFeatureGroup.SETTINGS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.BlurOn,
            keywords = listOf("玻璃", "模糊", "环境取色", "glass"),
            execute = { ctx -> openSettingsCategory(ctx, "glass", "已打开空间玻璃设置") }
        ),
        OmniFeatureDescriptor(
            id = "settings_appearance",
            title = "打开外观设置",
            subtitle = "切换深浅主题与动画效果",
            group = OmniFeatureGroup.SETTINGS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Palette,
            keywords = listOf("外观", "主题", "appearance"),
            execute = { ctx -> openSettingsCategory(ctx, "appearance", "已打开外观设置") }
        ),
        OmniFeatureDescriptor(
            id = "settings_root",
            title = "打开 OmniQuest 设置",
            subtitle = "进入 OmniQuest 设置中心",
            group = OmniFeatureGroup.SETTINGS,
            actionKind = OmniFeatureActionKind.OPEN,
            icon = Icons.Rounded.Settings,
            keywords = listOf("设置", "settings"),
            execute = { ctx -> openSettingsCategory(ctx, null, "已打开设置中心") }
        ),
    )

    private val byId = features.associateBy { it.id }

    fun findById(id: String): OmniFeatureDescriptor? = byId[id]

    fun search(query: String): List<OmniFeatureDescriptor> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return features
        return features.filter { f ->
            f.title.lowercase().contains(q) ||
                f.subtitle.lowercase().contains(q) ||
                f.id.lowercase().contains(q) ||
                f.keywords.any { it.lowercase().contains(q) }
        }
    }

    private fun openSettingsCategory(ctx: Context, category: String?, okMsg: String): Result<String> = runCatching {
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCREEN, "settings")
                .apply { if (category != null) putExtra(MainActivity.EXTRA_SETTINGS_CATEGORY, category) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        okMsg
    }
}
