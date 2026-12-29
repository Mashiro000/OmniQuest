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
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Shield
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
    OVERVIEW("概览与休眠", Icons.Rounded.Bedtime),
    APPS("应用管理", Icons.Rounded.Apps),
    AUTO("自动规则", Icons.Rounded.AutoMode),
    LOGS("执行日志", Icons.AutoMirrored.Rounded.ReceiptLong)
}

private data class GuardConfirmation(
    val title: String, val message: String, val confirm: String, val action: () -> Unit
)

@Composable
fun OmniGuardScreen(vm: OmniQuestViewModel, embedded: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val guard = vm.container.omniGuard
    val config by guard.config.collectAsState()
    val apps by guard.apps.collectAsState()
    val memory by guard.memory.collectAsState()
    val dynamic by guard.dynamicSnapshot.collectAsState()
    val refreshing by guard.isRefreshing.collectAsState()
    val busy by guard.isBusy.collectAsState()
    val summary by guard.lastBatchSummary.collectAsState()
    val logs by guard.logs.collectAsState()
    val shizuku by vm.container.shizuku.status.collectAsState()
    val adb by vm.container.commandGateway.connectionState.collectAsState()
    val privileged = (shizuku.connected || adb == com.omniquest.core.model.AdbConnectionState.CONNECTED) &&
        guard.isPrivilegedConnected
    var tab by remember { mutableStateOf(OmniGuardTab.OVERVIEW) }
    var search by remember { mutableStateOf("") }
    var systemConfirmed by remember(tab) { mutableStateOf(false) }
    var source by remember(tab) { mutableStateOf(GuardAppSourceFilter.THIRD_PARTY) }
    var filter by remember { mutableStateOf(GuardAppStateFilter.ALL) }
    var sort by remember { mutableStateOf(GuardSortMode.RSS_DESC) }
    var selected by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<GuardConfirmation?>(null) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    val complete = rememberModuleScanCompleted("omniguard")
    val managed = apps.filter { it.isManaged && it.isRunning && !it.isProtected && !it.isFrozen }
    val selectedApp = apps.firstOrNull { it.packageName == selected }

    LaunchedEffect(guard) {
        guard.refreshAll()
        while (isActive) {
            delay(4000)
            if (!guard.isBusy.value && !guard.isRefreshing.value && scanJob == null) {
                withContext(Dispatchers.IO) { guard.refreshRuntimeLive() }
            }
        }
    }

    fun scan() {
        if (scanJob != null || busy) return
        scanJob = scope.launch {
            try {
                guard.refreshAndAwait()
                ensureActive()
                SpatialScanSession.markCompleted("omniguard")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm.showNotice(e.message ?: "后台扫描失败")
            } finally { scanJob = null }
        }
    }

    fun back() {
        when {
            selected != null -> selected = null
            embedded -> {
                source = GuardAppSourceFilter.THIRD_PARTY
                systemConfirmed = false
                SpatialScanSession.reset("omniguard")
            }
            else -> (context as? Activity)?.finish()
        }
    }

    fun preview() {
        scope.launch {
            val batch = guard.buildHibernatePreview()
            if (batch.willProcess.isEmpty()) {
                vm.showNotice("没有通过保护检查的受管后台")
                return@launch
            }
            val approved = batch.willProcess.mapTo(mutableSetOf()) { it.packageName }
            prompt = GuardConfirmation("复核后台策略", buildString {
                append("驻留内存合计 ${batch.totalRssKb / 1024} MB，实际变化以处理后读数为准。")
                append("保护跳过 ${batch.willSkip.size} 项。限制后台或强停可能中断任务。\n")
                batch.willProcess.forEach { append("\n${it.label} · ${it.policyLevel.label}") }
            }, "确认处理") {
                scope.launch { vm.showNotice(guard.cleanBackgroundNow("guard", approved).message) }
            }
        }
    }

    val body: @Composable () -> Unit = {
        BackHandler(enabled = embedded || selected != null) { back() }
        SpatialMasterDetailShell(
            sectionTitle = selectedApp?.label ?: "后台守护",
            backLabel = if (!embedded && selected == null) "关闭" else "返回",
            onBack = ::back,
            topBarTrailing = {
                if (!privileged) CleanActionBtn("授权 Shizuku") { openToolWindow(context, "shizuku") }
                CleanActionBtn(if (refreshing) "刷新中…" else "刷新", enabled = !busy && !refreshing) { guard.refreshAll() }
            },
            navItems = OmniGuardTab.entries.map {
                MasterDetailNavItem(it.name, it.label, it.icon, when (it) {
                    OmniGuardTab.OVERVIEW -> managed.size.toString()
                    OmniGuardTab.APPS -> apps.size.toString()
                    OmniGuardTab.AUTO -> when {
                        !config.autoEnabled -> "关"
                        config.dryRunOnly -> "预览"
                        else -> "开"
                    }
                    OmniGuardTab.LOGS -> logs.size.toString()
                })
            },
            selectedId = tab.name,
            onSelectNav = { selected = null; tab = OmniGuardTab.valueOf(it) }
        ) {
            if (selectedApp != null) {
                GuardDetail(selectedApp, guard, privileged, busy, config, dynamic.probeSucceeded,
                    confirm = { prompt = it }, notify = { vm.showNotice(it) })
            } else when (tab) {
                OmniGuardTab.OVERVIEW -> GuardEmbeddedOverviewPane(
                    memory, dynamic, privileged, busy, config, apps, managed, summary,
                    onOpenShizuku = { openToolWindow(context, "shizuku") },
                    onHibernateAll = ::preview,
                    onEnrollAllThirdParty = {
                        prompt = GuardConfirmation("批量加入守护", "只纳管通过保护检查的第三方应用。已开启的自动策略也会作用于这些应用。", "确认加入") {
                            guard.enrollAllThirdPartyApps()
                        }
                    },
                    onOpenAppsTab = { tab = OmniGuardTab.APPS }
                )
                OmniGuardTab.APPS -> GuardEmbeddedAppsPane(
                    apps, search, { search = it }, source, filter, sort,
                    { requested ->
                        if (requested.requiresWarning(systemConfirmed)) {
                            prompt = GuardConfirmation(
                                "进入系统应用管理？",
                                "这里包含桌面、追踪和系统服务。限制它们可能导致黑屏、定位失效或无法正常操作头显。\n\n系统应用默认不加入守护。继续只会显示列表，请仅调整你了解的应用。",
                                "了解风险，继续"
                            ) {
                                systemConfirmed = true
                                source = requested
                            }
                        } else source = requested
                    }, { filter = it }, { sort = it }, { selected = it.packageName }
                )
                OmniGuardTab.AUTO -> GuardEmbeddedAutomationPane(
                    config, busy, privileged,
                    onUpdateConfig = { change ->
                        val next = change(config)
                        if (!next.dryRunOnly && (config.dryRunOnly || (next.autoEnabled && !config.autoEnabled))) {
                            prompt = GuardConfirmation("开启实际执行？", "确认后守护操作可改变后台权限，并可能中断运行中的任务。", "开启") {
                                guard.updateConfig(change)
                            }
                        } else guard.updateConfig(change)
                    },
                    onPreset = { preset ->
                        prompt = GuardConfirmation(preset.label, preset.description +
                            if (preset == GuardPreset.PREVIEW) "" else " 将开启自动执行并退出预览模式。", "应用预设") {
                            guard.applyPreset(preset)
                        }
                    },
                    onRequestRestoreAll = {
                        prompt = GuardConfirmation("还原后台限制", "暂停自动执行，解除守护设置的冻结、后台限制和待机。未通过回读的项目保留记录供重试。", "确认还原") {
                            guard.updateConfig { it.copy(autoEnabled = false, dryRunOnly = true) }
                            guard.restoreAllRestrictions { vm.showNotice(it) }
                        }
                    }
                )
                OmniGuardTab.LOGS -> GuardEmbeddedLogsPane(logs) { guard.clearLogs() }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (embedded) SpatialScanStageContainer(
            phase = when {
                scanJob != null -> SpatialScanPhase.SCANNING
                complete -> SpatialScanPhase.RESULTS
                else -> SpatialScanPhase.IDLE
            },
            title = "智能休眠后台进程\n释放头显可用运行内存",
            subtitle = "检测高占用后台与内存水位，保护前台游戏、音频与 VPN",
            accentPrimary = Color(0xFF38BDF8), accentSecondary = Color(0xFF818CF8),
            emblemStyle = EmblemStyle.GUARD_SHIELD,
            features = listOf(
                ScanFeatureHighlight(Icons.Rounded.Bedtime, "后台休眠", "检测运行中的第三方应用"),
                ScanFeatureHighlight(Icons.Rounded.Shield, "保护检查", "跳过可见窗口、音频与 VPN"),
                ScanFeatureHighlight(Icons.Rounded.AutoMode, "自动规则", "按需选择三种预设")
            ),
            scanningTitle = "正在检测后台进程…",
            scanningDetail = "正在读取可用内存、进程 RSS 与受保护服务",
            onStartScan = ::scan, onCancelScan = { scanJob?.cancel() },
            secondaryActionLabel = "直接进入", onSecondaryAction = { SpatialScanSession.markCompleted("omniguard") },
            resultsContent = body
        ) else body()

        prompt?.let { p ->
            BackHandler { prompt = null }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .62f)).clickable { prompt = null },
                contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().background(Color(0xFF172439), RoundedCornerShape(22.dp))
                    .clickable { }.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(p.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    Text(p.message, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CleanActionBtn("取消") { prompt = null }
                        CleanActionBtn(p.confirm, primary = true, enabled = !busy) { prompt = null; p.action() }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuardDetail(
    app: GuardAppEntry,
    guard: OmniGuardController,
    privileged: Boolean,
    busy: Boolean,
    config: OmniGuardConfig,
    protectionReady: Boolean,
    confirm: (GuardConfirmation) -> Unit,
    notify: (String) -> Unit
) {
    val pkg = app.packageName
    var detail by remember(pkg) { mutableStateOf<GuardAppLiveDetail?>(null) }
    var revision by remember(pkg) { mutableIntStateOf(0) }
    LaunchedEffect(pkg, privileged, busy, revision) {
        if (!privileged) detail = null
        else if (!busy) {
            try {
                detail = guard.inspectAppDetail(pkg)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                detail = null
                notify("未能读取应用状态")
            }
        }
    }
    val live = detail
    val locked = !app.canConfigure
    val canAct = !locked && !app.isProtected && privileged && protectionReady && !busy && !config.dryRunOnly
    val tracked = pkg in config.frozenPackages
    val levels = GuardPolicyLevel.entries.filter {
        if (app.isSystemApp && app.sharedUid) it == GuardPolicyLevel.STANDBY
        else it != GuardPolicyLevel.FREEZE || (!app.isGame && !app.isSystemApp)
    }
    fun run(action: String) {
        guard.executeSingleAction(pkg, action) {
            notify(it)
            revision++
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(app.suggestion, color = Color(0xFFBAE6FD), fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
        Text(pkg, color = Color.White.copy(alpha = .7f), fontSize = 13.sp)
        fun mb(kb: Long?) = kb?.let { "${it / 1024} MB" } ?: "未知"
        val wake = when (live?.holdsWakeLock) { true -> "持有"; false -> "未持有"; null -> "未知" }
        Text("RSS ${mb(app.rssKb)}   ·   PSS ${mb(live?.pssKb)}   ·   活跃服务 ${live?.serviceCount ?: "未知"}   ·   唤醒锁 $wake",
            color = Color.White, fontSize = 14.sp)
        Text("后台权限 ${live?.backgroundMode ?: "未知"}   ·   待机分组 ${live?.standbyBucket ?: "未知"}   ·   自启 ${live?.bootMode ?: "未核实"}",
            color = Color.White, fontSize = 14.sp)
        if (live?.bootMode == "allow" && app.isGame && !app.isProtected && !locked) {
            Text("建议禁自启 · 可在智能优化中复核", color = Color(0xFFFBBF24))
        }
        val status = when {
            locked -> "此应用受保护，守护不会处理"
            app.isProtected -> "${app.protectionReason.label} · 可调整名单，保护期间跳过执行"
            app.isSystemApp && !app.isManaged -> "默认不处理。手动加入后从 L1 待机开始，不支持冻结。"
            !privileged -> "仅供查看 · 请先连接 Shizuku 或本机 ADB"
            !protectionReady -> "保护状态未核实，已暂停限制操作"
            config.dryRunOnly -> "仅预览 · 请在自动规则中确认开启实际执行"
            else -> null
        }
        if (app.isSystemApp && app.sharedUid) {
            Text("此应用与其他组件共享 UID，仅提供单包待机，避免限制其他组件。", color = Color(0xFFFBBF24), fontSize = 13.sp)
        }
        status?.let { Text(it, color = Color(0xFFFBBF24), fontSize = 13.sp) }
        if (!locked) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CleanActionBtn(if (app.isManaged) "移出守护" else "加入守护",
                    enabled = !busy) {
                    if (app.isSystemApp && !app.isManaged) {
                        confirm(GuardConfirmation("加入系统应用", "${app.label}（$pkg）将使用 L1 待机。系统服务可能中断，影响桌面、追踪或通知。移出守护不会自动撤销已执行的限制。", "确认加入") {
                            guard.toggleManaged(pkg)
                        })
                    } else guard.toggleManaged(pkg)
                }
                CleanActionBtn(if (app.isUserProtected) "取消保护" else "保持后台运行", enabled = !busy) {
                    guard.toggleUserProtected(pkg)
                }
                CleanActionBtn("刷新详情", enabled = !busy) { revision++ }
            }
            if (!app.isProtected && !app.isFrozen && (!app.isSystemApp || app.isManaged)) {
                Text("单独策略 · ${app.policyLevel.label}", color = Color.White, fontSize = 15.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    levels.forEach { level ->
                        CleanActionBtn(level.label, primary = level == app.policyLevel, enabled = !busy && protectionReady) {
                            if (app.isSystemApp && level != GuardPolicyLevel.STANDBY) {
                                confirm(GuardConfirmation("调整系统应用策略", "${app.label} 将使用 ${level.label}，可能中断后台任务和通知。", "确认设置") {
                                    guard.setAppPolicy(pkg, level)
                                })
                            } else if (level == GuardPolicyLevel.FREEZE) {
                                confirm(GuardConfirmation("设为冻结策略", "冻结期间无法正常运行或接收通知。仅对本应用生效。", "确认设置") {
                                    guard.setAppPolicy(pkg, level)
                                })
                            } else guard.setAppPolicy(pkg, level)
                        }
                    }
                }
                Text(when {
                    app.isSystemApp && app.sharedUid -> "L1 降低唤醒频率。"
                    app.isSystemApp -> "L1 降低唤醒频率，L2 限制后台运行，L3 同时强停进程。"
                    else -> "L1 降低唤醒频率，L2 限制后台运行，L3 同时强停进程。L4 冻结仅用于非游戏应用。"
                }, color = Color.LightGray, fontSize = 13.sp)
                CleanActionBtn("立即执行 · ${app.policyLevel.shortLabel}", primary = true,
                    enabled = canAct && app.policyLevel in levels) {
                    val action = when (app.policyLevel) {
                        GuardPolicyLevel.STANDBY -> "standby"
                        GuardPolicyLevel.RESTRICT_BG -> "restrict_bg"
                        GuardPolicyLevel.HIBERNATE -> "hibernate"
                        GuardPolicyLevel.FREEZE -> "freeze"
                    }
                    confirm(GuardConfirmation(app.policyLevel.label, "${app.label} 的后台任务或通知可能中断。执行前将再次检查保护状态。", "确认执行") { run(action) })
                }
            }
            if (privileged) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tracked) {
                    CleanActionBtn("解除冻结", enabled = !busy) { run("unfreeze") }
                    CleanActionBtn("解冻并启动", enabled = canAct) {
                        guard.thawAndLaunch(pkg) { notify(it) }
                    }
                } else if (!app.isFrozen) {
                    CleanActionBtn("打开应用", enabled = !busy) { guard.openApp(pkg) }
                    if (pkg in config.standbyPackages) CleanActionBtn("解除待机", enabled = !busy) { run("unstandby") }
                    if (pkg in config.restrictedBgTrackedPackages) CleanActionBtn("恢复后台", enabled = !busy) { run("restore_bg") }
                }
            }
        }
    }
}
