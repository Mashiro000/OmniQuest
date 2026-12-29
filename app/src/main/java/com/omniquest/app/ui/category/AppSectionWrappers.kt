package com.omniquest.app.ui.category

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.AppManagerContent
import com.omniquest.app.ui.EmblemStyle
import com.omniquest.app.ui.RestartScanPill
import com.omniquest.app.ui.ScanFeatureHighlight
import com.omniquest.app.ui.SpatialScanPhase
import com.omniquest.app.ui.SpatialScanSession
import com.omniquest.app.ui.SpatialScanStageContainer
import com.omniquest.app.ui.SpatialSubPageTopBar
import com.omniquest.app.ui.rememberModuleScanCompleted
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 应用管理整屏（三段式：初始引导页 → 扫描应用列表 → 复用既有 `AppManagerContent`）。
 */
@Composable
fun AppManagerSection(vm: OmniQuestViewModel) {
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    val scanDone = rememberModuleScanCompleted("apps")

    fun startAppScan() {
        if (scanning) return
        scanJob = scope.launch {
            scanning = true
            vm.refreshApps()
            delay(750)
            SpatialScanSession.markCompleted("apps")
            scanning = false
        }
    }

    val phase = when {
        scanning -> SpatialScanPhase.SCANNING
        scanDone -> SpatialScanPhase.RESULTS
        else -> SpatialScanPhase.IDLE
    }

    SpatialScanStageContainer(
        phase = phase,
        title = "全面体检已安装应用\n轻松管理、备份与卸载",
        subtitle = "自动区分 VR 游戏、2D 侧载应用与系统组件",
        accentPrimary = Color(0xFFA78BFA),
        accentSecondary = Color(0xFF38BDF8),
        emblemStyle = EmblemStyle.APP_GRID,
        features = listOf(
            ScanFeatureHighlight(Icons.Rounded.Inventory2, "VR · MR", "游戏与应用清单"),
            ScanFeatureHighlight(Icons.Rounded.PlayCircleOutline, "2D 应用", "侧载与常用工具"),
            ScanFeatureHighlight(Icons.Rounded.DeleteOutline, "卸载与备份", "提取 APK 与清理")
        ),
        scanButtonLabel = "开始扫描",
        statusHint = "未进行应用扫描",
        scanningTitle = "正在检索已安装应用...",
        scanningDetail = "正在读取包信息、图标缓存与存储占用",
        onStartScan = { startAppScan() },
        onCancelScan = {
            scanJob?.cancel()
            scanning = false
        },
        secondaryActionLabel = "直接进入",
        onSecondaryAction = { SpatialScanSession.markCompleted("apps") }
    ) {
        AppManagerContent(
            vm = vm,
            embeddedMasterDetail = true,
            onBack = { SpatialScanSession.reset("apps") }
        )
    }
}
