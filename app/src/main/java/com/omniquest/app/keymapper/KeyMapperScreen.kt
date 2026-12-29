package com.omniquest.app.keymapper

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.R
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionCircleGlassButton
import com.omniquest.app.ui.VisionContentList
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionNavEntry
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionStatusBadge
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.VisionToolSplitPane
import com.omniquest.app.ui.openToolWindow
import dev.questui.QuestSegmentedControl
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestToggle

private enum class KeyMapperNavTab(val id: String, val label: String, val icon: ImageVector) {
    MAPPINGS("mappings", "按键映射", Icons.Rounded.Keyboard),
    TEMPLATES("templates", "常用模板", Icons.Rounded.AutoAwesome),
    ADVANCED("advanced", "高级与设置", Icons.Rounded.Settings)
}

private enum class AdvancedSubSection(val label: String) {
    SETTINGS("设置与授权"),
    SCENES("场景"),
    LIBRARY("宏与面板"),
    DEVICES("按键检测"),
    DIAGNOSTICS("诊断与日志")
}

private data class PendingImpactAction(
    val title: String,
    val affectedRules: List<KeyMappingRule>,
    val confirmLabel: String,
    val onConfirm: () -> Unit
)

private data class QuickTemplateItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val rule: KeyMappingRule
)

@Composable
fun KeyMapperScreen(vm: OmniQuestViewModel, setupControlCenter: Boolean = false) {
    val controller = vm.container.keyMapper
    val config by vm.keyMapperConfig.collectAsState()
    val runtime by vm.keyMapperRuntime.collectAsState()
    val conflicts by vm.keyMapperConflicts.collectAsState()
    val activeMenu by vm.keyMapperActiveMenu.collectAsState()
    val awaitingOverlay by controller.waitingOverlayRule.collectAsState()
    val canUndo by controller.canUndo.collectAsState()
    val installedApps by vm.apps.collectAsState()
    val context = LocalContext.current

    val overlaySettings = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { controller.finishOverlayAuthorization(true) }

    var currentTab by remember { mutableStateOf(KeyMapperNavTab.MAPPINGS) }
    var advancedSub by remember { mutableIntStateOf(0) }
    var editingRule by remember { mutableStateOf<KeyMappingRule?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }
    var pendingImpact by remember { mutableStateOf<PendingImpactAction?>(null) }
    var pendingForceEnable by remember { mutableStateOf<Pair<KeyMappingRule, KeyProtection.ConfirmationCheck>?>(null) }
    var showHomeSearch by remember { mutableStateOf(false) }
    var homeSearchQuery by remember { mutableStateOf("") }
    var banner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vm.refreshKeyMapperStatus() }
    DisposableEffect(Unit) { onDispose { controller.stopRecordingKey() } }

    fun openNewRule(prefill: KeyMappingRule = KeyMappingRule(sceneId = config.activeSceneId, keyBehavior = config.defaultKeyBehavior)) {
        editingIsNew = true
        editingRule = prefill
    }

    LaunchedEffect(setupControlCenter) {
        if (setupControlCenter) {
            openNewRule(KeyMappingRule(
                sceneId = config.activeSceneId,
                keyBehavior = config.defaultKeyBehavior,
                triggerType = KeyTriggerType.DOUBLE_PRESS,
                actions = listOf(KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE,
                    textOrUrl = "open_control_center", targetAppLabel = "打开控制中心"))
            ))
        }
    }

    fun openEditRule(rule: KeyMappingRule) {
        editingIsNew = false
        editingRule = rule
    }

    val navEntries = remember(config.rules.size, conflicts.size) {
        KeyMapperNavTab.entries.map { tab ->
            VisionNavEntry(
                id = tab.id,
                label = tab.label,
                icon = tab.icon,
                count = when (tab) {
                    KeyMapperNavTab.MAPPINGS -> config.rules.size.takeIf { it > 0 }?.toString()
                    KeyMapperNavTab.ADVANCED -> conflicts.size.takeIf { it > 0 }?.toString()
                    else -> null
                }
            )
        }
    }

    val pageTitle = when {
        editingRule != null -> if (editingIsNew) "新建按键映射" else "编辑按键映射"
        else -> currentTab.label
    }

    Box(Modifier.fillMaxSize()) {
        VisionToolSplitPane(
            windowTitle = stringResource(R.string.omnikey_name),
            pageTitle = pageTitle,
            navEntries = navEntries,
            selectedId = currentTab.id,
            onSelectNav = { id ->
                controller.stopRecordingKey()
                editingRule = null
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
                        VisionCircleGlassButton(contentDescription = "搜索映射", onClick = {
                            showHomeSearch = !showHomeSearch
                            if (!showHomeSearch) homeSearchQuery = ""
                        }) {
                            Icon(
                                Icons.Rounded.Search,
                                null,
                                tint = if (showHomeSearch) VisionTokens.Blue else VisionTokens.TextPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (canUndo) {
                        VisionCircleGlassButton(contentDescription = "撤销上次修改", onClick = {
                            if (controller.undoLastChange()) banner = "已撤销上一次修改"
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                    VisionCircleGlassButton(contentDescription = "新建映射", onClick = { openNewRule() }) {
                        Icon(Icons.Rounded.Add, null, tint = VisionTokens.TextPrimary, modifier = Modifier.size(22.dp))
                    }
                }
            },
            sidebarFooter = {
                awaitingOverlay?.let { name ->
                    Text("$name · 等待悬浮窗授权", color = VisionTokens.TextSecondary)
                    VisionGlassActionButton(label = "打开系统授权", style = VisionButtonStyle.Primary, onClick = {
                        runCatching {
                            overlaySettings.launch(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                    .setData(Uri.parse("package:${context.packageName}"))
                            )
                        }.onFailure { banner = "此设备无法打开悬浮窗授权设置" }
                    })
                    VisionGlassActionButton(label = "跳过授权", style = VisionButtonStyle.Secondary, onClick = {
                        controller.finishOverlayAuthorization(false)
                    })
                }
                VisionGlassActionButton(
                    label = if (config.paused) "恢复全部映射" else "一键暂停映射",
                    style = if (config.paused) VisionButtonStyle.Primary else VisionButtonStyle.Secondary,
                    icon = if (config.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val next = !config.paused
                        vm.setKeyMapperPaused(next)
                        banner = if (next) "已临时暂停全部按键映射，所有实体键恢复默认" else "已恢复按键映射"
                    }
                )
                VisionGlassActionButton(
                    label = stringResource(R.string.omnikey_recovery) + " · 双音量键按住 5 秒暂停全部",
                    style = VisionButtonStyle.Secondary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { context.startActivity(Intent(context, KeyMapperRecoveryWindow::class.java)) }
                )
            }
        ) {
            val edit = editingRule
            if (edit != null) {
                KeyRuleWizardScreen(
                    initialRule = edit,
                    isNewRule = editingIsNew,
                    config = config,
                    installedApps = installedApps,
                    controller = controller,
                    onRequestAuth = {
                        editingRule = null
                        currentTab = KeyMapperNavTab.ADVANCED
                        advancedSub = AdvancedSubSection.SETTINGS.ordinal
                    },
                    onDeleteRule = { id ->
                        controller.deleteRule(id)
                        editingRule = null
                        banner = "已删除映射规则（可点击右上角撤销）"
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
                        banner = "已保存「${saved.displayTitle()}」"
                        editingRule = null
                    }
                )
            } else {
                when (currentTab) {
                    KeyMapperNavTab.MAPPINGS -> SimpleMappingsHomeTab(
                        vm = vm,
                        config = config,
                        runtime = runtime,
                        controller = controller,
                        showSearch = showHomeSearch,
                        searchQuery = homeSearchQuery,
                        onSearchQueryChange = { homeSearchQuery = it },
                        onCreateRule = { openNewRule() },
                        onEditRule = ::openEditRule,
                        onRequestForceEnable = { rule, check -> pendingForceEnable = rule to check },
                        onJumpTemplates = { currentTab = KeyMapperNavTab.TEMPLATES },
                        onJumpDetector = {
                            currentTab = KeyMapperNavTab.ADVANCED
                            advancedSub = AdvancedSubSection.DEVICES.ordinal
                        },
                        onNotice = { banner = it }
                    )

                    KeyMapperNavTab.TEMPLATES -> QuickTemplatesTab(
                        activeSceneId = config.activeSceneId,
                        defaultBehavior = config.defaultKeyBehavior,
                        onPickTemplate = { tplRule -> openNewRule(tplRule) },
                        onTestTemplate = { tplRule ->
                            controller.testRunRule(tplRule)
                            banner = "已试运行「${tplRule.displayTitle()}」"
                        }
                    )

                    KeyMapperNavTab.ADVANCED -> Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        QuestSegmentedControl(
                            labels = AdvancedSubSection.entries.map { it.label },
                            selected = advancedSub.coerceIn(0, AdvancedSubSection.entries.lastIndex),
                            onSelect = { advancedSub = it },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (AdvancedSubSection.entries[advancedSub.coerceIn(0, AdvancedSubSection.entries.lastIndex)]) {
                                AdvancedSubSection.SETTINGS -> KeyMapperSettingsTab(
                                    vm = vm,
                                    config = config,
                                    runtime = runtime,
                                    controller = controller
                                )
                                AdvancedSubSection.SCENES -> KeyMapperScenesTab(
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
                                AdvancedSubSection.LIBRARY -> KeyMapperLibraryTab(
                                    config = config,
                                    controller = controller,
                                    onApplyTemplateToEditor = { tplRule -> openNewRule(tplRule) },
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
                                AdvancedSubSection.DEVICES -> KeyMapperDevicesTab(
                                    config = config,
                                    controller = controller,
                                    onCreateRuleWithKey = { keyCode, deviceId ->
                                        openNewRule(
                                            KeyMappingRule(
                                                sceneId = config.activeSceneId,
                                                triggerKeyCodes = if (keyCode > 0) listOf(keyCode) else emptyList(),
                                                conditions = RuleConditions(inputDeviceIds = listOfNotNull(deviceId)),
                                                keyBehavior = config.defaultKeyBehavior
                                            )
                                        )
                                    },
                                    onNotice = { banner = it }
                                )
                                AdvancedSubSection.DIAGNOSTICS -> KeyMapperDiagnosticsTab(
                                    vm = vm,
                                    config = config,
                                    runtime = runtime,
                                    controller = controller,
                                    onJumpEditRule = { ruleId ->
                                        config.rules.firstOrNull { it.id == ruleId }?.let(::openEditRule)
                                    },
                                    onJumpAuthSettings = { advancedSub = AdvancedSubSection.SETTINGS.ordinal },
                                    onJumpKeyDetector = { advancedSub = AdvancedSubSection.DEVICES.ordinal }
                                )
                            }
                        }
                    }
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
                title = "确认开启「${rule.displayTitle()}」",
                check = check,
                onForceEnableCoexist = {
                    controller.enableRuleForced(rule.id)
                    banner = "已开启「${rule.displayTitle()}」"
                    pendingForceEnable = null
                },
                onForceEnableDisableConflicts = if (check.conflictingRules.isNotEmpty()) {
                    {
                        controller.enableRuleForced(rule.id, check.conflictingRules.map { it.id }.toSet())
                        banner = "已开启「${rule.displayTitle()}」并停用冲突规则"
                        pendingForceEnable = null
                    }
                } else null,
                onCancel = { pendingForceEnable = null }
            )
        }
    }
}

@Composable
private fun SimpleMappingsHomeTab(
    vm: OmniQuestViewModel,
    config: KeyMapperConfig,
    runtime: KeyMapperRuntimeState,
    controller: KeyMapperController,
    showSearch: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onCreateRule: () -> Unit,
    onEditRule: (KeyMappingRule) -> Unit,
    onRequestForceEnable: (KeyMappingRule, KeyProtection.ConfirmationCheck) -> Unit,
    onJumpTemplates: () -> Unit,
    onJumpDetector: () -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val sceneMap = remember(config.scenes) { config.scenes.associateBy { it.id } }

    val filteredRules = remember(config.rules, searchQuery) {
        val q = searchQuery.trim()
        config.rules
            .filter { r ->
                q.isBlank() ||
                    r.displayTitle().contains(q, true) ||
                    KeyCodeCatalog.formatTriggerKeys(r.triggerKeyCodes).contains(q, true) ||
                    r.actions.any { it.summary().contains(q, true) }
            }
            .sortedByDescending { it.createdAtMs }
    }

    VisionContentList {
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
                    config.paused -> "已临时暂停"
                    runtime.fullyActive && config.masterEnabled -> "按键映射运行中"
                    runtime.fullyActive -> "服务已就绪（当前已关闭）"
                    else -> "需要先开启无障碍监听"
                },
                badgeText = if (runtime.shizukuConnected) "Shizuku 已连接" else null,
                badgeColor = VisionTokens.Green,
                subtitle = if (config.rules.isEmpty()) {
                    "点右上角「+」只需三步：按下按键 → 选择操作 → 保存"
                } else {
                    "已启用 ${config.rules.count { it.enabled }} / ${config.rules.size} 条规则"
                },
                trailing = {
                    if (!runtime.fullyActive) {
                        VisionGlassActionButton(
                            label = if (runtime.shizukuConnected || runtime.writeSecureSettingsGranted) "一键开启" else "启动 Shizuku",
                            style = VisionButtonStyle.Primary,
                            onClick = {
                                if (runtime.shizukuConnected || runtime.writeSecureSettingsGranted) vm.enableKeyMapperServiceViaShizuku()
                                else openToolWindow(context, "shizuku")
                            }
                        )
                    } else {
                        QuestToggle(
                            checked = config.masterEnabled && !config.paused,
                            onCheckedChange = { checked ->
                                if (config.paused && checked) vm.setKeyMapperPaused(false)
                                vm.setKeyMapperEnabled(checked)
                            }
                        )
                    }
                }
            )
        }

        if (config.rules.isEmpty()) {
            item(key = "km_empty") {
                VisionGroup("快速开始") {
                    VisionRow(
                        icon = Icons.Rounded.Add,
                        iconTint = VisionTokens.Blue,
                        title = "新建第一条按键映射",
                        subtitle = "只需三步：录制按键、选择任意应用或系统操作、确认保存",
                        showDivider = true,
                        onClick = onCreateRule,
                        trailing = { VisionChevronTrailing() }
                    )
                    VisionRow(
                        icon = Icons.Rounded.AutoAwesome,
                        iconTint = VisionTokens.Green,
                        title = "从常用模板一键添加",
                        subtitle = "长按音量+打开控制中心、双击截图、长按录屏等开箱即用",
                        showDivider = true,
                        onClick = onJumpTemplates,
                        trailing = { VisionChevronTrailing() }
                    )
                    VisionRow(
                        icon = Icons.Rounded.TouchApp,
                        iconTint = VisionTokens.Purple,
                        title = "先试按一个实体键",
                        subtitle = "查看手柄或音量键的实时按键识别结果",
                        onClick = onJumpDetector,
                        trailing = { VisionChevronTrailing() }
                    )
                }
            }
        } else {
            if (showSearch) {
                item(key = "km_search") {
                    QuestTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        label = "搜索已创建的映射",
                        placeholder = "按按键或操作名称筛选",
                        shape = QuestTextFieldShape.Pill,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item(key = "km_rules") {
                VisionGroup("我的按键映射 (${filteredRules.size})") {
                    if (filteredRules.isEmpty()) {
                        VisionRow(title = "没有匹配的映射", subtitle = "请更换搜索关键词")
                    } else {
                        filteredRules.forEachIndexed { idx, rule ->
                            val sceneName = sceneMap[rule.sceneId]?.name
                            val keyText = "${rule.triggerType.label} ${KeyCodeCatalog.formatTriggerKeys(rule.triggerKeyCodes)}"
                            val behaviorText = when (rule.keyBehavior) {
                                KeyBehaviorMode.KEEP_ORIGINAL -> "保留原键"
                                KeyBehaviorMode.INTERCEPT_ON_MATCH -> "替换原键"
                                KeyBehaviorMode.INTERCEPT_ALWAYS -> "拦截原键"
                            }
                            val subtitle = KeyProtection.unsupportedReason(rule)
                                ?: buildString {
                                    append(keyText)
                                    append(" · ")
                                    append(behaviorText)
                                    if (!sceneName.isNullOrBlank() && rule.sceneId != KeyMappingRule.SCENE_GLOBAL_ID) {
                                        append(" · ")
                                        append(sceneName)
                                    }
                                }
                            VisionRow(
                                icon = Icons.Rounded.Gamepad,
                                iconTint = if (rule.enabled) VisionTokens.Blue else VisionTokens.TextTertiary,
                                title = rule.name.ifBlank { rule.primaryActionSummary() },
                                subtitle = subtitle,
                                showDivider = idx < filteredRules.lastIndex,
                                onClick = { onEditRule(rule) },
                                trailing = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        QuestSymbolButton(
                                            onClick = {
                                                controller.testRunRule(rule)
                                                onNotice("已试运行「${rule.displayTitle()}」")
                                            },
                                            size = QuestSymbolButtonSize.Small,
                                            contentDescription = "试运行 ${rule.displayTitle()}"
                                        ) { tint ->
                                            Icon(Icons.Rounded.PlayArrow, null, tint = tint, modifier = Modifier.size(16.dp))
                                        }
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
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickTemplatesTab(
    activeSceneId: String,
    defaultBehavior: KeyBehaviorMode,
    onPickTemplate: (KeyMappingRule) -> Unit,
    onTestTemplate: (KeyMappingRule) -> Unit
) {
    val templates = remember(activeSceneId, defaultBehavior) {
        listOf(
            QuickTemplateItem(
                title = "长按 音量+ → 打开控制中心",
                subtitle = "随时呼出三联悬浮控制中心，不影响单按调高音量",
                icon = Icons.Rounded.Tune,
                rule = KeyMappingRule(
                    name = "打开控制中心",
                    sceneId = activeSceneId,
                    triggerType = KeyTriggerType.LONG_PRESS,
                    triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_UP),
                    actions = listOf(
                        KeyActionSpec(
                            actionType = KeyActionType.OMNI_FEATURE,
                            textOrUrl = "open_control_center",
                            targetAppLabel = "打开控制中心"
                        )
                    ),
                    keyBehavior = defaultBehavior
                )
            ),
            QuickTemplateItem(
                title = "长按 音量- → 开始 / 停止录屏",
                subtitle = "一键录屏并保存到 Movies/OmniQuest，不影响单按调低音量",
                icon = Icons.Rounded.FiberManualRecord,
                rule = KeyMappingRule(
                    name = "切换录屏",
                    sceneId = activeSceneId,
                    triggerType = KeyTriggerType.LONG_PRESS,
                    triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_DOWN),
                    actions = listOf(
                        KeyActionSpec(
                            actionType = KeyActionType.OMNI_FEATURE,
                            textOrUrl = "toggle_screen_record",
                            targetAppLabel = "开始 / 停止录屏"
                        )
                    ),
                    keyBehavior = defaultBehavior
                )
            ),
            QuickTemplateItem(
                title = "双击 音量- → 立即截图",
                subtitle = "快速截取当前画面到 Pictures/OmniQuest",
                icon = Icons.Rounded.PhotoCamera,
                rule = KeyMappingRule(
                    name = "快速截图",
                    sceneId = activeSceneId,
                    triggerType = KeyTriggerType.DOUBLE_PRESS,
                    triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_DOWN),
                    actions = listOf(
                        KeyActionSpec(
                            actionType = KeyActionType.OMNI_FEATURE,
                            textOrUrl = "take_screenshot_omniquest",
                            targetAppLabel = "立即截图"
                        )
                    ),
                    keyBehavior = defaultBehavior
                )
            ),
            QuickTemplateItem(
                title = "双击 音量+ → 切换独立音量面板",
                subtitle = "快速弹出或收起各应用独立音量调节浮窗",
                icon = Icons.Rounded.GraphicEq,
                rule = KeyMappingRule(
                    name = "独立音量面板",
                    sceneId = activeSceneId,
                    triggerType = KeyTriggerType.DOUBLE_PRESS,
                    triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_UP),
                    actions = listOf(
                        KeyActionSpec(
                            actionType = KeyActionType.OMNI_FEATURE,
                            textOrUrl = "toggle_volume_panel",
                            targetAppLabel = "切换独立音量面板"
                        )
                    ),
                    keyBehavior = defaultBehavior
                )
            ),
            QuickTemplateItem(
                title = "组合键 音量+ & 音量- → 切换性能监控 HUD",
                subtitle = "随时显示或隐藏悬浮帧率、温度与电量监控",
                icon = Icons.Rounded.MonitorHeart,
                rule = KeyMappingRule(
                    name = "性能监控 HUD",
                    sceneId = activeSceneId,
                    triggerType = KeyTriggerType.COMBO,
                    triggerKeyCodes = listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN),
                    actions = listOf(
                        KeyActionSpec(
                            actionType = KeyActionType.OMNI_FEATURE,
                            textOrUrl = "toggle_perf_hud",
                            targetAppLabel = "切换性能监控 HUD"
                        )
                    ),
                    keyBehavior = defaultBehavior
                )
            )
        )
    }

    VisionContentList {
        item(key = "tpl_list") {
            VisionGroup("一键套用常用映射（点击可调整按键并保存）") {
                templates.forEachIndexed { idx, tpl ->
                    VisionRow(
                        icon = tpl.icon,
                        iconTint = VisionTokens.Blue,
                        title = tpl.title,
                        subtitle = tpl.subtitle,
                        showDivider = idx < templates.lastIndex,
                        onClick = { onPickTemplate(tpl.rule) },
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QuestSymbolButton(
                                    onClick = { onTestTemplate(tpl.rule) },
                                    size = QuestSymbolButtonSize.Small,
                                    contentDescription = "试运行 ${tpl.title}"
                                ) { tint ->
                                    Icon(Icons.Rounded.PlayArrow, null, tint = tint, modifier = Modifier.size(16.dp))
                                }
                                VisionStatusBadge("使用", VisionTokens.Blue)
                            }
                        }
                    )
                }
            }
        }
    }
}
