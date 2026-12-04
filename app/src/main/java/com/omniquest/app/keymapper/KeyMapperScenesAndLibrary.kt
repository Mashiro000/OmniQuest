package com.omniquest.app.keymapper

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.omniquest.app.ui.category.CategoryList
import com.omniquest.app.ui.category.InfoRow
import com.omniquest.app.ui.category.SectionCard
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialTextField
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.model.InstalledAppInfo
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 2. 场景（2.1 场景列表 / 2.2 场景详情 / 2.3 自动切换）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyMapperScenesTab(
    config: KeyMapperConfig,
    installedApps: List<InstalledAppInfo>,
    controller: KeyMapperController,
    onRequestDeleteScene: (KeyScene) -> Unit,
    onNotice: (String) -> Unit
) {
    val tokens = LocalSpatialTokens.current
    var subTab by remember { mutableIntStateOf(0) } // 0=场景列表, 1=自动切换
    var editingScene by remember { mutableStateOf<KeyScene?>(null) }

    val editTarget = editingScene
    if (editTarget != null) {
        SceneDetailEditor(
            initial = editTarget,
            config = config,
            installedApps = installedApps,
            onCancel = { editingScene = null },
            onSave = { saved ->
                controller.upsertScene(saved)
                onNotice("已保存场景「${saved.name}」")
                editingScene = null
            }
        )
        return
    }

    CategoryList {
        item {
            SectionCard(
                title = "场景管理",
                subtitle = "按游戏、阅读、外接键盘等使用场景快速切换规则集，支持自动条件触发与全局合并策略",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (config.manualSceneOverride) {
                            SpatialActionButton(
                                text = "恢复自动切换",
                                accent = tokens.accentAmber,
                                compact = true,
                                onClick = {
                                    controller.clearManualSceneOverride()
                                    onNotice("已恢复自动场景切换")
                                }
                            )
                        }
                        SpatialActionButton(
                            text = "新建场景",
                            icon = Icons.Rounded.Add,
                            accent = tokens.accentBlue,
                            onClick = { editingScene = KeyScene(name = "自定义场景") }
                        )
                    }
                }
            ) {
                InfoRow(label = "当前生效场景", value = config.scenes.firstOrNull { it.id == config.activeSceneId }?.name ?: "全局", valueColor = tokens.accentGreen)
                InfoRow(label = "上次切换原因", value = config.lastSceneSwitchReason)
                Spacer(Modifier.height(8.dp))
                SpatialSegmentedPill(
                    options = listOf("场景列表 (${config.scenes.size})", "自动切换与优先级"),
                    selectedIndex = subTab,
                    onSelect = { subTab = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (subTab == 0) {
            items(config.scenes, key = { it.id }) { scene ->
                val isActive = scene.id == config.activeSceneId
                val ruleCount = config.rules.count { it.sceneId == scene.id }
                SectionCard(
                    title = scene.name,
                    subtitle = scene.description.ifBlank { "合并策略：${scene.mergeMode.label}" },
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (isActive) StatusChip(label = "当前生效", color = tokens.accentGreen)
                            StatusChip(label = "$ruleCount 条规则", color = tokens.accentBlue)
                            StatusChip(label = "P${scene.priority}", color = tokens.textSecondary)
                        }
                    }
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isActive) {
                            SpatialActionButton(
                                text = "手动切换",
                                accent = tokens.accentGreen,
                                compact = true,
                                onClick = {
                                    controller.switchSceneManually(scene.id, temporary = false)
                                    onNotice("已切换至「${scene.name}」")
                                }
                            )
                            SpatialActionButton(
                                text = "临时启用",
                                compact = true,
                                onClick = {
                                    controller.switchSceneManually(scene.id, temporary = true)
                                    onNotice("已临时启用「${scene.name}」")
                                }
                            )
                        }
                        SpatialActionButton(
                            text = "配置详情",
                            icon = Icons.Rounded.Edit,
                            compact = true,
                            onClick = { editingScene = scene }
                        )
                        SpatialActionButton(
                            text = "复制",
                            icon = Icons.Rounded.ContentCopy,
                            compact = true,
                            onClick = {
                                controller.upsertScene(scene.copy(id = UUID.randomUUID().toString(), name = "${scene.name} (副本)", isBuiltIn = false))
                                onNotice("已复制场景「${scene.name}」")
                            }
                        )
                        if (!scene.isBuiltIn) {
                            SpatialActionButton(
                                text = "删除",
                                icon = Icons.Rounded.Delete,
                                accent = tokens.accentRed,
                                compact = true,
                                onClick = { onRequestDeleteScene(scene) }
                            )
                        }
                    }
                }
            }
        } else {
            item {
                SectionCard(
                    title = "自动切换优先级队列",
                    subtitle = "当多个场景条件同时满足时，按优先级从高到低命中；离开条件后自动恢复全局场景"
                ) {
                    val autoScenes = config.scenes.filter { it.id != KeyMappingRule.SCENE_GLOBAL_ID }.sortedByDescending { it.priority }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        autoScenes.forEach { sc ->
                            val conds = buildList {
                                if (sc.autoForegroundPackages.isNotEmpty()) add("前台 App (${sc.autoForegroundPackages.size})")
                                if (sc.autoDeviceIds.isNotEmpty()) add("外设连接 (${sc.autoDeviceIds.size})")
                                if (sc.autoTimeEnabled) add("时间 ${sc.autoStartHour}:00-${sc.autoEndHour}:00")
                            }.ifEmpty { listOf("未配置自动触发条件（仅手动切换）") }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(SmoothRoundedCornerShape(12.dp))
                                    .background(tokens.cardElevated)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("${sc.name}  (P${sc.priority})", style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                                    Text(conds.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                                }
                                SpatialActionButton(text = "配置条件", compact = true, onClick = { editingScene = sc })
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneDetailEditor(
    initial: KeyScene,
    config: KeyMapperConfig,
    installedApps: List<InstalledAppInfo>,
    onCancel: () -> Unit,
    onSave: (KeyScene) -> Unit
) {
    val tokens = LocalSpatialTokens.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var desc by remember(initial.id) { mutableStateOf(initial.description) }
    var mergeMode by remember(initial.id) { mutableStateOf(initial.mergeMode) }
    var priority by remember(initial.id) { mutableIntStateOf(initial.priority) }
    var autoApps by remember(initial.id) { mutableStateOf(initial.autoForegroundPackages) }
    var autoDevices by remember(initial.id) { mutableStateOf(initial.autoDeviceIds) }
    var autoTime by remember(initial.id) { mutableStateOf(initial.autoTimeEnabled) }
    var startHour by remember(initial.id) { mutableIntStateOf(initial.autoStartHour) }
    var endHour by remember(initial.id) { mutableIntStateOf(initial.autoEndHour) }
    var appSearch by remember { mutableStateOf("") }

    CategoryList {
        item {
            SectionCard(
                title = "场景详情：${initial.name}",
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton(text = "取消", compact = true, onClick = onCancel)
                        SpatialActionButton(
                            text = "保存场景",
                            icon = Icons.Rounded.Check,
                            accent = tokens.accentGreen,
                            enabled = name.isNotBlank(),
                            onClick = {
                                onSave(
                                    initial.copy(
                                        name = name.trim(),
                                        description = desc.trim(),
                                        mergeMode = mergeMode,
                                        priority = priority,
                                        autoForegroundPackages = autoApps,
                                        autoDeviceIds = autoDevices,
                                        autoTimeEnabled = autoTime,
                                        autoStartHour = startHour,
                                        autoEndHour = endHour
                                    )
                                )
                            }
                        )
                    }
                }
            ) {
                SpatialTextField(value = name, onValueChange = { name = it }, placeholder = "场景名称", modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                SpatialTextField(value = desc, onValueChange = { desc = it }, placeholder = "场景描述", modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                Text("与全局规则的合并方式", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                Spacer(Modifier.height(6.dp))
                SpatialSegmentedPill(
                    options = SceneMergeMode.entries.map { it.label },
                    selectedIndex = SceneMergeMode.entries.indexOf(mergeMode),
                    onSelect = { mergeMode = SceneMergeMode.entries[it] },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(mergeMode.description, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                SpatialSliderRow(
                    title = "自动切换优先级",
                    valueLabel = "P$priority",
                    value = priority.toFloat(),
                    valueRange = 0f..100f,
                    steps = 19,
                    onValueChange = { priority = (it / 5f).roundToInt() * 5 }
                )
            }
        }

        item {
            SectionCard(title = "进入与退出自动条件", subtitle = "满足以下任一条件自动进入该场景，离开后自动恢复") {
                if (config.devices.isNotEmpty()) {
                    Text("外设连接触发", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        config.devices.forEach { dev ->
                            val sel = dev.id in autoDevices
                            KmSelectablePill(
                                label = dev.displayName(),
                                selected = sel,
                                accent = tokens.accentPurple,
                                onClick = { autoDevices = if (sel) autoDevices - dev.id else autoDevices + dev.id }
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                Text("前台应用触发", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                Spacer(Modifier.height(6.dp))
                SpatialTextField(value = appSearch, onValueChange = { appSearch = it }, placeholder = "搜索应用包名或名称", modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                val filtered = remember(installedApps, appSearch) {
                    val q = appSearch.trim()
                    installedApps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }.take(8)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filtered.forEach { app ->
                        val sel = app.packageName in autoApps
                        KmSelectablePill(
                            label = app.label,
                            selected = sel,
                            accent = tokens.accentBlue,
                            onClick = { autoApps = if (sel) autoApps - app.packageName else autoApps + app.packageName }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                SpatialToggleRow(
                    title = "按时间段自动激活",
                    subtitle = if (autoTime) "$startHour:00 - $endHour:00" else "关闭",
                    checked = autoTime,
                    onCheckedChange = { autoTime = it }
                )
                if (autoTime) {
                    SpatialSliderRow(title = "开始小时", valueLabel = "$startHour:00", value = startHour.toFloat(), valueRange = 0f..23f, steps = 22, onValueChange = { startHour = it.roundToInt() })
                    SpatialSliderRow(title = "结束小时", valueLabel = "$endHour:00", value = endHour.toFloat(), valueRange = 0f..23f, steps = 22, onValueChange = { endHour = it.roundToInt() })
                }
            }
        }
    }
}

/**
 * 3. 动作库（3.1 我的动作 / 3.2 宏编辑器 / 3.3 动作菜单 / 3.4 模板）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeyMapperLibraryTab(
    config: KeyMapperConfig,
    controller: KeyMapperController,
    onApplyTemplateToEditor: (KeyMappingRule) -> Unit,
    onRequestDeleteMacro: (KeyMacro) -> Unit,
    onRequestDeleteMenu: (KeyActionMenu) -> Unit,
    onNotice: (String) -> Unit
) {
    val tokens = LocalSpatialTokens.current
    var subTab by remember { mutableIntStateOf(0) } // 0=我的动作, 1=宏编辑器, 2=动作菜单, 3=模板
    val macroProgress by controller.macroRunProgress.collectAsState()

    var newActionName by remember { mutableStateOf("") }
    var newActionType by remember { mutableStateOf(KeyActionType.TAKE_SCREENSHOT) }
    var editingMacro by remember { mutableStateOf<KeyMacro?>(null) }
    var editingMenu by remember { mutableStateOf<KeyActionMenu?>(null) }

    CategoryList {
        item {
            SectionCard(
                title = "动作库",
                subtitle = "管理可复用的常用动作、多步骤宏、一键呼出动作菜单与现成模板"
            ) {
                SpatialSegmentedPill(
                    options = listOf(
                        "我的动作 (${config.savedActions.size})",
                        "宏 (${config.macros.size})",
                        "动作菜单 (${config.actionMenus.size})",
                        "模板 (${KeyCodeCatalog.builtInTemplates().size})"
                    ),
                    selectedIndex = subTab,
                    onSelect = { subTab = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        when (subTab) {
            0 -> {
                // 3.1 我的动作
                item {
                    SectionCard(title = "快速新建可复用动作", subtitle = "保存后可在任意规则或宏中直接引用") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpatialTextField(value = newActionName, onValueChange = { newActionName = it }, placeholder = "动作名称（如 快捷截图）", modifier = Modifier.weight(1f))
                            SpatialActionButton(
                                text = "保存动作",
                                icon = Icons.Rounded.Add,
                                accent = tokens.accentBlue,
                                onClick = {
                                    val label = newActionName.trim().ifBlank { newActionType.label }
                                    controller.upsertSavedAction(SavedActionItem(name = label, action = KeyActionSpec(actionType = newActionType)))
                                    newActionName = ""
                                    onNotice("已保存到我的动作：$label")
                                }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                KeyActionType.TAKE_SCREENSHOT,
                                KeyActionType.VOLUME_MUTE_TOGGLE,
                                KeyActionType.MEDIA_PLAY_PAUSE,
                                KeyActionType.GLOBAL_BACK,
                                KeyActionType.GLOBAL_HOME,
                                KeyActionType.TOGGLE_HUD,
                                KeyActionType.PASTE_CLIPBOARD
                            ).forEach { act ->
                                KmSelectablePill(label = act.label, selected = newActionType == act, accent = tokens.accentGreen, onClick = { newActionType = act })
                            }
                        }
                    }
                }
                items(config.savedActions, key = { it.id }) { item ->
                    SectionCard(
                        title = item.name,
                        subtitle = item.action.summary(),
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CapabilityBadge(controller.inspectActionCapability(item.action.actionType))
                                SpatialActionButton(
                                    text = if (item.favorite) "已收藏" else "收藏",
                                    icon = Icons.Rounded.Star,
                                    accent = if (item.favorite) tokens.accentAmber else null,
                                    compact = true,
                                    onClick = { controller.upsertSavedAction(item.copy(favorite = !item.favorite)) }
                                )
                                SpatialActionButton(
                                    text = "试运行",
                                    icon = Icons.Rounded.PlayArrow,
                                    accent = tokens.accentBlue,
                                    compact = true,
                                    onClick = {
                                        controller.testRunActionSpec(item.action)
                                        onNotice("已试运行「${item.name}」")
                                    }
                                )
                                SpatialActionButton(
                                    text = "删除",
                                    icon = Icons.Rounded.Delete,
                                    accent = tokens.accentRed,
                                    compact = true,
                                    onClick = { controller.deleteSavedAction(item.id) }
                                )
                            }
                        }
                    ) {}
                }
            }

            1 -> {
                // 3.2 宏编辑器
                item {
                    SectionCard(
                        title = "宏列表与步骤编排",
                        subtitle = "按顺序组合多个动作、延时与重复次数，支持试运行逐步查看结果与中途取消",
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialActionButton(
                                    text = "取消试运行",
                                    icon = Icons.Rounded.Stop,
                                    compact = true,
                                    onClick = { controller.cancelMacroRun() }
                                )
                                SpatialActionButton(
                                    text = "新建宏",
                                    icon = Icons.Rounded.Add,
                                    accent = tokens.accentBlue,
                                    onClick = {
                                        editingMacro = KeyMacro(
                                            name = "新宏",
                                            steps = listOf(
                                                MacroStep(action = KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)),
                                                MacroStep(action = KeyActionSpec(actionType = KeyActionType.DELAY, delayMs = 300L))
                                            )
                                        )
                                    }
                                )
                            }
                        }
                    ) {
                        if (macroProgress.isNotEmpty()) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(SmoothRoundedCornerShape(12.dp))
                                    .background(tokens.cardElevated)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("最近试运行进度", style = MaterialTheme.typography.labelLarge, color = tokens.accentBlue)
                                macroProgress.takeLast(6).forEach { line ->
                                    Text("• $line", style = MaterialTheme.typography.bodySmall, color = tokens.textPrimary)
                                }
                            }
                        }
                    }
                }

                val em = editingMacro
                if (em != null) {
                    item {
                        SectionCard(
                            title = "正在编辑宏：${em.name}",
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SpatialActionButton(text = "取消", compact = true, onClick = { editingMacro = null })
                                    SpatialActionButton(
                                        text = "保存宏",
                                        icon = Icons.Rounded.Check,
                                        accent = tokens.accentGreen,
                                        onClick = {
                                            controller.upsertMacro(em)
                                            onNotice("已保存宏「${em.name}」")
                                            editingMacro = null
                                        }
                                    )
                                }
                            }
                        ) {
                            SpatialTextField(value = em.name, onValueChange = { editingMacro = em.copy(name = it) }, placeholder = "宏名称", modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                em.steps.forEachIndexed { idx, step ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(SmoothRoundedCornerShape(10.dp))
                                            .background(tokens.cardElevated)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("${idx + 1}. ${step.action.summary()} (×${step.repeatCount})", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            if (idx > 0) {
                                                SpatialActionButton(text = "上", icon = Icons.Rounded.ArrowUpward, compact = true, onClick = {
                                                    val list = em.steps.toMutableList()
                                                    val tmp = list[idx - 1]; list[idx - 1] = list[idx]; list[idx] = tmp
                                                    editingMacro = em.copy(steps = list)
                                                })
                                            }
                                            if (idx < em.steps.lastIndex) {
                                                SpatialActionButton(text = "下", icon = Icons.Rounded.ArrowDownward, compact = true, onClick = {
                                                    val list = em.steps.toMutableList()
                                                    val tmp = list[idx + 1]; list[idx + 1] = list[idx]; list[idx] = tmp
                                                    editingMacro = em.copy(steps = list)
                                                })
                                            }
                                            SpatialActionButton(text = "删", compact = true, accent = tokens.accentRed, onClick = {
                                                editingMacro = em.copy(steps = em.steps.filterIndexed { i, _ -> i != idx })
                                            })
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "加延时 300ms" to KeyActionSpec(actionType = KeyActionType.DELAY, delayMs = 300L),
                                    "加截图" to KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT),
                                    "加返回" to KeyActionSpec(actionType = KeyActionType.GLOBAL_BACK),
                                    "加主页" to KeyActionSpec(actionType = KeyActionType.GLOBAL_HOME),
                                    "加静音" to KeyActionSpec(actionType = KeyActionType.VOLUME_MUTE_TOGGLE),
                                    "加播放暂停" to KeyActionSpec(actionType = KeyActionType.MEDIA_PLAY_PAUSE)
                                ).forEach { (label, spec) ->
                                    SpatialActionButton(text = label, compact = true, onClick = {
                                        editingMacro = em.copy(steps = em.steps + MacroStep(action = spec))
                                    })
                                }
                            }
                        }
                    }
                }

                items(config.macros, key = { it.id }) { macro ->
                    val refCount = controller.findRulesUsingMacro(macro.id).size
                    SectionCard(
                        title = macro.name,
                        subtitle = "${macro.steps.size} 个步骤 · 被 $refCount 条规则引用",
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SpatialActionButton(text = "试运行", icon = Icons.Rounded.PlayArrow, accent = tokens.accentGreen, compact = true, onClick = { controller.testRunMacro(macro) })
                                SpatialActionButton(text = "编辑", icon = Icons.Rounded.Edit, compact = true, onClick = { editingMacro = macro })
                                SpatialActionButton(text = "删除", icon = Icons.Rounded.Delete, accent = tokens.accentRed, compact = true, onClick = { onRequestDeleteMacro(macro) })
                            }
                        }
                    ) {
                        Text(
                            macro.steps.joinToString(" → ") { it.action.summary() },
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                }
            }

            2 -> {
                // 3.3 动作菜单
                item {
                    SectionCard(
                        title = "动作菜单",
                        subtitle = "单键呼出悬浮动作菜单，再点选执行（如长按音量- 呼出截图 / 静音 / 性能 HUD）",
                        trailing = {
                            SpatialActionButton(
                                text = "新建菜单",
                                icon = Icons.Rounded.Add,
                                accent = tokens.accentBlue,
                                onClick = {
                                    editingMenu = KeyActionMenu(
                                        name = "自定义菜单",
                                        items = listOf(
                                            ActionMenuItem(label = "系统截图", action = KeyActionSpec(actionType = KeyActionType.TAKE_SCREENSHOT)),
                                            ActionMenuItem(label = "静音切换", action = KeyActionSpec(actionType = KeyActionType.VOLUME_MUTE_TOGGLE))
                                        )
                                    )
                                }
                            )
                        }
                    ) {}
                }

                val menuEd = editingMenu
                if (menuEd != null) {
                    item {
                        SectionCard(
                            title = "编辑动作菜单：${menuEd.name}",
                            trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SpatialActionButton(text = "取消", compact = true, onClick = { editingMenu = null })
                                    SpatialActionButton(
                                        text = "保存菜单",
                                        icon = Icons.Rounded.Check,
                                        accent = tokens.accentGreen,
                                        onClick = {
                                            controller.upsertActionMenu(menuEd)
                                            onNotice("已保存动作菜单「${menuEd.name}」")
                                            editingMenu = null
                                        }
                                    )
                                }
                            }
                        ) {
                            SpatialTextField(value = menuEd.name, onValueChange = { editingMenu = menuEd.copy(name = it) }, placeholder = "菜单名称", modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            SpatialSegmentedPill(
                                options = ActionMenuPosition.entries.map { it.label },
                                selectedIndex = ActionMenuPosition.entries.indexOf(menuEd.position),
                                onSelect = { editingMenu = menuEd.copy(position = ActionMenuPosition.entries[it]) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            SpatialToggleRow(
                                title = "点选动作后自动关闭菜单",
                                checked = menuEd.dismissOnSelect,
                                onCheckedChange = { editingMenu = menuEd.copy(dismissOnSelect = it) }
                            )
                            Spacer(Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    KeyActionType.TAKE_SCREENSHOT,
                                    KeyActionType.VOLUME_MUTE_TOGGLE,
                                    KeyActionType.MEDIA_PLAY_PAUSE,
                                    KeyActionType.TOGGLE_HUD,
                                    KeyActionType.GLOBAL_HOME,
                                    KeyActionType.GLOBAL_BACK
                                ).forEach { act ->
                                    SpatialActionButton(text = "+ ${act.label}", compact = true, onClick = {
                                        editingMenu = menuEd.copy(items = menuEd.items + ActionMenuItem(label = act.label, action = KeyActionSpec(actionType = act)))
                                    })
                                }
                            }
                        }
                    }
                }

                items(config.actionMenus, key = { it.id }) { menu ->
                    val refCount = controller.findRulesUsingMenu(menu.id).size
                    SectionCard(
                        title = menu.name,
                        subtitle = "${menu.items.size} 个菜单项 · 显示位置：${menu.position.label} · 被 $refCount 条规则引用",
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SpatialActionButton(
                                    text = "预览呼出",
                                    icon = Icons.Rounded.PlayArrow,
                                    accent = tokens.accentBlue,
                                    compact = true,
                                    onClick = { controller.testRunActionSpec(KeyActionSpec(actionType = KeyActionType.OPEN_ACTION_MENU, menuId = menu.id)) }
                                )
                                SpatialActionButton(text = "编辑", icon = Icons.Rounded.Edit, compact = true, onClick = { editingMenu = menu })
                                SpatialActionButton(text = "删除", icon = Icons.Rounded.Delete, accent = tokens.accentRed, compact = true, onClick = { onRequestDeleteMenu(menu) })
                            }
                        }
                    ) {
                        Text(menu.items.joinToString(" / ") { it.label }, style = MaterialTheme.typography.bodySmall, color = tokens.textSecondary)
                    }
                }
            }

            3 -> {
                // 3.4 模板
                items(KeyCodeCatalog.builtInTemplates(), key = { it.id }) { tpl ->
                    SectionCard(
                        title = tpl.title,
                        subtitle = tpl.description,
                        trailing = {
                            SpatialActionButton(
                                text = "应用并编辑",
                                icon = Icons.Rounded.Add,
                                accent = tokens.accentGreen,
                                onClick = {
                                    onApplyTemplateToEditor(tpl.rule.copy(id = UUID.randomUUID().toString()))
                                }
                            )
                        }
                    ) {
                        InfoRow(label = "触发方式", value = "${tpl.rule.triggerType.label} · ${KeyCodeCatalog.formatTriggerKeys(tpl.rule.triggerKeyCodes)}")
                        InfoRow(label = "所需权限", value = tpl.requiredPermission)
                        InfoRow(label = "可自定义参数", value = tpl.paramsToCustomize)
                    }
                }
            }
        }
    }
}
