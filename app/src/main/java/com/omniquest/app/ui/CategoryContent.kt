package com.omniquest.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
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
    val context = LocalContext.current

    when (category) {
        TopLevelCategory.Overview -> when (subSection) {
            "device" -> DashboardScreen(vm) { legacyId ->
                // 兼容旧的一级 id 深链，映射到新的分类/小节或独立工具。
                jumpLegacy(vm, context, jump, legacyId)
            }
            "status" -> DeviceStatusScreen(vm)
            "quick" -> QuickActionsScreen(vm, onNavigateSection = { section ->
                when (section) {
                    "global", "game" -> openToolWindow(context, "qgo")
                    "monitor" -> jump(TopLevelCategory.Overview, "monitor")
                    "all", "apps" -> jump(TopLevelCategory.Overview, "apps")
                    "storage", "local" -> openToolWindow(context, "omnifiles")
                    else -> jump(TopLevelCategory.Overview, section)
                }
            })
            "apps", "all", "games" -> AppManagerSection(vm)
            "usage", "appusage" -> UsageStatsScreen(vm)
            "monitor" -> MonitorScreen(vm)
            "benchmark" -> BenchmarkScreen(vm)
            "report" -> PerfReportScreen(vm)
            else -> DashboardScreen(vm) { legacyId -> jumpLegacy(vm, context, jump, legacyId) }
        }

        TopLevelCategory.Tools -> when (subSection) {
            "home" -> ToolsHomeScreen()
            "qgo" -> com.omniquest.app.qgo.QgoScreen(vm)
            "keymapper" -> com.omniquest.app.keymapper.KeyMapperScreen(vm)
            "accessibility" -> com.omniquest.app.accessibility.AccessibilityManagerScreen(vm)
            "appvolume" -> com.omniquest.app.appvolume.AppVolumeScreen(vm)
            else -> ToolsHomeScreen()
        }

        TopLevelCategory.Settings -> SettingsScreen(vm, selectedCategory = settingsCategory)
    }
}

/** 旧版一级 id → 新分类/小节或独立工具窗口。 */
private fun jumpLegacy(
    vm: OmniQuestViewModel,
    context: android.content.Context,
    jump: (TopLevelCategory, String) -> Unit,
    legacyId: String
) {
    when (legacyId) {
        "dashboard" -> jump(TopLevelCategory.Overview, "device")
        "apps" -> jump(TopLevelCategory.Overview, "apps")
        "optimizer" -> openToolWindow(context, "qgo")
        "monitor" -> jump(TopLevelCategory.Overview, "monitor")
        "files" -> openToolWindow(context, "omnifiles")
        "media", "toolbox", "automation", "ai" -> jump(TopLevelCategory.Tools, "home")
        "settings" -> jump(TopLevelCategory.Settings, "settings")
    }
}
