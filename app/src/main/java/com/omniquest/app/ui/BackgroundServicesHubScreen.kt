package com.omniquest.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.accessibility.AccessibilityManagerScreen
import com.omniquest.app.nav.QuestNavState
import com.omniquest.app.omniguard.OmniGuardScreen
import com.omniquest.core.designsystem.SpatialSegmentedPill

private val BackgroundServiceTabs = listOf("后台管理", "自启动管理", "无障碍管理")

/**
 * 「设备 → 后台与服务」整合容器：
 * 以页内分段标签切换后台守护、自启动管理与无障碍管理，复用各模块既有完整界面。
 */
@Composable
fun BackgroundServicesHubScreen(vm: OmniQuestViewModel) {
    val selectedTab = QuestNavState.backgroundServiceTab.coerceIn(0, BackgroundServiceTabs.lastIndex)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            SpatialSegmentedPill(
                options = BackgroundServiceTabs,
                selectedIndex = selectedTab,
                onSelect = { QuestNavState.backgroundServiceTab = it }
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (selectedTab) {
                0 -> OmniGuardScreen(vm, embedded = true)
                1 -> StartupManagerScreen(vm)
                2 -> AccessibilityManagerScreen(vm, embedded = true)
            }
        }
    }
}
