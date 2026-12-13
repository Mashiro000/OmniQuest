package com.omniquest.app.keymapper

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionCircleGlassButton
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionNavEntry
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.VisionToolSplitPane
import com.omniquest.app.ui.openToolWindow
import dev.questui.QuestSegmentedControl
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestToggle

private enum class KeyMapperNavTab(val id: String, val label: String, val icon: ImageVector, val group: String) {
    MAPPINGS("mappings", "映射", Icons.Rounded.Keyboard, ""),
    SCENES("scenes", "场景", Icons.Rounded.Layers, ""),
    LIBRARY("library", "动作库", Icons.AutoMirrored.Rounded.List, ""),
    DEVICES("devices", "设备", Icons.Rounded.Gamepad, ""),
    DIAGNOSTICS("diagnostics", "测试与诊断", Icons.Rounded.BugReport, "工具与设置"),
    SETTINGS("settings", "设置", Icons.Rounded.Settings, "工具与设置")
}

private data class PendingImpactAction(
    val title: String,
    val affectedRules: List<KeyMappingRule>,
    val confirmLabel: String,
    val onConfirm: () -> Unit
)

@Composable
fun KeyMapperScreen(vm: OmniQuestViewModel) {
    val controller = vm.container.keyMapper
    val config by vm.keyMapperConfig.collectAsState()
    val runtime by vm.keyMapperRuntime.collectAsState()
    val conflicts by vm.keyMapperConflicts.collectAsState()
    val activeMenu by vm.keyMapperActiveMenu.collectAsState()
    val awaitingOverlay by controller.waitingOverlayRule.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val overlaySettings = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { controller.finishOverlayAuthorization(true) }
    val installedApps by vm.apps.collectAsState()

    var currentTab by remember { mutableStateOf(KeyMapperNavTab.MAPPINGS) }
    var editingRule by remember { mutableStateOf<KeyMappingRule?>(null) }
    var pendingImpact by remember { mutableStateOf<PendingImpactAction?>(null) }
    var pendingForceEnable by remember { mutableStateOf<Pair<KeyMappingRule, KeyProtection.ConfirmationCheck>?>(null) }
    var batchMode by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vm.refreshKeyMapperStatus() }
    DisposableEffect(Unit) { onDispose { controller.stopRecordingKey() } }

    val navEntries = remember(config.rules.size, conflicts.size) {
        KeyMapperNavTab.entries.map { tab ->
            VisionNavEntry(
                id = tab.id,
                label = tab.label,
                icon = tab.icon,
                count = when (tab) {
                    KeyMapperNavTab.MAPPINGS -> config.rules.size.takeIf { it > 0 }?.toString()
                    KeyMapperNavTab.DIAGNOSTICS -> conflicts.size.takeIf { it > 0 }?.toString()
                    else -> null
                },
                group = tab.group
            )
        }
    }

    val pageTitle = when {
        editingRule != null -> if (editingRule!!.triggerKeyCodes.isEmpty()) "新建映射" else "编辑映射"
        else -> currentTab.label
    }

    Box(Modifier.fillMaxSize()) {
        VisionToolSplitPane(
            windowTitle = androidx.compose.ui.res.stringResource(com.omniquest.app.R.string.omnikey_name),
            pageTitle = pageTitle,
            navEntries = navEntries,
            selectedId = currentTab.id,
            onSelectNav = { id ->
                controller.stopRecordingKey()
                editingRule = null
                batchMode = false
                currentTab = KeyMapperNavTab.entries.firstOrNull { it.id == id } ?: KeyMapperNavTab.MAPPINGS
            },
            showBackButton = editingRule != null,
            onBack = {
                controller.stopRecordingKey()
                editingRule = null
            },
            bannerMessage = banner,
            onDismissBanner = { banner = null },
            headerActions = {
                if (editingRule == null && currentTab == KeyMapperNavTab.MAPPINGS) {
                    if (config.rules.isNotEmpty()) {
                        VisionCircleGlassButton(contentDescription = "批量管理", onClick = { batchMode = !batchMode }) {
                            Icon(
                                Icons.Rounded.Checklist,
                                contentDescription = null,
                                tint = if (batchMode) VisionTokens.Blue else VisionTokens.TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    VisionCircleGlassButton(contentDescription = "试按一个键", onClick = { currentTab = KeyMapperNavTab.DEVICES }) {
                        Icon(Icons.Rounded.TouchApp, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                    }
                    VisionCircleGlassButton(contentDescription = "新建映射", onClick = {
                        editingRule = KeyMappingRule(sceneId = config.activeSceneId, keyBehavior = config.defaultKeyBehavior)
                    }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(22.dp))
                    }
                }
            },
            sidebarFooter = {
                VisionGlassActionButton(
                    label = androidx.compose.ui.res.stringResource(com.omniquest.app.R.string.omnikey_recovery),
                    style = VisionButtonStyle.Secondary,
                    onClick = { context.startActivity(android.content.Intent(context, KeyMapperRecoveryWindow::class.java)) }
                )
                awaitingOverlay?.let { name ->
                    Text("$name · 等待悬浮窗授权", color = VisionTokens.TextSecondary)
                    VisionGlassActionButton(label = "打开系统授权", style = VisionButtonStyle.Primary, onClick = {
                        runCatching {
                            overlaySettings.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                .setData(android.net.Uri.parse("package:${context.packageName}")))
                        }.onFailure { banner = "此设备无法打开悬浮窗授权设置" }
                    })
                    VisionGlassActionButton(label = "跳过授权", style = VisionButtonStyle.Secondary, onClick = {
                        controller.finishOverlayAuthorization(false)
                    })
                }
                VisionGlassActionButton(
                    label = if (config.paused) "恢复全部映射" else "暂停全部映射",
                    style = if (config.paused) VisionButtonStyle.Primary else VisionButtonStyle.Secondary,
                    icon = if (config.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val next = !config.paused
                        vm.setKeyMapperPaused(next)
                        banner = if (next) "已临时暂停全部按键映射" else "已恢复按键映射"
                    }
                )
            }
        ) {
            val edit = editingRule
            if (edit != null) {
                KeyRuleEditorScreen(
                    initialRule = edit,
                    config = config,
                    installedApps = installedApps,
                    controller = controller,
                    onRequestAuth = {
                        editingRule = null
                        currentTab = KeyMapperNavTab.SETTINGS
                    },
                    onCancel = {
                        controller.stopRecordingKey()
                        editingRule = null
                    },
                    onSave = { saved, disableConflicts ->
                        controller.stopRecordingKey()
                        if (saved.forceEnabled || disableConflicts.isNotEmpty()) {
                            controller.upsertRuleForced(saved, disableConflicts)
                        } else {
                            vm.saveKeyMappingRule(saved)
                        }
                        banner = "已保存规则「${saved.displayTitle()}」"
                        editingRule = null
                    }
                )
            } else {
                when (currentTab) {
                    KeyMapperNavTab.MAPPINGS -> CleanMappingsTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        batchMode = batchMode,
                        onExitBatch = { batchMode = false },
                        onCreateRule = { editingRule = KeyMappingRule(sceneId = config.activeSceneId, keyBehavior = config.defaultKeyBehavior) },
                        onEditRule = { editingRule = it },
                        onRequestForceEnable = { rule, check -> pendingForceEnable = rule to check },
                        onJumpTemplates = { currentTab = KeyMapperNavTab.LIBRARY },
                        onJumpDetector = { currentTab = KeyMapperNavTab.DEVICES },
                        onNotice = { banner = it }
                    )

                    KeyMapperNavTab.SCENES -> KeyMapperScenesTab(
                        config = config,
                        installedApps = installedApps,
                        controller = controller,
                        onRequestDeleteScene = { sc ->
                            pendingImpact = PendingImpactAction(
                                title = "删除场景「${sc.name}」",
                                affectedRules = controller.findRulesUsingScene(sc.id),
                                confirmLabel = "确认删除（规则归入全局）",
                                onConfirm = {
                                    controller.deleteScene(sc.id)
                                    banner = "已删除场景「${sc.name}」"
                                    pendingImpact = null
                                }
                            )
                        },
                        onNotice = { banner = it }
                    )

                    KeyMapperNavTab.LIBRARY -> KeyMapperLibraryTab(
                        config = config,
                        controller = controller,
                        onApplyTemplateToEditor = { tplRule -> editingRule = tplRule },
                        onRequestDeleteMacro = { m ->
                            pendingImpact = PendingImpactAction(
                                title = "删除宏「${m.name}」",
                                affectedRules = controller.findRulesUsingMacro(m.id),
                                confirmLabel = "确认删除宏",
                                onConfirm = {
                                    controller.deleteMacro(m.id)
                                    banner = "已删除宏「${m.name}」"
                                    pendingImpact = null
                                }
                            )
                        },
                        onRequestDeleteMenu = { menu ->
                            pendingImpact = PendingImpactAction(
                                title = "删除动作菜单「${menu.name}」",
                                affectedRules = controller.findRulesUsingMenu(menu.id),
                                confirmLabel = "确认删除菜单",
                                onConfirm = {
                                    controller.deleteActionMenu(menu.id)
                                    banner = "已删除动作菜单「${menu.name}」"
                                    pendingImpact = null
                                }
                            )
                        },
                        onNotice = { banner = it }
                    )

                    KeyMapperNavTab.DEVICES -> KeyMapperDevicesTab(
                        config = config,
                        controller = controller,
                        onCreateRuleWithKey = { keyCode, deviceId ->
                            editingRule = KeyMappingRule(
                                sceneId = config.activeSceneId,
                                triggerKeyCodes = if (keyCode > 0) listOf(keyCode) else emptyList(),
                                conditions = RuleConditions(inputDeviceIds = listOfNotNull(deviceId)),
                                keyBehavior = config.defaultKeyBehavior
                            )
                        },
                        onNotice = { banner = it }
                    )

                    KeyMapperNavTab.DIAGNOSTICS -> KeyMapperDiagnosticsTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        onJumpEditRule = { ruleId ->
                            config.rules.firstOrNull { it.id == ruleId }?.let { editingRule = it }
                        },
                        onJumpAuthSettings = { currentTab = KeyMapperNavTab.SETTINGS },
                        onJumpKeyDetector = { currentTab = KeyMapperNavTab.DEVICES }
                    )

                    KeyMapperNavTab.SETTINGS -> KeyMapperSettingsTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        controller = controller
                    )
                }
            }
        }

        activeMenu?.let { menu ->
            ActionMenuOverlayModal(
                menu = menu,
                onSelectItem = { item ->
                    controller.testRunActionSpec(item.action)
                    if (menu.dismissOnSelect) controller.dismissActionMenu()
                },
                onDismiss = { controller.dismissActionMenu() }
            )
        }

        pendingImpact?.let { impact ->
            ImpactConfirmOverlay(
                title = impact.title,
                affectedRules = impact.affectedRules,
                confirmLabel = impact.confirmLabel,
                onConfirm = impact.onConfirm,
                onCancel = { pendingImpact = null }
            )
        }

        pendingForceEnable?.let { (rule, check) ->
            ForceEnableConfirmOverlay(
                title = "确认强制开启「${rule.displayTitle()}」",
                check = check,
                onForceEnableCoexist = {
                    controller.enableRuleForced(rule.id)
                    banner = "已强制开启「${rule.displayTitle()}」"
                    pendingForceEnable = null
                },
                onForceEnableDisableConflicts = if (check.conflictingRules.isNotEmpty()) {
                    {
                        controller.enableRuleForced(rule.id, check.conflictingRules.map { it.id }.toSet())
                        banner = "已强制开启「${rule.displayTitle()}」并停用冲突规则"
                        pendingForceEnable = null
                    }
                } else null,
                onCancel = { pendingForceEnable = null }
            )
        }
    }
}

/**
 * 1.1 映射列表：完全对齐 ShizukuScreen 的清透呼吸感排版（Hero 状态卡 + 极简搜索 + 单一分组表）。
 */
@Composable
private fun CleanMappingsTab(
    vm: OmniQuestViewModel,
    config: KeyMapperConfig,
    runtime: KeyMapperRuntimeState,
    controller: KeyMapperController,
    batchMode: Boolean,
    onExitBatch: () -> Unit,
    onCreateRule: () -> Unit,
    onEditRule: (KeyMappingRule) -> Unit,
    onRequestForceEnable: (KeyMappingRule, KeyProtection.ConfirmationCheck) -> Unit,
    onJumpTemplates: () -> Unit,
    onJumpDetector: () -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var filterSceneIdx by remember { mutableStateOf(0) } // 0 = 全部
    var selectedIds by remember(batchMode) { mutableStateOf(setOf<String>()) }

    val sceneMap = remember(config.scenes) { config.scenes.associateBy { it.id } }
    val activeSceneName = sceneMap[config.activeSceneId]?.name ?: "全局"
    val filterSceneId = if (filterSceneIdx == 0) null else config.scenes.getOrNull(filterSceneIdx - 1)?.id

    val filteredRules = remember(config.rules, search, filterSceneId) {
        val q = search.trim()
        config.rules
            .filter { r ->
                (filterSceneId == null || r.sceneId == filterSceneId) &&
                    (q.isBlank() ||
                        r.displayTitle().contains(q, true) ||
                        KeyCodeCatalog.formatTriggerKeys(r.triggerKeyCodes).contains(q, true) ||
                        r.actions.any { it.summary().contains(q, true) })
            }
            .sortedByDescending { it.priority }
    }

    VisionContentList {
        // Hero 状态卡（完全对齐 ShizukuStatusCard）
        item(key = "km_hero") {
            val accent = when {
                config.paused -> VisionTokens.Amber
                runtime.fullyActive && config.masterEnabled -> VisionTokens.Green
                runtime.fullyActive -> VisionTokens.Blue
                else -> VisionTokens.Amber
            }
            VisionHeroStatusCard(
                icon = Icons.Rounded.Keyboard,
                accent = accent,
                title = when {
                    config.paused -> "按键映射已暂停"
                    runtime.fullyActive && config.masterEnabled -> "按键映射运行中"
                    runtime.fullyActive -> "无障碍服务已就绪"
                    else -> "等待启用无障碍服务"
                },
                badgeText = if (runtime.shizukuConnected) "Shizuku 已连接" else "Shizuku 离线",
                badgeColor = if (runtime.shizukuConnected) VisionTokens.Green else VisionTokens.TextSecondary,
                subtitle = "当前场景：$activeSceneName · 已启用 ${config.rules.count { it.enabled }} / ${config.rules.size} 条规则 · ${KeyMapperEngine.formatFilterModeSummary(config)}",
                trailing = {
                    if (!runtime.fullyActive) {
                        VisionGlassActionButton(
                            label = if (runtime.shizukuConnected || runtime.writeSecureSettingsGranted) "一键授权" else "启动 Shizuku",
                            style = VisionButtonStyle.Primary,
                            onClick = {
                                if (runtime.shizukuConnected || runtime.writeSecureSettingsGranted) vm.enableKeyMapperServiceViaShizuku()
                                else openToolWindow(context, "shizuku")
                            }
                        )
                    } else {
                        QuestToggle(
                            checked = config.masterEnabled,
                            onCheckedChange = { vm.setKeyMapperEnabled(it) }
                        )
                    }
                }
            )
        }

        // 批量操作栏（仅批量模式下显示）
        if (batchMode) {
            item(key = "km_batch") {
                VisionGroup("批量管理") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("已选 ${selectedIds.size} 条", color = VisionTokens.TextSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        VisionGlassActionButton("启用", enabled = selectedIds.isNotEmpty(), onClick = {
                            controller.batchToggleRules(selectedIds, true); onNotice("已批量启用"); onExitBatch()
                        })
                        VisionGlassActionButton("停用", enabled = selectedIds.isNotEmpty(), onClick = {
                            controller.batchToggleRules(selectedIds, false); onNotice("已批量停用"); onExitBatch()
                        })
                        VisionGlassActionButton("导出", icon = Icons.Rounded.ContentCopy, enabled = selectedIds.isNotEmpty(), onClick = {
                            val dump = controller.exportBackupJson(includeScenes = false, includeLibrary = false, onlyRuleIds = selectedIds)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("keymapper_selected", dump))
                            onNotice("已复制所选规则 JSON")
                        })
                        VisionGlassActionButton("删除", style = VisionButtonStyle.Destructive, enabled = selectedIds.isNotEmpty(), onClick = {
                            controller.batchDeleteRules(selectedIds); onNotice("已删除所选规则"); onExitBatch()
                        })
                    }
                }
            }
        }

        // 规则列表为空时：极简引导表（3 个清晰入口，无杂乱空卡片）
        if (config.rules.isEmpty()) {
            item(key = "km_empty_guide") {
                VisionGroup("快速开始") {
                    VisionRow(
                        icon = Icons.Rounded.Add,
                        iconTint = VisionTokens.Blue,
                        title = "新建第一条按键映射",
                        subtitle = "自定义 Quest 音量键、手柄或键盘的短按、长按、双击与组合键",
                        showDivider = true,
                        onClick = onCreateRule,
                        trailing = { VisionChevronTrailing() }
                    )
                    VisionRow(
                        icon = Icons.Rounded.AutoAwesome,
                        iconTint = VisionTokens.Green,
                        title = "从常用模板一键导入",
                        subtitle = "内置长按音量+截图、长按音量-呼出快捷菜单、组合键静音等预设",
                        showDivider = true,
                        onClick = onJumpTemplates,
                        trailing = { VisionChevronTrailing() }
                    )
                    VisionRow(
                        icon = Icons.Rounded.TouchApp,
                        iconTint = VisionTokens.Purple,
                        title = "试按一个实体键",
                        subtitle = "先检测手柄或音量键的键码，再一键带入新建映射规则",
                        onClick = onJumpDetector,
                        trailing = { VisionChevronTrailing() }
                    )
                }
            }
        } else {
            // 有规则时：极简搜索 + 场景分段
            item(key = "km_filter") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuestTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = "搜索规则",
                        placeholder = "按名称、按键或动作筛选",
                        shape = QuestTextFieldShape.Pill,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val sceneLabels = listOf("全部") + config.scenes.map { it.name }
                    QuestSegmentedControl(
                        labels = sceneLabels,
                        selected = filterSceneIdx.coerceIn(0, sceneLabels.lastIndex),
                        onSelect = { filterSceneIdx = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // 规则分组表：每行干净只有 图标 + 标题/单行摘要 + 开关 + 箭头
            item(key = "km_rules_table") {
                VisionGroup("映射规则 (${filteredRules.size})") {
                    if (filteredRules.isEmpty()) {
                        VisionRow(title = "没有匹配的规则", subtitle = "请调整搜索关键词或切换场景筛选")
                    } else {
                        filteredRules.forEachIndexed { idx, rule ->
                            val isSelected = rule.id in selectedIds
                            val sceneName = sceneMap[rule.sceneId]?.name ?: "全局"
                            VisionRow(
                                icon = if (batchMode) {
                                    if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank
                                } else Icons.Rounded.Gamepad,
                                iconTint = if (rule.enabled) VisionTokens.Blue else VisionTokens.TextTertiary,
                                title = rule.displayTitle(),
                                subtitle = KeyProtection.unsupportedReason(rule)
                                    ?: "${rule.triggerType.label} ${KeyCodeCatalog.formatTriggerKeys(rule.triggerKeyCodes)} → ${rule.primaryActionSummary()} · $sceneName",
                                showDivider = idx < filteredRules.lastIndex,
                                onClick = {
                                    if (batchMode) {
                                        selectedIds = if (isSelected) selectedIds - rule.id else selectedIds + rule.id
                                    } else {
                                        onEditRule(rule)
                                    }
                                },
                                trailing = {
                                    if (!batchMode) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            QuestToggle(
                                                checked = rule.enabled,
                                                onCheckedChange = { enabled ->
                                                    if (!enabled) {
                                                        vm.toggleKeyMappingRule(rule.id, false)
                                                    } else {
                                                        val hardBlock = KeyProtection.unsupportedReason(rule)
                                                        if (hardBlock != null) {
                                                            onNotice(hardBlock)
                                                        } else {
                                                            val check = KeyProtection.checkConfirmation(rule.copy(enabled = true), config)
                                                            if (check.needsConfirmation) {
                                                                onRequestForceEnable(rule, check)
                                                            } else {
                                                                vm.toggleKeyMappingRule(rule.id, true)
                                                            }
                                                        }
                                                    }
                                                }
                                            )
                                            VisionChevronTrailing()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
