package com.omniquest.app.ime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.omniquest.app.ui.OpenSourceLicensesWindow
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialCategorySidebar
import com.omniquest.core.designsystem.SpatialDims
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSettingRow
import com.omniquest.core.designsystem.SpatialSettingsGroup
import com.omniquest.core.designsystem.SpatialSidebarItem
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.XrSwitch
import dev.questui.QuestImePrefs
import dev.questui.QuestInputMethodService
import dev.questui.QuestKeySoundKind
import dev.questui.QuestKeySoundPlayer
import dev.questui.QuestKeySoundStyle
import dev.questui.QuestTextField

private val keyboardToolCategories = listOf(
    SpatialSidebarItem("overview", "概览与启用", Icons.Rounded.Keyboard),
    SpatialSidebarItem("sound", "声音与反馈", Icons.AutoMirrored.Rounded.VolumeUp),
    SpatialSidebarItem("input", "键盘与输入", Icons.Rounded.Translate),
    SpatialSidebarItem("about", "高级与关于", Icons.Rounded.Info),
)

private data class ImeSchemaOption(
    val modeName: String,
    val schema: String?,
    val label: String,
    val group: String,
)

private val knownSchemaOptions = listOf(
    ImeSchemaOption("ICE_PINYIN", "quest_pinyin", "全拼", "常用"),
    ImeSchemaOption("ENGLISH", null, "英文", "常用"),
    ImeSchemaOption("LUNA_PINYIN", "luna_pinyin", "朙月拼音", "常用"),
    ImeSchemaOption("TERRA_PINYIN", "terra_pinyin_12345", "地球拼音", "常用"),
    ImeSchemaOption("BOPOMOFO", "bopomofo", "注音 · 大千式", "常用"),
    ImeSchemaOption("DOUBLE_PINYIN", "double_pinyin", "双拼 · 自然码", "双拼"),
    ImeSchemaOption("DOUBLE_FLYPY", "double_pinyin_flypy", "双拼 · 小鹤", "双拼"),
    ImeSchemaOption("DOUBLE_ABC", "double_pinyin_abc", "双拼 · 智能 ABC", "双拼"),
    ImeSchemaOption("DOUBLE_MSPY", "double_pinyin_mspy", "双拼 · 微软", "双拼"),
    ImeSchemaOption("DOUBLE_PYJJ", "double_pinyin_pyjj", "双拼 · 拼音加加", "双拼"),
    ImeSchemaOption("DOUBLE_ST", "double_pinyin_st", "双拼 · 搜狗", "双拼"),
    ImeSchemaOption("WUBI", "wubi86", "五笔 86", "形码"),
    ImeSchemaOption("CANGJIE", "cangjie5", "仓颉五代", "形码"),
    ImeSchemaOption("QUICK", "quick5", "速成五代", "形码"),
    ImeSchemaOption("STROKE", "stroke", "笔画", "形码"),
)

internal data class ImeSystemStatus(
    val enabled: Boolean,
    val selected: Boolean,
    val currentDefaultName: String,
)

internal fun readImeSystemStatus(context: Context): ImeSystemStatus {
    val myComponent = ComponentName(context, OmniQuestInputMethodService::class.java)
    val myId = myComponent.flattenToShortString()
    val myFullId = myComponent.flattenToString()
    val imm = context.getSystemService(InputMethodManager::class.java)
    val enabled = runCatching {
        imm?.enabledInputMethodList.orEmpty().any {
            it.packageName == context.packageName &&
                it.serviceName == OmniQuestInputMethodService::class.java.name
        }
    }.getOrDefault(false)
    val defaultId = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
    }.getOrNull().orEmpty()
    val selected = defaultId == myId || defaultId == myFullId ||
        (defaultId.startsWith("${context.packageName}/") && defaultId.endsWith("OmniQuestInputMethodService"))
    val currentDefaultName = runCatching {
        val matched = imm?.inputMethodList.orEmpty().firstOrNull {
            it.id == defaultId || it.component.flattenToShortString() == defaultId || it.component.flattenToString() == defaultId
        }
        matched?.loadLabel(context.packageManager)?.toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: defaultId.substringAfterLast('/').ifBlank { "未知" }
    return ImeSystemStatus(enabled = enabled, selected = selected, currentDefaultName = currentDefaultName)
}

@Composable
fun OmniQuestKeyboardToolScreen() {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember(context) { QuestImePrefs.prefs(context) }

    var category by rememberSaveable { mutableStateOf("overview") }
    var imeStatus by remember { mutableStateOf(readImeSystemStatus(context)) }
    var engineReady by remember { mutableStateOf<Boolean?>(null) }

    var inputMode by remember { mutableStateOf(prefs.getString(QuestImePrefs.KEY_INPUT_MODE, "ICE_PINYIN") ?: "ICE_PINYIN") }
    var traditional by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_TRADITIONAL, false)) }
    var cnPunctuation by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_CN_PUNCTUATION, QuestImePrefs.DEFAULT_CN_PUNCTUATION)) }
    var spaceCommitFirst by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_SPACE_COMMIT_FIRST, QuestImePrefs.DEFAULT_SPACE_COMMIT_FIRST)) }
    var enterCommitsRaw by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_ENTER_COMMITS_RAW, QuestImePrefs.DEFAULT_ENTER_COMMITS_RAW)) }
    var candidateBatchSize by remember { mutableIntStateOf(prefs.getInt(QuestImePrefs.KEY_CANDIDATE_BATCH_SIZE, QuestImePrefs.DEFAULT_CANDIDATE_BATCH_SIZE)) }
    var quickNumberRow by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_QUICK_NUMBER_ROW, QuestImePrefs.DEFAULT_QUICK_NUMBER_ROW)) }
    var autoResetShift by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_AUTO_RESET_SHIFT, QuestImePrefs.DEFAULT_AUTO_RESET_SHIFT)) }
    var emailSuggestions by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_EMAIL_SUGGESTIONS, QuestImePrefs.DEFAULT_EMAIL_SUGGESTIONS)) }
    var clipboardHistory by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_CLIPBOARD_HISTORY, QuestImePrefs.DEFAULT_CLIPBOARD_HISTORY)) }
    var letterLayout by remember { mutableStateOf(prefs.getString(QuestImePrefs.KEY_LETTER_LAYOUT, QuestImePrefs.DEFAULT_LETTER_LAYOUT) ?: QuestImePrefs.DEFAULT_LETTER_LAYOUT) }
    var hoverHaptics by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_HOVER_HAPTICS, QuestImePrefs.DEFAULT_HOVER_HAPTICS)) }
    var hardwareCandidateOnly by remember {
        mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_HARDWARE_CANDIDATE_ONLY, QuestImePrefs.DEFAULT_HARDWARE_CANDIDATE_ONLY))
    }
    var soundEnabled by remember { mutableStateOf(prefs.getBoolean(QuestImePrefs.KEY_SOUND_ENABLED, QuestImePrefs.DEFAULT_SOUND_ENABLED)) }
    var soundVolume by remember { mutableFloatStateOf(prefs.getFloat(QuestImePrefs.KEY_SOUND_VOLUME, QuestImePrefs.DEFAULT_SOUND_VOLUME)) }
    var soundStyleId by remember { mutableStateOf(prefs.getString(QuestImePrefs.KEY_SOUND_STYLE, QuestImePrefs.DEFAULT_SOUND_STYLE) ?: QuestImePrefs.DEFAULT_SOUND_STYLE) }

    fun reloadPrefs() {
        inputMode = prefs.getString(QuestImePrefs.KEY_INPUT_MODE, "ICE_PINYIN") ?: "ICE_PINYIN"
        traditional = prefs.getBoolean(QuestImePrefs.KEY_TRADITIONAL, false)
        cnPunctuation = prefs.getBoolean(QuestImePrefs.KEY_CN_PUNCTUATION, QuestImePrefs.DEFAULT_CN_PUNCTUATION)
        spaceCommitFirst = prefs.getBoolean(QuestImePrefs.KEY_SPACE_COMMIT_FIRST, QuestImePrefs.DEFAULT_SPACE_COMMIT_FIRST)
        enterCommitsRaw = prefs.getBoolean(QuestImePrefs.KEY_ENTER_COMMITS_RAW, QuestImePrefs.DEFAULT_ENTER_COMMITS_RAW)
        candidateBatchSize = prefs.getInt(QuestImePrefs.KEY_CANDIDATE_BATCH_SIZE, QuestImePrefs.DEFAULT_CANDIDATE_BATCH_SIZE)
        quickNumberRow = prefs.getBoolean(QuestImePrefs.KEY_QUICK_NUMBER_ROW, QuestImePrefs.DEFAULT_QUICK_NUMBER_ROW)
        autoResetShift = prefs.getBoolean(QuestImePrefs.KEY_AUTO_RESET_SHIFT, QuestImePrefs.DEFAULT_AUTO_RESET_SHIFT)
        emailSuggestions = prefs.getBoolean(QuestImePrefs.KEY_EMAIL_SUGGESTIONS, QuestImePrefs.DEFAULT_EMAIL_SUGGESTIONS)
        clipboardHistory = prefs.getBoolean(QuestImePrefs.KEY_CLIPBOARD_HISTORY, QuestImePrefs.DEFAULT_CLIPBOARD_HISTORY)
        letterLayout = prefs.getString(QuestImePrefs.KEY_LETTER_LAYOUT, QuestImePrefs.DEFAULT_LETTER_LAYOUT) ?: QuestImePrefs.DEFAULT_LETTER_LAYOUT
        hoverHaptics = prefs.getBoolean(QuestImePrefs.KEY_HOVER_HAPTICS, QuestImePrefs.DEFAULT_HOVER_HAPTICS)
        hardwareCandidateOnly = prefs.getBoolean(QuestImePrefs.KEY_HARDWARE_CANDIDATE_ONLY, QuestImePrefs.DEFAULT_HARDWARE_CANDIDATE_ONLY)
        soundEnabled = prefs.getBoolean(QuestImePrefs.KEY_SOUND_ENABLED, QuestImePrefs.DEFAULT_SOUND_ENABLED)
        soundVolume = prefs.getFloat(QuestImePrefs.KEY_SOUND_VOLUME, QuestImePrefs.DEFAULT_SOUND_VOLUME)
        soundStyleId = prefs.getString(QuestImePrefs.KEY_SOUND_STYLE, QuestImePrefs.DEFAULT_SOUND_STYLE) ?: QuestImePrefs.DEFAULT_SOUND_STYLE
    }

    val availableSchemas = remember(context) {
        val bundled = runCatching { context.assets.list("quest_rime").orEmpty().toSet() }.getOrDefault(emptySet())
        knownSchemaOptions.filter { it.schema == null || "${it.schema}.schema.yaml" in bundled }
    }

    LaunchedEffect(context) {
        engineReady = QuestInputMethodService.warmUpChineseInput(context)
        QuestKeySoundPlayer.warmUp(context, QuestKeySoundStyle.fromId(soundStyleId))
    }

    DisposableEffect(lifecycleOwner, prefs, context) {
        val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> reloadPrefs() }
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                imeStatus = readImeSystemStatus(context)
                reloadPrefs()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val activeSoundStyle = QuestKeySoundStyle.fromId(soundStyleId)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 720.dp
        val detailContent: @Composable () -> Unit = {
            KeyboardToolDetailContent(
                category = category,
                imeStatus = imeStatus,
                engineReady = engineReady,
                availableSchemas = availableSchemas,
                inputMode = inputMode,
                traditional = traditional,
                cnPunctuation = cnPunctuation,
                spaceCommitFirst = spaceCommitFirst,
                enterCommitsRaw = enterCommitsRaw,
                candidateBatchSize = candidateBatchSize,
                quickNumberRow = quickNumberRow,
                autoResetShift = autoResetShift,
                emailSuggestions = emailSuggestions,
                clipboardHistory = clipboardHistory,
                letterLayout = letterLayout,
                hoverHaptics = hoverHaptics,
                hardwareCandidateOnly = hardwareCandidateOnly,
                soundEnabled = soundEnabled,
                soundVolume = soundVolume,
                activeSoundStyle = activeSoundStyle,
                onRefreshStatus = { imeStatus = readImeSystemStatus(context) },
                onSelectMode = { option ->
                    val editor = prefs.edit().putString(QuestImePrefs.KEY_INPUT_MODE, option.modeName)
                    if (option.schema != null) {
                        editor.putString(QuestImePrefs.KEY_LAST_CHINESE, option.modeName)
                            .putBoolean("chinese", true)
                    } else {
                        editor.putBoolean("chinese", false)
                    }
                    editor.apply()
                },
                onSetBool = { key, value -> prefs.edit().putBoolean(key, value).apply() },
                onSetInt = { key, value -> prefs.edit().putInt(key, value).apply() },
                onSetFloat = { key, value -> prefs.edit().putFloat(key, value).apply() },
                onSetString = { key, value -> prefs.edit().putString(key, value).apply() },
                onResetDefaults = {
                    QuestImePrefs.resetToDefaults(context)
                    Toast.makeText(context, "已恢复 OmniQuest 键盘默认设置", Toast.LENGTH_SHORT).show()
                },
            )
        }

        if (narrow) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("输入法", style = MaterialTheme.typography.headlineSmall, color = tokens.textPrimary)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(keyboardToolCategories, key = { it.id }) { entry ->
                        SpatialActionButton(
                            text = entry.label,
                            enabled = entry.id != category,
                            onClick = { category = entry.id },
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) { detailContent() }
            }
        } else {
            val tableInset = ((maxWidth - SpatialDims.SidebarWidth) * 0.08f).coerceIn(24.dp, 64.dp)
            val currentLabel = keyboardToolCategories.firstOrNull { it.id == category }?.label ?: "输入法"
            Row(Modifier.fillMaxSize()) {
                SpatialCategorySidebar(
                    title = "输入法",
                    items = keyboardToolCategories,
                    selectedId = category,
                    onSelect = { category = it },
                    seamless = false,
                )
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(92.dp)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            currentLabel,
                            color = tokens.textPrimary,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = tableInset),
                    ) {
                        detailContent()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyboardToolDetailContent(
    category: String,
    imeStatus: ImeSystemStatus,
    engineReady: Boolean?,
    availableSchemas: List<ImeSchemaOption>,
    inputMode: String,
    traditional: Boolean,
    cnPunctuation: Boolean,
    spaceCommitFirst: Boolean,
    enterCommitsRaw: Boolean,
    candidateBatchSize: Int,
    quickNumberRow: Boolean,
    autoResetShift: Boolean,
    emailSuggestions: Boolean,
    clipboardHistory: Boolean,
    letterLayout: String,
    hoverHaptics: Boolean,
    hardwareCandidateOnly: Boolean,
    soundEnabled: Boolean,
    soundVolume: Float,
    activeSoundStyle: QuestKeySoundStyle,
    onRefreshStatus: () -> Unit,
    onSelectMode: (ImeSchemaOption) -> Unit,
    onSetBool: (String, Boolean) -> Unit,
    onSetInt: (String, Int) -> Unit,
    onSetFloat: (String, Float) -> Unit,
    onSetString: (String, String) -> Unit,
    onResetDefaults: () -> Unit,
) {
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    var sampleText by remember { mutableStateOf("") }
    var settingsUnavailable by remember { mutableStateOf(false) }
    var lastVolumePreviewMs by remember { mutableLongStateOf(0L) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (category) {
            "overview" -> {
                item {
                    ImeStatusBanner(
                        imeStatus = imeStatus,
                        engineReady = engineReady,
                        onRefresh = onRefreshStatus,
                    )
                }
                item {
                    SpatialSettingsGroup(
                        title = "启用与切换",
                        description = "完成以下两步后，即可在头显任意输入框中使用 OmniQuest 键盘。",
                    ) {
                        SpatialSettingRow(
                            title = "1. 启用系统输入法",
                            subtitle = when {
                                imeStatus.enabled -> "已启用 OmniQuest 键盘"
                                settingsUnavailable -> "请前往 Android 原生设置 → 系统 → 键盘 → 屏幕键盘 中勾选启用"
                                else -> "打开系统屏幕键盘管理，勾选启用「OmniQuest 键盘」"
                            },
                            showDivider = true,
                            trailing = {
                                SpatialActionButton(
                                    text = if (imeStatus.enabled) "已启用" else "启用输入法",
                                    compact = true,
                                    onClick = { settingsUnavailable = !openAndroidKeyboardSettings(context) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "2. 设为当前输入法",
                            subtitle = if (imeStatus.selected) {
                                "当前默认输入法已是「OmniQuest 键盘」"
                            } else {
                                "当前为「${imeStatus.currentDefaultName}」，点击打开系统选择器"
                            },
                            showDivider = true,
                            trailing = {
                                SpatialActionButton(
                                    text = if (imeStatus.selected) "切换" else "设为默认",
                                    compact = true,
                                    onClick = {
                                        showSystemInputMethodPicker(context)
                                        onRefreshStatus()
                                    },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "3. 独立窗口测试",
                            subtitle = "打开独立测试窗口检查当前输入法与按键音效",
                            trailing = {
                                SpatialActionButton(
                                    text = "打开预览",
                                    compact = true,
                                    onClick = { launchKeyboardPreviewWindow(context) },
                                )
                            },
                        )
                    }
                }
                item {
                    SpatialSettingsGroup(
                        title = "输入测试",
                        description = "长按空格键可快速切换中英文；输入 @ 可自动补全常用邮箱后缀。",
                    ) {
                        SpatialSettingRow(title = "测试输入框") {
                            QuestTextField(
                                value = sampleText,
                                onValueChange = { sampleText = it },
                                label = "测试输入",
                                placeholder = "点击此处呼出键盘测试打字或输入 @…",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            "sound" -> {
                item {
                    SpatialSettingsGroup(
                        title = "按键音效",
                        description = "内置 10 套键盘音色（通过媒体音频通道播放，不受系统静音影响），切换风格或调整音量时自动试听。",
                    ) {
                        SpatialSettingRow(
                            title = "启用按键音效",
                            subtitle = "按下按键与选择候选词时播放提示音",
                            showDivider = true,
                            trailing = {
                                XrSwitch(
                                    checked = soundEnabled,
                                    onCheckedChange = { enabled ->
                                        onSetBool(QuestImePrefs.KEY_SOUND_ENABLED, enabled)
                                        if (enabled) {
                                            QuestKeySoundPlayer.warmUp(context, activeSoundStyle)
                                            QuestKeySoundPlayer.playPreview(context, activeSoundStyle, soundVolume, QuestKeySoundKind.KEY)
                                        }
                                    },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "音效音量",
                            subtitle = "${(soundVolume * 100).toInt()}%（拖动时实时试听）",
                            showDivider = true,
                            content = {
                                SpatialSliderRow(
                                    title = "音量",
                                    valueLabel = "${(soundVolume * 100).toInt()}%",
                                    value = soundVolume,
                                    valueRange = 0.05f..1.0f,
                                    onValueChange = { nextVol ->
                                        onSetFloat(QuestImePrefs.KEY_SOUND_VOLUME, nextVol)
                                        val now = SystemClock.uptimeMillis()
                                        if (now - lastVolumePreviewMs >= 130L) {
                                            lastVolumePreviewMs = now
                                            QuestKeySoundPlayer.playPreview(context, activeSoundStyle, nextVol, QuestKeySoundKind.KEY)
                                        }
                                    },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "音效风格",
                            subtitle = "${activeSoundStyle.label} · ${activeSoundStyle.description}",
                            showDivider = true,
                            content = {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    QuestKeySoundStyle.entries.forEach { style ->
                                        val selected = style == activeSoundStyle
                                        SpatialActionButton(
                                            text = style.label,
                                            compact = true,
                                            onClick = {
                                                onSetString(QuestImePrefs.KEY_SOUND_STYLE, style.id)
                                                QuestKeySoundPlayer.warmUp(context, style)
                                                QuestKeySoundPlayer.playPreview(context, style, soundVolume, QuestKeySoundKind.KEY)
                                            },
                                            modifier = if (selected) {
                                                Modifier.border(
                                                    1.5.dp,
                                                    tokens.accentCyan,
                                                    SmoothRoundedCornerShape(14.dp),
                                                )
                                            } else Modifier,
                                        )
                                    }
                                }
                            },
                        )
                        SpatialSettingRow(
                            title = "键位试听",
                            subtitle = "分别试听不同按键的反馈音色",
                            content = {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    listOf(
                                        "普通键" to QuestKeySoundKind.KEY,
                                        "空格键" to QuestKeySoundKind.SPACE,
                                        "删除键" to QuestKeySoundKind.DELETE,
                                        "回车键" to QuestKeySoundKind.RETURN,
                                    ).forEach { (label, kind) ->
                                        SpatialActionButton(
                                            text = label,
                                            compact = true,
                                            icon = Icons.Rounded.PlayArrow,
                                            onClick = {
                                                QuestKeySoundPlayer.playPreview(context, activeSoundStyle, soundVolume, kind)
                                            },
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
                item {
                    SpatialSettingsGroup(title = "触觉反馈") {
                        SpatialSettingRow(
                            title = "悬停触觉反馈",
                            subtitle = "手柄射线经过按键时提供轻微震动提示",
                            trailing = {
                                XrSwitch(
                                    checked = hoverHaptics,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_HOVER_HAPTICS, it) },
                                )
                            },
                        )
                    }
                }
            }

            "input" -> {
                item {
                    val grouped = availableSchemas.groupBy { it.group }
                    SpatialSettingsGroup(
                        title = "默认输入方式",
                        description = "仅显示当前版本内置的输入方案；长按空格键可在常用中文方案与英文间快速切换。",
                    ) {
                        grouped.entries.forEachIndexed { groupIdx, (groupName, items) ->
                            SpatialSettingRow(
                                title = groupName,
                                showDivider = groupIdx < grouped.size - 1,
                                content = {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        items.forEach { option ->
                                            val selected = option.modeName == inputMode
                                            SpatialActionButton(
                                                text = option.label,
                                                compact = true,
                                                onClick = { onSelectMode(option) },
                                                modifier = if (selected) {
                                                    Modifier.border(
                                                        1.5.dp,
                                                        tokens.accentCyan,
                                                        SmoothRoundedCornerShape(14.dp),
                                                    )
                                                } else Modifier,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                item {
                    SpatialSettingsGroup(title = "输入行为") {
                        SpatialSettingRow(
                            title = "MR 桌面键盘 / 实体键盘 仅显示候选框",
                            subtitle = "开启后使用 Meta MR 桌面键盘或蓝牙键盘时隐藏大软键盘，仅在输入拼音时弹出悬浮汉字候选框；关闭 MR 键盘后自动恢复 OmniQuest 软键盘",
                            showDivider = true,
                            trailing = {
                                XrSwitch(
                                    checked = hardwareCandidateOnly,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_HARDWARE_CANDIDATE_ONLY, it) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "简繁转换",
                            subtitle = "实时转换候选词与上屏文字的简繁体形式",
                            showDivider = true,
                            trailing = {
                                SpatialSegmentedPill(
                                    options = listOf("简体", "繁体"),
                                    selectedIndex = if (traditional) 1 else 0,
                                    onSelect = { onSetBool(QuestImePrefs.KEY_TRADITIONAL, it == 1) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "中文标点",
                            subtitle = "中文输入时使用全角标点（，。？！：；）",
                            showDivider = true,
                            trailing = {
                                SpatialSegmentedPill(
                                    options = listOf("全角", "半角"),
                                    selectedIndex = if (cnPunctuation) 0 else 1,
                                    onSelect = { onSetBool(QuestImePrefs.KEY_CN_PUNCTUATION, it == 0) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "空格键上屏首选词",
                            subtitle = "关闭后按空格直接提交原始拼音字母并加空格",
                            showDivider = true,
                            trailing = {
                                XrSwitch(
                                    checked = spaceCommitFirst,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_SPACE_COMMIT_FIRST, it) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "编码时回车上屏字母",
                            subtitle = "输入拼音期间按回车直接上屏原始英文字母",
                            showDivider = true,
                            trailing = {
                                XrSwitch(
                                    checked = enterCommitsRaw,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_ENTER_COMMITS_RAW, it) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "每批加载候选词数量",
                            subtitle = "滑动候选栏到底部时自动继续加载",
                            trailing = {
                                val options = QuestImePrefs.CANDIDATE_BATCH_OPTIONS
                                SpatialSegmentedPill(
                                    options = options.map { it.toString() },
                                    selectedIndex = options.indexOf(candidateBatchSize).coerceAtLeast(1),
                                    onSelect = { onSetInt(QuestImePrefs.KEY_CANDIDATE_BATCH_SIZE, options[it]) },
                                )
                            },
                        )
                    }
                }
                item {
                    SpatialSettingsGroup(title = "智能辅助与布局") {
                        SpatialSettingRow(
                            title = "邮箱后缀自动补全",
                            subtitle = "输入 @ 后自动推荐常用邮箱后缀，支持继续输入前缀筛选",
                            showDivider = true,
                            trailing = {
                                XrSwitch(
                                    checked = emailSuggestions,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_EMAIL_SUGGESTIONS, it) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "字母键位排列",
                            subtitle = "同步键盘「··· → 键盘布局」设置",
                            showDivider = true,
                            trailing = {
                                val layouts = QuestImePrefs.LETTER_LAYOUT_OPTIONS
                                SpatialSegmentedPill(
                                    options = layouts,
                                    selectedIndex = layouts.indexOf(letterLayout.uppercase()).coerceAtLeast(0),
                                    onSelect = { onSetString(QuestImePrefs.KEY_LETTER_LAYOUT, layouts[it]) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "顶部数字快捷栏",
                            subtitle = "字母键盘无候选词时显示 1–0 数字行",
                            showDivider = true,
                            trailing = {
                                XrSwitch(
                                    checked = quickNumberRow,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_QUICK_NUMBER_ROW, it) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "Shift 自动复位",
                            subtitle = "输入一个大写字母后自动切回小写",
                            showDivider = true,
                            trailing = {
                                XrSwitch(
                                    checked = autoResetShift,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_AUTO_RESET_SHIFT, it) },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "剪贴板历史",
                            subtitle = "允许在键盘「··· → 剪贴板」中读取并粘贴最近复制内容",
                            trailing = {
                                XrSwitch(
                                    checked = clipboardHistory,
                                    onCheckedChange = { onSetBool(QuestImePrefs.KEY_CLIPBOARD_HISTORY, it) },
                                )
                            },
                        )
                    }
                }
            }

            "about" -> {
                item {
                    val hasCustomPack = remember(context) { QuestKeySoundPlayer.hasCustomPack(context) }
                    SpatialSettingsGroup(title = "扩展与维护") {
                        SpatialSettingRow(
                            title = "自定义音效包",
                            subtitle = if (hasCustomPack) {
                                "已检测到自定义音效包（ime_sound_pack/）"
                            } else {
                                "可将 key.wav / space.wav / delete.wav / enter.wav 放入应用目录 ime_sound_pack/ 自动生效"
                            },
                            showDivider = true,
                            trailing = {
                                Text(
                                    if (hasCustomPack) "已加载" else "未安装",
                                    color = if (hasCustomPack) tokens.accentGreen else tokens.textSecondary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "中文词库与引擎",
                            subtitle = "开源输入法引擎与中文拼音词库组件",
                            showDivider = true,
                            trailing = {
                                Text(
                                    when (engineReady) {
                                        true -> "已就绪"
                                        false -> "不可用"
                                        null -> "准备中…"
                                    },
                                    color = when (engineReady) {
                                        true -> tokens.accentGreen
                                        false -> tokens.accentAmber
                                        null -> tokens.textSecondary
                                    },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "开源许可证",
                            subtitle = "查看内置引擎、词库及第三方组件许可说明",
                            showDivider = true,
                            trailing = {
                                SpatialActionButton(
                                    text = "查看许可证",
                                    compact = true,
                                    onClick = {
                                        context.startActivity(
                                            Intent(context, OpenSourceLicensesWindow::class.java)
                                                .putExtra(OpenSourceLicensesWindow.EXTRA_INITIAL_CATEGORY, "ime")
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                                        )
                                    },
                                )
                            },
                        )
                        SpatialSettingRow(
                            title = "恢复默认设置",
                            subtitle = "重置声音、输入行为、键位布局与邮箱补全开关",
                            trailing = {
                                SpatialActionButton(
                                    text = "恢复默认",
                                    compact = true,
                                    onClick = onResetDefaults,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImeStatusBanner(
    imeStatus: ImeSystemStatus,
    engineReady: Boolean?,
    onRefresh: () -> Unit,
) {
    val tokens = LocalSpatialTokens.current
    val allGood = imeStatus.enabled && imeStatus.selected
    val accent = when {
        allGood -> tokens.accentGreen
        imeStatus.enabled -> tokens.accentAmber
        else -> tokens.accentCyan
    }
    val headline = when {
        allGood -> "OmniQuest 键盘已就绪"
        imeStatus.enabled -> "已启用，尚未设为默认输入法"
        else -> "尚未在系统设置中启用 OmniQuest 键盘"
    }
    val subtitle = when {
        allGood -> "中文引擎${if (engineReady == true) "已就绪" else if (engineReady == null) "正在准备" else "不可用"} · 长按空格切换中英文 · 输入 @ 自动补全邮箱"
        imeStatus.enabled -> "当前系统输入法为「${imeStatus.currentDefaultName}」，点击「设为默认」即可切换"
        else -> "只需完成下方启用与切换两步，即可在头显任意输入框中使用"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(SmoothRoundedCornerShape(20.dp))
            .background(tokens.cardSurface)
            .border(0.75.dp, accent.copy(alpha = 0.35f), SmoothRoundedCornerShape(20.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (allGood) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                headline,
                color = tokens.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = tokens.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
        Spacer(Modifier.width(4.dp))
        SpatialActionButton(text = "刷新", compact = true, onClick = onRefresh)
    }
}
