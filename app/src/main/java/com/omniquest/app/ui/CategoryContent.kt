package com.omniquest.app.ui

import androidx.compose.runtime.Composable
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.nav.TopLevelCategory
import com.omniquest.app.ui.category.*

@Composable
fun CategoryContent(
    category: TopLevelCategory,
    subSection: String,
    vm: OmniQuestViewModel,
    onRequestCast: () -> Unit,
    onStopCast: () -> Unit,
    settingsCategory: String
) {
    val jump = com.omniquest.app.nav.QuestNavState::navigate

    when (category) {
        TopLevelCategory.Overview -> when (subSection) {
            "device" -> DashboardScreen(vm) { legacyId ->
                // 兼容旧的一级 id 深链，映射到新的分类/小节。
                jumpLegacy(vm, jump, legacyId)
            }
            "status" -> DeviceStatusScreen(vm)
            "quick" -> QuickActionsScreen(vm, onNavigateSection = { section ->
                jump(TopLevelCategory.Overview, section)
            })
            else -> DashboardScreen(vm) { legacyId -> jumpLegacy(vm, jump, legacyId) }
        }

        TopLevelCategory.Apps -> when (subSection) {
            "drawer" -> LauncherScreen(vm)
            "all" -> AppManagerSection(vm)
            "games" -> GamesLibraryScreen(vm)
            "appusage" -> AppUsageScreen(vm)
            "usage" -> UsageStatsScreen(vm)
            else -> LauncherScreen(vm)
        }

        TopLevelCategory.Performance -> when (subSection) {
            "game" -> GameOptimizerScreen(vm)
            "presets" -> ProfileLibraryScreen(vm)
            "custom" -> CustomProfileScreen(vm)
            "monitor" -> MonitorScreen(vm)
            "benchmark" -> BenchmarkScreen(vm)
            "report" -> PerfReportScreen(vm)
            else -> GameOptimizerScreen(vm)
        }

        TopLevelCategory.Files -> when (subSection) {
            "local" -> FilesScreen(vm)
            "downloads" -> DownloadManagerScreen(vm)
            "backup" -> BackupRestoreScreen(vm)
            "external" -> ExternalStorageScreen(vm)
            "network" -> NetworkStorageScreen(vm)
            "gallery" -> GalleryScreen(vm)
            "captures" -> CapturesScreen(vm)
            "storage" -> StorageAnalysisScreen(vm)
            "cleanup" -> CleanupScreen(vm)
            else -> FilesScreen(vm)
        }

        TopLevelCategory.Tools -> when (subSection) {
            "home" -> ToolsHomeScreen()
            "qgo" -> com.omniquest.app.qgo.QgoScreen(vm)
            "keymapper" -> com.omniquest.app.keymapper.KeyMapperScreen(vm)
            "appvolume" -> com.omniquest.app.appvolume.AppVolumeScreen(vm)
            "devices" -> ConnectedDevicesScreen(vm)
            "cast" -> CastScreen(vm, onRequestCast, onStopCast)
            "remote" -> RemoteControlScreen(vm)
            "pair" -> PairingScreen(vm)
            "transfer" -> TransferScreen(vm)
            "clipboard" -> ClipboardScreen(vm)
            "input" -> InputScreen(vm)
            "desktop" -> DesktopLinkScreen(vm)
            "toolbox" -> ToolboxScreen(vm)
            "terminal" -> AdbTerminalScreen(vm)
            "automation" -> AutomationScreen(vm)
            "controlcenter" -> ControlCenterScreen(vm)
            "widgets" -> WidgetsScreen(vm)
            "ai" -> AiScreen(vm)
            else -> ToolsHomeScreen()
        }

        TopLevelCategory.Settings -> SettingsScreen(vm, selectedCategory = settingsCategory)
    }
}

/** 旧版一级 id → 新分类/小节。 */
private fun jumpLegacy(vm: OmniQuestViewModel, jump: (TopLevelCategory, String) -> Unit, legacyId: String) {
    when (legacyId) {
        "dashboard" -> jump(TopLevelCategory.Overview, "device")
        "apps" -> jump(TopLevelCategory.Apps, "drawer")
        "optimizer" -> {
            vm.updateSettings { it.copy(settingsCategory = "performance") }
            jump(TopLevelCategory.Settings, "settings")
        }
        "monitor" -> jump(TopLevelCategory.Performance, "monitor")
        "files" -> jump(TopLevelCategory.Files, "local")
        "media" -> jump(TopLevelCategory.Tools, "cast")
        "toolbox" -> jump(TopLevelCategory.Tools, "toolbox")
        "automation" -> jump(TopLevelCategory.Tools, "automation")
        "ai" -> jump(TopLevelCategory.Tools, "ai")
        "settings" -> jump(TopLevelCategory.Settings, "settings")
    }
}
