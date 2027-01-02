package com.omniquest.app.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.model.AdbConnectionState
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestSeparator
import kotlinx.coroutines.delay

@Composable
internal fun StartupConnectionCheck(vm: OmniQuestViewModel) {
    var finished by rememberSaveable { mutableStateOf(false) }
    var openAdb by rememberSaveable { mutableStateOf(false) }
    val settings by vm.settings.collectAsState()
    AdbConnectGuardDialog(openAdb, vm, settings) { openAdb = false }
    if (finished) return

    val update by vm.updateChecker.availableUpdate.collectAsState()
    if (update != null) return

    // The shared command gateway can report connected through Shizuku alone.
    val adb by vm.directAdbState.collectAsState()
    val shizuku by vm.container.shizuku.status.collectAsState()
    val adbReady = adb == AdbConnectionState.CONNECTED
    // 内置或外部 Shizuku 已连接时即已具备完整 Shell 权限，不再因本地 5555 端口未连而重复弹窗提示
    val allReady = shizuku.connected || adbReady
    var show by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(allReady) {
        if (allReady) finished = true
        else {
            delay(1200)
            show = true
        }
    }
    if (!show || allReady) return

    val context = LocalContext.current
    val adbLabel = when (adb) {
        AdbConnectionState.CONNECTED -> "已连接"
        AdbConnectionState.CONNECTING -> "连接中"
        AdbConnectionState.UNAUTHORIZED -> "待授权"
        AdbConnectionState.ERROR -> "连接失败"
        AdbConnectionState.DISCONNECTED -> "未连接"
    }
    val shizukuLabel = when {
        shizuku.connected -> "已连接"
        shizuku.external -> "待授权"
        else -> "未连接"
    }
    Dialog(onDismissRequest = { finished = true }) {
        QuestPrompt(
            title = "连接检查",
            message = "ADB  ·  $adbLabel\nShizuku  ·  $shizukuLabel\n\n稍后可在「设置 → ADB 与 Shizuku」查看和管理连接。",
            containerColor = LocalSpatialTokens.current.panelBaseColor,
            modifier = Modifier.widthIn(min = 300.dp, max = 420.dp)
        ) {
            QuestSeparator()
            if (!adbReady) {
                QuestPromptAction(label = "管理 ADB", role = QuestPromptRole.PRIMARY, onClick = {
                    finished = true
                    openAdb = true
                })
                QuestSeparator()
            }
            if (!shizuku.connected) {
                QuestPromptAction(label = "管理 Shizuku", role = QuestPromptRole.PRIMARY, onClick = {
                    finished = true
                    openToolWindow(context, "shizuku")
                })
                QuestSeparator()
            }
            QuestPromptAction(label = "稍后再说", role = QuestPromptRole.SECONDARY, onClick = { finished = true })
        }
    }
}
