package com.omniquest.app.homescreen

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialSettingRow
import com.omniquest.core.designsystem.SpatialSettingsGroup
import com.omniquest.core.designsystem.XrSwitch
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import kotlinx.coroutines.launch

@Composable
internal fun ControlCenterSettingsScreen(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        ControlCenterStore.ensureLoaded(context)
    }

    val config by ControlCenterStore.config.collectAsState()
    val notifications by ControlCenterNotificationService.notifications.collectAsState()
    val listenerConnected by ControlCenterNotificationService.connected.collectAsState()
    var notifGranted by remember { mutableStateOf(ControlCenterNotificationService.isPermissionGranted(context)) }

    LifecycleResumeEffect(Unit) {
        notifGranted = ControlCenterNotificationService.isPermissionGranted(context)
        ControlCenterNotificationService.refresh()
        onPauseOrDispose {}
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SpatialSettingsGroup(title = "面板与通知") {
                SpatialSettingRow(
                    title = "打开控制中心",
                    subtitle = "立即预览当前控制中心布局与快捷项",
                    showDivider = true,
                    trailing = {
                        SpatialActionButton(
                            text = "立即打开",
                            icon = Icons.Rounded.OpenInNew,
                            accent = tokens.accentBlue,
                            compact = true,
                            onClick = { openToolWindow(context, "controlcenter") },
                        )
                    },
                )
                SpatialSettingRow(
                    title = "左侧底部显示系统通知",
                    subtitle = if (notifGranted) {
                        "已授权通知读取（当前 ${notifications.size} 条，服务${if (listenerConnected) "在线" else "等待连接"}）"
                    } else {
                        "开启后可读取并展示系统全部通知，需授予通知访问权限"
                    },
                    showDivider = true,
                    trailing = {
                        XrSwitch(
                            checked = config.showNotifications,
                            onCheckedChange = { checked ->
                                ControlCenterStore.update(context) { it.copy(showNotifications = checked) }
                            },
                        )
                    },
                )
                SpatialSettingRow(
                    title = "通知访问权限",
                    subtitle = if (notifGranted) "已获得通知读取权限" else "未授权：可通过 Shizuku/ADB 一键授权或前往系统设置开启",
                    showDivider = true,
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!notifGranted) {
                                SpatialActionButton(
                                    text = "ADB 一键授权",
                                    icon = Icons.Rounded.Notifications,
                                    accent = tokens.accentGreen,
                                    compact = true,
                                    onClick = {
                                        scope.launch {
                                            ControlCenterNotificationService.grantViaPrivilegedShell(context)
                                                .onSuccess {
                                                    notifGranted = ControlCenterNotificationService.isPermissionGranted(context)
                                                    vm.showNotice(if (notifGranted) "通知读取权限已授权" else "已执行授权命令，请稍候")
                                                }
                                                .onFailure {
                                                    vm.showNotice("Shizuku/ADB 未连接，请通过系统设置手动开启")
                                                }
                                        }
                                    },
                                )
                            }
                            SpatialActionButton(
                                text = "系统设置",
                                compact = true,
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }.onFailure {
                                        vm.showNotice("无法打开系统通知权限页")
                                    }
                                },
                            )
                        }
                    },
                )
                SpatialSettingRow(
                    title = "右侧独立音量面板",
                    subtitle = "在控制中心右侧显示应用独立音量与分轨滑块",
                    showDivider = true,
                    trailing = {
                        XrSwitch(
                            checked = config.showVolumePanel,
                            onCheckedChange = { checked ->
                                ControlCenterStore.update(context) { it.copy(showVolumePanel = checked) }
                            },
                        )
                    },
                )
                SpatialSettingRow(
                    title = "顶部多任务窗口预览",
                    subtitle = "在控制中心上方显示正在运行的窗口并支持快速关闭",
                    showDivider = false,
                    trailing = {
                        XrSwitch(
                            checked = config.showWindowSwitcher,
                            onCheckedChange = { checked ->
                                ControlCenterStore.update(context) { it.copy(showWindowSwitcher = checked) }
                            },
                        )
                    },
                )
            }
        }

        item {
            val enabledList = config.enabledActions
            val disabledList = ControlCenterQuickAction.entries.filterNot { it in enabledList }
            val orderedAll = enabledList + disabledList

            SpatialSettingsGroup(title = "中间面板快捷选项（已选 ${enabledList.size} 项）") {
                orderedAll.forEachIndexed { idx, action ->
                    val enabledIndex = enabledList.indexOf(action)
                    val isEnabled = enabledIndex >= 0
                    SpatialSettingRow(
                        title = action.labelZh,
                        subtitle = action.subtitleZh,
                        showDivider = idx < orderedAll.lastIndex,
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (isEnabled) {
                                    QuestSymbolButton(
                                        onClick = {
                                            if (enabledIndex > 0) {
                                                ControlCenterStore.update(context) { cur ->
                                                    val next = cur.enabledActions.toMutableList()
                                                    val item = next.removeAt(enabledIndex)
                                                    next.add(enabledIndex - 1, item)
                                                    cur.copy(enabledActions = next)
                                                }
                                            }
                                        },
                                        size = QuestSymbolButtonSize.Small,
                                        enabled = enabledIndex > 0,
                                        contentDescription = "上移${action.labelZh}",
                                    ) { tint ->
                                        Icon(Icons.Rounded.ArrowUpward, null, tint = tint, modifier = Modifier.size(15.dp))
                                    }
                                    QuestSymbolButton(
                                        onClick = {
                                            if (enabledIndex < enabledList.lastIndex) {
                                                ControlCenterStore.update(context) { cur ->
                                                    val next = cur.enabledActions.toMutableList()
                                                    val item = next.removeAt(enabledIndex)
                                                    next.add(enabledIndex + 1, item)
                                                    cur.copy(enabledActions = next)
                                                }
                                            }
                                        },
                                        size = QuestSymbolButtonSize.Small,
                                        enabled = enabledIndex < enabledList.lastIndex,
                                        contentDescription = "下移${action.labelZh}",
                                    ) { tint ->
                                        Icon(Icons.Rounded.ArrowDownward, null, tint = tint, modifier = Modifier.size(15.dp))
                                    }
                                }
                                XrSwitch(
                                    checked = isEnabled,
                                    onCheckedChange = { checked ->
                                        ControlCenterStore.update(context) { cur ->
                                            val next = cur.enabledActions.toMutableList()
                                            if (checked) {
                                                if (action !in next) next.add(action)
                                            } else {
                                                next.remove(action)
                                            }
                                            cur.copy(enabledActions = next)
                                        }
                                    },
                                )
                            }
                        },
                    )
                }
            }
        }

        item {
            SpatialSettingsGroup(title = "重置") {
                SpatialSettingRow(
                    title = "恢复控制中心默认配置",
                    subtitle = "还原为默认快捷项（录屏、截图、投屏、应用启动器）并开启全部面板",
                    showDivider = false,
                    trailing = {
                        SpatialActionButton(
                            text = "恢复默认",
                            icon = Icons.Rounded.Refresh,
                            compact = true,
                            onClick = {
                                ControlCenterStore.reset(context)
                                vm.showNotice("已恢复控制中心默认设置")
                            },
                        )
                    },
                )
            }
        }
    }
}
