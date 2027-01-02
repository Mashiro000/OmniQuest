package com.omniquest.app.omniguard

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.*
import kotlinx.coroutines.*

internal enum class OmniGuardTab(val label: String, val icon: ImageVector) {
    APPS("黑域名单", Icons.Rounded.Apps),
    WAKEUPS("唤醒链", Icons.AutoMirrored.Rounded.ReceiptLong),
    RULES("规则与还原", Icons.Rounded.Tune),
    FREEZE("应用冻结", Icons.Rounded.AcUnit)
}

internal data class GuardConfirmation(
    val title: String,
    val message: String,
    val confirm: String,
    val action: () -> Unit
)

@Composable
fun OmniGuardScreen(vm: OmniQuestViewModel, embedded: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val guard = vm.container.omniGuard

    val config by guard.config.collectAsState()
    val engineState by guard.state.collectAsState()
    val apps by guard.apps.collectAsState()
    val memory by guard.memory.collectAsState()
    val refreshing by guard.isRefreshing.collectAsState()
    val busy by guard.isBusy.collectAsState()
    val events by guard.eventLog.collectAsState()
    val shizuku by vm.container.shizuku.status.collectAsState()
    val adb by vm.container.commandGateway.connectionState.collectAsState()
    val privileged = (shizuku.connected || adb == com.omniquest.core.model.AdbConnectionState.CONNECTED) &&
        guard.isPrivilegedConnected

    var tab by remember { mutableStateOf(OmniGuardTab.APPS) }
    var search by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(GuardSortMode.RSS_DESC) }
    var showSystemApps by remember { mutableStateOf(false) }
    var selectedPkg by remember { mutableStateOf<String?>(null) }
    var showWizard by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<GuardConfirmation?>(null) }

    val selectedApp = apps.firstOrNull { it.packageName == selectedPkg }
    val enrolledCount = config.entries.size
    val frozenCount = apps.count { it.isFrozen }

    LaunchedEffect(guard) {
        guard.refreshAll()
        while (isActive) {
            delay(5_000L)
            if (!guard.isBusy.value && !guard.isRefreshing.value) {
                withContext(Dispatchers.IO) { guard.refreshRuntimeLive() }
            }
        }
    }

    fun requestEnroll(app: GuardAppEntry, mode: GuardMode = GuardMode.FORCE_STOP) {
        if (!privileged) {
            vm.showNotice("请先连接 Shizuku 或已授权的本地 ADB")
            return
        }
        if (app.isHardProtected) {
            vm.showNotice("硬保护应用（${app.protectionReason.label}）不可加入黑域名单")
            return
        }
        if (app.needsSoftOverrideConfirmation) {
            val reasonsText = app.softProtectionReasons.joinToString("、") { it.label }
            val extraDetail = buildString {
                append("${app.label}（${app.packageName}）属于软保护应用：$reasonsText。\n\n")
                if (GuardProtectionReason.VPN_SERVICE in app.softProtectionReasons) {
                    append("• 该应用声明了 VPN 服务，加入名单并强停可能断开代理连接（活跃 VPN 连接期间仍会动态保护）。\n")
                }
                if (GuardProtectionReason.SHARED_UID in app.softProtectionReasons && app.sharedUidPackages.isNotEmpty()) {
                    append("• 该应用与以下包共享 UID，限制可能连带影响：${app.sharedUidPackages.joinToString("、")}。\n")
                }
                if (GuardProtectionReason.SYSTEM_APP in app.softProtectionReasons) {
                    append("• 系统应用允许设置待机或强停模式，但可能影响系统附属功能。\n")
                }
                append("\n确认后将立即写入持久后台限制，随时可移出名单或一键还原。")
            }
            prompt = GuardConfirmation(
                title = "确认加入软保护应用？",
                message = extraDetail,
                confirm = "了解风险，加入名单"
            ) {
                scope.launch {
                    val res = guard.enroll(app.packageName, mode, GuardEntry(mode = mode), confirmSoftOverride = true)
                    vm.showNotice("${app.label}：${res.outcome.label}（${res.detail}）")
                }
            }
        } else {
            scope.launch {
                val res = guard.enroll(app.packageName, mode, GuardEntry(mode = mode), confirmSoftOverride = app.hasUserOverride)
                vm.showNotice("${app.label}：${res.outcome.label}（${res.detail}）")
            }
        }
    }

    fun back() {
        when {
            showWizard -> showWizard = false
            selectedPkg != null -> selectedPkg = null
            embedded -> SpatialScanSession.reset("omniguard")
            else -> (context as? Activity)?.finish()
        }
    }

    Box(Modifier.fillMaxSize()) {
        BackHandler(enabled = showWizard || selectedPkg != null || !embedded) { back() }

        SpatialMasterDetailShell(
            sectionTitle = selectedApp?.label ?: "后台管理 · OmniGuard",
            backLabel = if (!embedded && selectedPkg == null && !showWizard) "关闭" else "返回",
            onBack = ::back,
            topBarTrailing = {
                if (!privileged) {
                    CleanActionBtn("授权 Shizuku", primary = true) { openToolWindow(context, "shizuku") }
                } else if (!engineState.isRunning) {
                    CleanActionBtn("启动引擎", primary = true, enabled = !busy) {
                        scope.launch {
                            val r = guard.startEngine()
                            vm.showNotice(
                                if (r.isSuccess) "Shell 常驻引擎已启动"
                                else "启动失败：${r.exceptionOrNull()?.message ?: "请检查权限"}"
                            )
                        }
                    }
                } else if (enrolledCount > 0) {
                    CleanActionBtn("立即压制名单", enabled = !busy) {
                        scope.launch {
                            val sum = guard.cleanManagedNow("manual")
                            vm.showNotice("已处理 ${sum.verifiedCount} 项 · 跳过 ${sum.skippedCount} · 被拉起 ${sum.restartedCount} · 失败 ${sum.failedCount}")
                        }
                    }
                }
                CleanActionBtn(if (refreshing) "刷新中…" else "刷新", enabled = !busy && !refreshing) {
                    guard.refreshAll()
                }
            },
            navItems = OmniGuardTab.entries.map { item ->
                MasterDetailNavItem(
                    id = item.name,
                    title = item.label,
                    icon = item.icon,
                    countText = when (item) {
                        OmniGuardTab.APPS -> "$enrolledCount"
                        OmniGuardTab.WAKEUPS -> "${events.size}"
                        OmniGuardTab.RULES -> if (engineState.isRunning) "运行中" else "未运行"
                        OmniGuardTab.FREEZE -> "$frozenCount"
                    }
                )
            },
            selectedId = tab.name,
            onSelectNav = {
                showWizard = false
                selectedPkg = null
                tab = OmniGuardTab.valueOf(it)
            }
        ) {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // 顶部引擎状态与核心指标栏（始终可见）
                GuardEngineHeaderStrip(
                    engineState = engineState,
                    memory = memory,
                    enrolledCount = enrolledCount,
                    privileged = privileged,
                    busy = busy,
                    onStartEngine = {
                        if (!privileged) {
                            openToolWindow(context, "shizuku")
                        } else if (!config.onboardingCompleted && config.entries.isEmpty()) {
                            showWizard = true
                        } else {
                            scope.launch {
                                val r = guard.startEngine()
                                vm.showNotice(
                                    if (r.isSuccess) "Shell 常驻引擎已启动"
                                    else "启动失败：${r.exceptionOrNull()?.message ?: "请检查权限"}"
                                )
                            }
                        }
                    },
                    onOpenWizard = { showWizard = true }
                )

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        showWizard -> GuardOnboardingWizardPane(
                            apps = apps,
                            privileged = privileged,
                            busy = busy,
                            onCancel = { showWizard = false },
                            onConfirm = { selectedPkgs, defaultMode ->
                                scope.launch {
                                    val sum = guard.completeOnboarding(selectedPkgs, defaultMode)
                                    showWizard = false
                                    vm.showNotice("已启用后台管理 · 加入 ${sum.enrolledPackages.size} 个应用")
                                }
                            }
                        )

                        selectedApp != null -> GuardAppExceptionDetailPane(
                            app = selectedApp,
                            guard = guard,
                            privileged = privileged,
                            busy = busy,
                            onEnroll = { mode -> requestEnroll(selectedApp, mode) },
                            onUpdateEntry = { transform ->
                                scope.launch {
                                    val res = guard.updateEntry(selectedApp.packageName, transform)
                                    vm.showNotice("${selectedApp.label}：${res.outcome.label}（${res.detail}）")
                                }
                            },
                            onUnenroll = {
                                scope.launch {
                                    val res = guard.unenroll(selectedApp.packageName)
                                    vm.showNotice("${selectedApp.label} 已移出名单：${res.detail}")
                                }
                            },
                            onEnforceSingle = {
                                scope.launch {
                                    val sum = guard.enforceNow(setOf(selectedApp.packageName), "手动单应用压制")
                                    vm.showNotice("执行完成：停止 ${sum.verifiedCount} · 跳过 ${sum.skippedCount} · 被拉起 ${sum.restartedCount} · 失败 ${sum.failedCount}")
                                }
                            }
                        )

                        tab == OmniGuardTab.APPS -> GuardThreeSectionAppsPane(
                            apps = apps,
                            searchQuery = search,
                            onSearchQueryChange = { search = it },
                            sortMode = sort,
                            onSortModeChange = { sort = it },
                            showSystemApps = showSystemApps,
                            onToggleSystemApps = { showSystemApps = it },
                            privileged = privileged,
                            busy = busy,
                            onEnroll = { app -> requestEnroll(app, GuardMode.FORCE_STOP) },
                            onSwitchMode = { app, newMode ->
                                scope.launch {
                                    val res = guard.updateEntry(app.packageName) { it.copy(mode = newMode) }
                                    vm.showNotice("${app.label} 已切换为「${newMode.label}」：${res.detail}")
                                }
                            },
                            onOpenExceptionSettings = { app -> selectedPkg = app.packageName }
                        )

                        tab == OmniGuardTab.WAKEUPS -> GuardWakeupChainPane(
                            events = events,
                            onClearLogs = { guard.clearLogs() }
                        )

                        tab == OmniGuardTab.RULES -> GuardRulesAndRestorePane(
                            config = config,
                            engineState = engineState,
                            privileged = privileged,
                            busy = busy,
                            onToggleEngine = { enable ->
                                scope.launch {
                                    if (enable) {
                                        if (!config.onboardingCompleted && config.entries.isEmpty()) {
                                            showWizard = true
                                        } else {
                                            val r = guard.startEngine()
                                            vm.showNotice(
                                                if (r.isSuccess) "Shell 常驻引擎已启动"
                                                else "启动失败：${r.exceptionOrNull()?.message ?: "请检查权限"}"
                                            )
                                        }
                                    } else {
                                        guard.stopEngine()
                                        vm.showNotice("已停止 Shell 守护进程（持久限制仍保持，可一键还原）")
                                    }
                                }
                            },
                            onUpdateConfig = { guard.updateConfig(transform = it) },
                            onOpenWizard = { showWizard = true },
                            onRequestRestoreAll = {
                                prompt = GuardConfirmation(
                                    title = "一键还原所有后台限制",
                                    message = "将停止后台管理引擎，把黑域名单内所有应用的 RUN_IN_BACKGROUND、RUN_ANY_IN_BACKGROUND 和待机分组恢复至加入前记录的原值，并解冻已冻结应用。",
                                    confirm = "确认还原"
                                ) {
                                    scope.launch {
                                        val sum = guard.restoreAll()
                                        vm.showNotice("一键还原完成：成功 ${sum.verifiedCount} 项，失败 ${sum.failedCount} 项")
                                    }
                                }
                            }
                        )

                        tab == OmniGuardTab.FREEZE -> GuardFreezeToolPane(
                            apps = apps,
                            privileged = privileged,
                            busy = busy,
                            onSetFrozen = { app, freeze ->
                                if (freeze) {
                                    prompt = GuardConfirmation(
                                        title = "冻结 ${app.label}？",
                                        message = "冻结（pm suspend）是独立工具，与黑域待机/强停分离。冻结后该应用图标变灰且无法接收通知，可随时在此页解冻或点击「解冻并启动」。",
                                        confirm = "确认冻结"
                                    ) {
                                        scope.launch {
                                            val res = guard.setAppFrozen(app.packageName, true)
                                            vm.showNotice("${app.label}：${res.detail}")
                                        }
                                    }
                                } else {
                                    scope.launch {
                                        val res = guard.setAppFrozen(app.packageName, false)
                                        vm.showNotice("${app.label}：${res.detail}")
                                    }
                                }
                            },
                            onThawAndLaunch = { app ->
                                scope.launch { vm.showNotice(guard.thawAndLaunch(app.packageName)) }
                            }
                        )
                    }
                }
            }
        }

        prompt?.let { p ->
            BackHandler { prompt = null }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
                    .clickable { prompt = null },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .background(Color(0xFF172439), RoundedCornerShape(22.dp))
                        .clickable { }
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(p.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        p.message,
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 15.sp,
                        lineHeight = 22.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CleanActionBtn("取消") { prompt = null }
                        CleanActionBtn(p.confirm, primary = true, enabled = !busy) {
                            prompt = null
                            p.action()
                        }
                    }
                }
            }
        }
    }
}
