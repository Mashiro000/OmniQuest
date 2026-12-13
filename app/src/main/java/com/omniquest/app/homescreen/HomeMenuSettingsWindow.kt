package com.omniquest.app.homescreen

import com.omniquest.core.designsystem.SpatialMenuHost
import com.omniquest.core.designsystem.SpatialDropdownMenu
import com.omniquest.core.designsystem.OmniVisionMenuRow
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.omniquest.app.OmniContainer
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.homescreen.HomeMenuOption.*
import dev.questui.QuestInsetTable
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestScrollIndicator
import dev.questui.QuestSlider
import dev.questui.QuestTableRow
import dev.questui.QuestTheme
import dev.questui.QuestToggle
import dev.questui.configureQuestGlass
import kotlinx.coroutines.launch
import org.json.JSONObject

class HomeMenuSettingsWindow : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            QuestTheme {
                SpatialMenuHost {
                    HomeMenuSettingsContent(
                        rememberHomeLanguage(),
                        rememberHomeAppearance(),
                        rememberHomeMenuSettings(),
                        ::finishAndRemoveTask,
                    )
                }
            }
        }
    }
}

private enum class HomeSettingsCategory(val en: String, val zh: String, val badge: String) {
    ICONS("Icons & Look", "图标与外观", "◎"),
    LAYOUT("Layout & Paging", "布局与翻页", "⊞"),
    ANIMATION("Parallax & Motion", "视差与动画", "✦"),
    BACKUP("Backup & Tools", "备份与工具", "⇄"),
}

@Composable
private fun HomeMenuSettingsContent(
    l: HomeLanguage, appearance: HomeAppearance, settings: HomeMenuSettings, close: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val resetLabel = l("Reset", "默认")
    var category by rememberSaveable { mutableStateOf(HomeSettingsCategory.ICONS) }

    BoxWithConstraints(Modifier.homeSettingsWindow(appearance)) {
        val sidebarWidth = (maxWidth * .28f).coerceIn(190.dp, 260.dp)
        val tableInset = ((maxWidth - sidebarWidth) * .06f).coerceIn(16.dp, 40.dp)

        Row(Modifier.fillMaxSize()) {
            // Left Sidebar matching Panel.SIDEBAR_TABLE
            Column(
                Modifier
                    .width(sidebarWidth)
                    .fillMaxHeight()
                    .background(Color.Black.copy(alpha = .22f))
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        l("Settings", "设置"),
                        Modifier.weight(1f),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HomeSettingsCategory.entries.forEach { item ->
                    HomeSettingsSidebarRow(
                        badge = item.badge,
                        title = l(item.en, item.zh),
                        selected = category == item,
                        onClick = { category = item },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            // Right Table Pane matching Panel.SIDEBAR_TABLE
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.fillMaxWidth().height(84.dp).padding(horizontal = tableInset)) {
                    Text(
                        l(category.en, category.zh),
                        Modifier.align(Alignment.CenterStart),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        onClick = close,
                        modifier = Modifier.align(Alignment.CenterEnd),
                        shape = CircleShape,
                        color = Color.White.copy(alpha = .14f),
                    ) {
                        Box(Modifier.height(40.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                            Text(l("Done", "完成"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                val scroll = rememberScrollState()
                LaunchedEffect(category) { scroll.scrollTo(0) }
                Row(Modifier.weight(1f).fillMaxWidth().padding(start = tableInset, end = 8.dp, bottom = 16.dp)) {
                    Column(
                        Modifier.weight(1f).verticalScroll(scroll).padding(end = (tableInset - 8.dp).coerceAtLeast(8.dp)),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        when (category) {
                            HomeSettingsCategory.ICONS -> {
                                HomeSettingsSection(l("Icon appearance", "图标样式")) {
                                    HomeSettingsSlider(l("Icon size", "图标大小"), ICON_SIZE, settings, resetLabel)
                                    TableRowDivider()
                                    HomeSettingsSlider(l("Label size", "名称字号"), LABEL_SIZE, settings, resetLabel, " sp")
                                    TableRowDivider()
                                    HomeSettingsSlider(l("Icon rounding", "图标圆角"), ICON_ROUNDING, settings, resetLabel)
                                    TableRowDivider()
                                    HomeSettingsSwitch(
                                        l("Use initial letter fallback icon", "缺失图标使用首字图标"),
                                        INITIAL_FALLBACK_ICON, settings, resetLabel,
                                    )
                                }
                                HomeSettingsSection(l("Navigation rail", "左侧导航栏")) {
                                    HomeSettingsSlider(
                                        l("Navigation rail opacity", "左侧导航栏不透明度"),
                                        RAIL_OPACITY, settings, resetLabel,
                                    )
                                }
                            }
                            HomeSettingsCategory.LAYOUT -> {
                                HomeSettingsSection(l("Desktop organization", "桌面整理")) {
                                    HomeIconOrderSetting(l, settings)
                                    TableRowDivider()
                                    HomeSettingsSwitch(l("Lock desktop and folders", "锁定桌面和文件夹"), LOCK_LAYOUT, settings, resetLabel)
                                }
                                HomeSettingsSection(l("Spatial dragging", "空间拖拽")) {
                                    HomeSettingsSwitch(
                                        l("Show drop guides while editing", "编辑时显示圆形落位提示"),
                                        SHOW_DROP_GUIDES, settings, resetLabel,
                                    )
                                    TableRowDivider()
                                    HomeSettingsSlider(l("Drop rebound", "归位回弹强度"), DRAG_REBOUND, settings, resetLabel)
                                    TableRowDivider()
                                    HomeSettingsSlider(l("Folder exit margin", "拖出文件夹的缓冲距离"), FOLDER_DRAG_MARGIN, settings, resetLabel, " dp")
                                }
                                HomeSettingsSection(l("Grid spacing", "网格间距")) {
                                    HomeSettingsSlider(l("Horizontal icon spacing", "图标左右间距"), COLUMN_SPACING, settings, resetLabel)
                                    TableRowDivider()
                                    HomeSettingsSlider(l("Vertical icon spacing", "图标上下间距"), ROW_SPACING, settings, resetLabel)
                                }
                                HomeSettingsSection(l("Paging & apps", "翻页与应用")) {
                                    HomeSettingsSwitch(l("Vertical paging", "上下翻页"), VERTICAL_PAGING, settings, resetLabel)
                                    if (!settings.enabled(VERTICAL_PAGING)) {
                                        TableRowDivider()
                                        HomeSettingsSlider(l("Page overlap", "页间重叠"), PAGE_OVERLAP, settings, resetLabel)
                                    }
                                    TableRowDivider()
                                    HomeSettingsSwitch(
                                        l("Show system apps in other categories", "在其他分类显示系统应用"),
                                        SYSTEM_APPS, settings, resetLabel,
                                    )
                                }
                            }
                            HomeSettingsCategory.ANIMATION -> {
                                HomeSettingsSection(l("Parallax animation", "视差动画")) {
                                    HomeSettingsSwitch(
                                        l("Parallax animation", "视差动画"),
                                        STEREO, settings, resetLabel,
                                    )
                                    if (settings.enabled(STEREO)) {
                                        TableRowDivider()
                                        HomeSettingsSlider(l("Parallax depth", "视差强度"), DISPARITY, settings, resetLabel)
                                    }
                                    TableRowDivider()
                                    HomeSettingsSlider(
                                        l("Radial stagger interval", "中心扩散错峰间隔"),
                                        RING_STAGGER_MS, settings, resetLabel, " ms",
                                    )
                                    TableRowDivider()
                                    HomeSettingsSlider(
                                        l("Category switch delay", "切换交叠间隔"),
                                        SWITCH_OVERLAP_MS, settings, resetLabel, " ms",
                                    )
                                }
                                HomeSettingsSection(l("Blur & transition", "模糊与过渡")) {
                                    HomeSettingsSlider(l("Blur intensity", "模糊强度"), BLUR, settings, resetLabel)
                                    TableRowDivider()
                                    HomeSettingsSlider(l("Travel before fade", "退场前滑动距离"), RETREAT_DELAY, settings, resetLabel)
                                    TableRowDivider()
                                    HomeSettingsSlider(l("Fade travel distance", "淡出过渡距离"), FADE_TRAVEL, settings, resetLabel)
                                }
                            }
                            HomeSettingsCategory.BACKUP -> {
                                HomeSettingsSection(l("Configuration backup", "配置备份与恢复")) {
                                    HomeSettingsActionRow(
                                        label = l("Export settings to clipboard", "导出配置到剪贴板"),
                                        actionLabel = l("Export", "导出"),
                                        actionColor = MaterialTheme.colorScheme.primary,
                                        onClick = {
                                            val json = JSONObject().apply {
                                                HomeMenuOption.entries.forEach { put(it.key, settings[it]) }
                                            }.toString(2)
                                            val clip = context.getSystemService(ClipboardManager::class.java)
                                            clip?.setPrimaryClip(ClipData.newPlainText("QuestHomeSettings", json))
                                            scope.launch {
                                                snackbar.showSnackbar(l("Settings copied to clipboard", "已复制配置到剪贴板"))
                                            }
                                        },
                                    )
                                    TableRowDivider()
                                    HomeSettingsActionRow(
                                        label = l("Import settings from clipboard", "从剪贴板导入配置"),
                                        actionLabel = l("Import", "导入"),
                                        actionColor = MaterialTheme.colorScheme.primary,
                                        onClick = {
                                            val clip = context.getSystemService(ClipboardManager::class.java)
                                            val raw = clip?.primaryClip?.takeIf { it.itemCount > 0 }
                                                ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                            val applied = runCatching {
                                                val obj = JSONObject(raw)
                                                var count = 0
                                                HomeMenuOption.entries.forEach { opt ->
                                                    if (obj.has(opt.key)) {
                                                        settings[opt] = obj.getInt(opt.key)
                                                        settings.save(opt)
                                                        count++
                                                    }
                                                }
                                                count > 0
                                            }.getOrDefault(false)
                                            scope.launch {
                                                snackbar.showSnackbar(
                                                    if (applied) l("Settings restored", "配置已恢复")
                                                    else l("Clipboard does not contain valid settings", "剪贴板中没有有效的配置数据"),
                                                )
                                            }
                                        },
                                    )
                                    TableRowDivider()
                                    HomeSettingsActionRow(
                                        label = l("Restore all defaults", "恢复全部默认设置"),
                                        actionLabel = l("Reset all", "全部重置"),
                                        actionColor = MaterialTheme.colorScheme.error,
                                        onClick = {
                                            HomeMenuOption.entries.forEach { opt ->
                                                settings[opt] = opt.default
                                                settings.save(opt)
                                            }
                                            scope.launch {
                                                snackbar.showSnackbar(l("All settings restored to default", "已恢复全部默认设置"))
                                            }
                                        },
                                    )
                                }
                                HomeSettingsSection(l("Developer tools", "调试工具")) {
                                    HomeSettingsSwitch(
                                        l("Show bottom quick tuning", "显示底部快捷调试"),
                                        QUICK_TUNING, settings, resetLabel,
                                    )
                                }
                            }
                        }
                    }
                    QuestScrollIndicator(scroll, l("Settings scroll", "设置滚动条"))
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }
}

@Composable
private fun HomeSettingsSidebarRow(
    badge: String,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val pressed by interactions.collectIsPressedAsState()
    val fill by animateColorAsState(
        when {
            selected -> Color.White.copy(alpha = .15f)
            pressed -> Color.White.copy(alpha = .18f)
            hovered -> Color.White.copy(alpha = .08f)
            else -> Color.Transparent
        },
        label = "SettingsSidebarRowFill",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(CircleShape)
            .background(fill)
            .selectable(
                selected = selected,
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            badge,
            color = if (selected) Color.White else Color(0xB3FFFFFF),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            title,
            Modifier.weight(1f),
            color = if (selected) Color.White else Color(0xD9FFFFFF),
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TableRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = Color.White.copy(alpha = .08f),
    )
}

@Composable
private fun HomeSettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            Modifier.padding(horizontal = 12.dp),
            style = MaterialTheme.typography.labelLarge,
            color = Color(0xA6FFFFFF),
        )
        QuestInsetTable(content = content)
    }
}

@Composable
private fun HomeSettingsActionRow(
    label: String,
    actionLabel: String,
    actionColor: Color,
    onClick: () -> Unit,
) {
    QuestTableRow(
        label = label,
        onClick = onClick,
        trailing = {
            Text(
                actionLabel,
                color = actionColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        },
    )
}

@Composable
private fun HomeIconOrderSetting(l: HomeLanguage, settings: HomeMenuSettings) {
    var expanded by remember { mutableStateOf(false) }
    val selected = HomeIconOrder.entries[settings[ICON_ORDER]]
    val context = LocalContext.current
    val permissions = remember(context) { OmniContainer.get(context).capabilityService }
    var usageAccess by remember(permissions) { mutableStateOf(permissions.hasUsageStatsPermission()) }
    LifecycleResumeEffect(permissions) {
        usageAccess = permissions.hasUsageStatsPermission()
        onPauseOrDispose {}
    }

    QuestTableRow(
        label = l("Icon order", "图标排序"),
        onClick = { expanded = true },
        trailing = {
            Box {
                Text(
                    l(selected.en, selected.zh),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                SpatialDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    HomeIconOrder.entries.forEach { order ->
                        OmniVisionMenuRow(
                            label = l(order.en, order.zh),
                            checkmarkSlot = true,
                            checked = order == selected,
                            onClick = {
                                settings[ICON_ORDER] = order.ordinal
                                settings.save(ICON_ORDER)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
    )
    if (selected == HomeIconOrder.USAGE) {
        TableRowDivider()
        if (usageAccess) {
            QuestTableRow(l("Foreground use in the last $HomeUsageWindowDays days", "按最近 ${HomeUsageWindowDays} 天的前台使用时长排序"))
        } else {
            HomeSettingsActionRow(
                l("Usage access required", "需要使用情况访问权限"),
                l("Grant access", "前往授权"),
                Color.White
            ) { permissions.openPermissionIntent("usage_stats") }
        }
    }
}

@Composable
private fun HomeSettingsSwitch(label: String, option: HomeMenuOption, settings: HomeMenuSettings, resetLabel: String) {
    QuestTableRow(label, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuestToggle(
                checked = settings.enabled(option),
                onCheckedChange = {
                    settings[option] = if (it) 1 else 0
                    settings.save(option)
                },
                modifier = Modifier.semantics { contentDescription = label },
            )
            HomeSettingsReset(label, option, settings, resetLabel)
        }
    })
}

@Composable
private fun HomeSettingsSlider(
    label: String, option: HomeMenuOption, settings: HomeMenuSettings, resetLabel: String, suffix: String = "%",
) {
    Column {
        QuestTableRow(label, trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${settings[option]}$suffix", style = MaterialTheme.typography.bodyMedium)
                HomeSettingsReset(label, option, settings, resetLabel)
            }
        })
        QuestSlider(
            value = settings[option].toFloat(), onValueChange = { settings[option] = it.toInt() },
            valueRange = option.range.first.toFloat()..option.range.last.toFloat(),
            onValueChangeFinished = { settings.save(option) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .semantics { contentDescription = label },
        )
    }
}

@Composable
private fun HomeSettingsReset(label: String, option: HomeMenuOption, settings: HomeMenuSettings, resetLabel: String) {
    QuestPromptAction(
        resetLabel, QuestPromptRole.SECONDARY,
        onClick = {
            settings[option] = option.default
            settings.save(option)
        },
        modifier = Modifier.width(68.dp).semantics { contentDescription = "$label · $resetLabel" },
        enabled = settings[option] != option.default,
    )
}
