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
            "device" -> UnfinishedFeatureGate("device", "智能优化") { SmartOverviewScreen(vm) }
            "cleaner" -> UnfinishedFeatureGate("cleaner", "垃圾清理") { OmniCleanerScreen(vm) }
            "cleaner_tools" -> UnfinishedFeatureGate("cleaner_tools", "清理工具") { OmniCleanerToolsScreen(vm) }
            "spacelens" -> UnfinishedFeatureGate("spacelens", "空间透镜") { SpaceLensScreen(vm) }
            "omniguard_hub" -> com.omniquest.app.omniguard.OmniGuardScreen(vm, embedded = true)
            "accessibility" -> com.omniquest.app.accessibility.AccessibilityManagerScreen(vm, embedded = true)
            "startup" -> AppManagerSection(vm)
            "qgo_hub" -> com.omniquest.app.qgo.QgoScreen(vm, embedded = true)
            "status" -> DeviceStatusScreen(vm)
            "quick" -> QuickActionsScreen(vm, onNavigateSection = { section ->
                when (section) {
                    "global", "game" -> jump(TopLevelCategory.Overview, "qgo_hub")
                    "monitor" -> jump(TopLevelCategory.Overview, "monitor")
                    "all", "apps" -> jump(TopLevelCategory.Overview, "apps")
                    "storage", "local" -> openToolWindow(context, "omnifiles")
                    else -> jump(TopLevelCategory.Overview, section)
                }
            })
            "apps", "all", "games" -> AppManagerSection(vm)
            "permissions" -> PermissionsManagerScreen(vm)
            "usage", "appusage" -> UsageStatsScreen(vm)
            "monitor" -> DeviceStatusScreen(vm)
            "benchmark" -> BenchmarkScreen(vm)
            "report" -> PerfReportScreen(vm)
            else -> UnfinishedFeatureGate("device", "智能优化") { SmartOverviewScreen(vm) }
        }

        TopLevelCategory.Tools -> when (subSection) {
            "home" -> ToolsHomeScreen()
            "qgo" -> com.omniquest.app.qgo.QgoScreen(vm, embedded = true)
            "keymapper" -> com.omniquest.app.keymapper.KeyMapperScreen(vm)
            "accessibility" -> com.omniquest.app.accessibility.AccessibilityManagerScreen(vm)
            "appvolume" -> com.omniquest.app.appvolume.AppVolumeScreen(vm)
            "keyboard" -> com.omniquest.app.ime.OmniQuestKeyboardToolScreen()
            else -> ToolsHomeScreen()
        }

        TopLevelCategory.Settings -> SettingsScreen(vm, selectedCategory = settingsCategory)
    }
}
