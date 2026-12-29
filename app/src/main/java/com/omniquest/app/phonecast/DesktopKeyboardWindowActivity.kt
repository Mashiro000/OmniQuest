package com.omniquest.app.phonecast

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.questui.QuestKeySoundKind
import dev.questui.QuestTextField
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Standalone resizable 2D subwindow providing a themed virtual desktop keyboard
 * (MacBook ANSI 79-key layout + Windows 104-key full layout), side-mounted touchpad
 * (left or right), 12 visual themes (including 1:1 perfect-circle colorful keycaps,
 * retro & mechanical themes), per-theme default sound + user override, and one-tap
 * switch to Quest's system input method.
 */
class DesktopKeyboardWindowActivity : ComponentActivity() {

    companion object {
        private val _isOpen = MutableStateFlow(false)
        val isOpen: StateFlow<Boolean> = _isOpen
        @Volatile private var activeInstance: WeakReference<DesktopKeyboardWindowActivity>? = null

        fun toggle(context: Context) {
            val current = activeInstance?.get()
            if (current != null && !current.isFinishing) {
                current.finish()
            } else {
                val intent = Intent(context, DesktopKeyboardWindowActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                }
                context.startActivity(intent)
            }
        }

        fun closeIfOpen() {
            activeInstance?.get()?.let { if (!it.isFinishing) it.finish() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        activeInstance = WeakReference(this)
        _isOpen.value = true
        MacCompanionClient.ensureInit(this)
        DesktopKeyboardPrefs.ensureInit(this)

        setContent {
            QuestTheme {
                DesktopVirtualKeyboardScreen(onClose = { finish() })
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance?.get() === this) {
            activeInstance = null
            _isOpen.value = false
        }
    }
}

private enum class KeyboardPanelMode(val label: String) {
    COMBO("键盘+触摸板"),
    VIRTUAL("仅键盘"),
    TRACKPAD("纯触摸板"),
    SYSTEM("系统键盘")
}

private enum class ModState { OFF, LATCHED, LOCKED }

private enum class KeyTone { ALPHA, MOD, ACCENT, ACCENT2, SPACE }

private data class VKey(
    val label: String,
    val code: String,
    val weight: Float = 1f,
    val shiftLabel: String? = null,
    val modifierKey: String? = null,
    val tone: KeyTone = KeyTone.ALPHA,
    val sound: QuestKeySoundKind = QuestKeySoundKind.KEY
)

@Composable
private fun DesktopVirtualKeyboardScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val desktopState by MacCompanionClient.state.collectAsState()
    val kbSettings by DesktopKeyboardPrefs.settings.collectAsState()
    val theme = kbSettings.theme
    val effectiveSound = kbSettings.effectiveSound
    val tpPos = kbSettings.trackpadPosition

    fun playKeySound(isLarge: Boolean = false) {
        DesktopKeyboardSoundEngine.play(effectiveSound, isLargeKey = isLarge)
    }

    var panelMode by remember(tpPos) {
        mutableStateOf(if (tpPos == TrackpadPosition.OFF) KeyboardPanelMode.VIRTUAL else KeyboardPanelMode.COMBO)
    }
    var isMacLayout by remember(desktopState.connectedOs) {
        mutableStateOf(desktopState.connectedOs.equals("macos", ignoreCase = true))
    }
    var showWinNumpad by remember { mutableStateOf(true) }
    var showStyleBar by remember { mutableStateOf(false) }
    var systemText by remember { mutableStateOf("") }
    var trackpadSensitivity by remember { mutableStateOf(1.5f) }
    var dragLockActive by remember { mutableStateOf(false) }

    val modStates = remember {
        mutableStateMapOf(
            "shift" to ModState.OFF,
            "ctrl" to ModState.OFF,
            "alt" to ModState.OFF,
            "cmd" to ModState.OFF
        )
    }
    val lastModTapMs = remember { mutableStateMapOf<String, Long>() }
    var capsOn by remember { mutableStateOf(false) }

    fun activeModifiers(): List<String> = modStates.filterValues { it != ModState.OFF }.keys.toList()

    fun toggleModifier(mod: String) {
        playKeySound(isLarge = true)
        val now = System.currentTimeMillis()
        val prevTap = lastModTapMs[mod] ?: 0L
        lastModTapMs[mod] = now
        val cur = modStates[mod] ?: ModState.OFF
        modStates[mod] = when {
            cur == ModState.LOCKED -> ModState.OFF
            cur == ModState.LATCHED && (now - prevTap) < 420L -> ModState.LOCKED
            cur == ModState.LATCHED -> ModState.OFF
            else -> ModState.LATCHED
        }
    }

    fun onKeyPress(key: VKey) {
        if (key.modifierKey != null) {
            toggleModifier(key.modifierKey)
            return
        }
        playKeySound(isLarge = key.weight > 1.3f || key.tone == KeyTone.ACCENT || key.tone == KeyTone.SPACE)
        if (key.code == "CapsLock") {
            capsOn = !capsOn
            MacCompanionClient.sendKeyTap("CapsLock")
            return
        }
        val mods = activeModifiers()
        MacCompanionClient.sendKeyTap(key.code, mods)
        modStates.keys.toList().forEach { k ->
            if (modStates[k] == ModState.LATCHED) modStates[k] = ModState.OFF
        }
    }

    val shiftActive = (modStates["shift"] != ModState.OFF) || capsOn
    val headerFg = if (theme.isDark) Color.White else Color(0xFF1F2937)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(theme.dockBgTop, theme.dockBgBottom)))
            .border(1.5.dp, theme.dockBorder, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Rounded.Keyboard, contentDescription = null, tint = theme.accentBg, modifier = Modifier.size(17.dp))
            Text(
                text = if (isMacLayout) "MacBook 79" else "Win 104",
                color = headerFg,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            KeyboardPanelMode.entries.forEach { mode ->
                ThemedHeaderChip(
                    label = mode.label,
                    selected = panelMode == mode,
                    theme = theme
                ) {
                    panelMode = mode
                    if (mode == KeyboardPanelMode.COMBO && tpPos == TrackpadPosition.OFF) {
                        DesktopKeyboardPrefs.setTrackpadPosition(context, TrackpadPosition.RIGHT)
                    }
                }
            }

            if (panelMode == KeyboardPanelMode.COMBO) {
                ThemedHeaderChip(
                    label = if (tpPos == TrackpadPosition.LEFT) "触摸板：左" else "触摸板：右",
                    selected = true,
                    theme = theme
                ) {
                    val next = if (tpPos == TrackpadPosition.LEFT) TrackpadPosition.RIGHT else TrackpadPosition.LEFT
                    DesktopKeyboardPrefs.setTrackpadPosition(context, next)
                    playKeySound()
                }
            }

            if (panelMode == KeyboardPanelMode.VIRTUAL || panelMode == KeyboardPanelMode.COMBO) {
                ThemedHeaderChip("Mac", selected = isMacLayout, theme = theme) { isMacLayout = true }
                ThemedHeaderChip("Win104", selected = !isMacLayout, theme = theme) { isMacLayout = false }
                if (!isMacLayout) {
                    ThemedHeaderChip(if (showWinNumpad) "小键盘开" else "小键盘关", selected = showWinNumpad, theme = theme) {
                        showWinNumpad = !showWinNumpad
                    }
                }
            } else if (panelMode == KeyboardPanelMode.TRACKPAD) {
                ThemedHeaderChip("灵敏度 ${String.format("%.1f", trackpadSensitivity)}x", selected = true, theme = theme) {
                    trackpadSensitivity = when {
                        trackpadSensitivity < 1.3f -> 1.5f
                        trackpadSensitivity < 1.9f -> 2.2f
                        else -> 1.0f
                    }
                }
            }

            // Quick Appearance & Sound Toggle
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (showStyleBar) theme.accentBg else theme.modBg.copy(alpha = 0.85f))
                    .clickable { showStyleBar = !showStyleBar }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    Icons.Rounded.Palette,
                    contentDescription = null,
                    tint = if (showStyleBar) theme.accentFg else theme.modFg,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = theme.title,
                    color = if (showStyleBar) theme.accentFg else theme.modFg,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            val activeMods = activeModifiers()
            if (activeMods.isNotEmpty() && (panelMode == KeyboardPanelMode.VIRTUAL || panelMode == KeyboardPanelMode.COMBO)) {
                Text(
                    text = activeMods.joinToString("+") { it.uppercase() },
                    color = theme.accentBg,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.width(4.dp))

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0x33EF4444))
                    .clickable(onClick = onClose)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = Color(0xFFFF6B6B), modifier = Modifier.size(13.dp))
                    Text("关闭", color = Color(0xFFFF6B6B), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Inline Quick Theme & Sound Picker Strip (toggled by Palette chip)
        if (showStyleBar) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (theme.isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.06f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("主题", color = headerFg.copy(alpha = 0.7f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    DesktopKeyboardTheme.entries.forEach { t ->
                        val sel = t == theme
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (sel) t.accentBg else Color.White.copy(alpha = if (theme.isDark) 0.10f else 0.72f))
                                .border(1.dp, if (sel) t.accentBg else t.dockBorder, CircleShape)
                                .clickable {
                                    DesktopKeyboardPrefs.setTheme(context, t)
                                    val nextSound = kbSettings.userSoundOverride ?: t.defaultSound
                                    DesktopKeyboardSoundEngine.play(nextSound)
                                }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                Modifier
                                    .size(9.dp)
                                    .clip(if (t.shape == KeyboardKeyShape.ROUND) CircleShape else RoundedCornerShape(2.dp))
                                    .background(t.accentBg)
                            )
                            Text(
                                text = t.title,
                                color = if (sel) t.accentFg else if (theme.isDark) Color.White else Color(0xFF1F2937),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = headerFg.copy(alpha = 0.7f), modifier = Modifier.size(13.dp))
                    ThemedHeaderChip(
                        label = "跟随主题(${theme.defaultSound.title})",
                        selected = kbSettings.userSoundOverride == null,
                        theme = theme
                    ) {
                        DesktopKeyboardPrefs.setSoundOverride(context, null)
                        DesktopKeyboardSoundEngine.play(theme.defaultSound)
                    }
                    DesktopKeyboardSoundProfile.entries.forEach { sp ->
                        ThemedHeaderChip(
                            label = sp.title,
                            selected = kbSettings.userSoundOverride == sp,
                            theme = theme
                        ) {
                            DesktopKeyboardPrefs.setSoundOverride(context, sp)
                            DesktopKeyboardSoundEngine.play(sp)
                        }
                    }
                }
            }
        }

        when (panelMode) {
            KeyboardPanelMode.SYSTEM -> {
                val focusRequester = remember { FocusRequester() }
                val imeController = LocalSoftwareKeyboardController.current
                LaunchedEffect(Unit) {
                    focusRequester.requestFocus()
                    withFrameNanos { }
                    imeController?.show()
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (theme.isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        QuestTextField(
                            value = systemText,
                            onValueChange = { systemText = it },
                            label = "系统输入法（支持中文与语音输入）",
                            placeholder = "输入内容后点「发送」直接注入到电脑当前光标处",
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(theme.accentBg)
                                .clickable {
                                    if (systemText.isNotEmpty()) {
                                        MacCompanionClient.sendText(systemText)
                                        systemText = ""
                                    }
                                }
                                .padding(horizontal = 18.dp, vertical = 12.dp)
                        ) {
                            Text("发送", color = theme.accentFg, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        QuickActionChip("回车 ⏎", theme) { MacCompanionClient.sendSpecialKey("enter") }
                        QuickActionChip("退格 ⌫", theme) { MacCompanionClient.sendSpecialKey("backspace") }
                        QuickActionChip("Esc", theme) { MacCompanionClient.sendSpecialKey("escape") }
                        QuickActionChip(if (isMacLayout) "⌘C 复制" else "Ctrl+C", theme) {
                            MacCompanionClient.sendKeyTap("KeyC", listOf(if (isMacLayout) "cmd" else "ctrl"))
                        }
                        QuickActionChip(if (isMacLayout) "⌘V 粘贴" else "Ctrl+V", theme) {
                            MacCompanionClient.sendKeyTap("KeyV", listOf(if (isMacLayout) "cmd" else "ctrl"))
                        }
                        QuickActionChip(if (isMacLayout) "⌘A 全选" else "Ctrl+A", theme) {
                            MacCompanionClient.sendKeyTap("KeyA", listOf(if (isMacLayout) "cmd" else "ctrl"))
                        }
                        QuickActionChip(if (isMacLayout) "⌘Z 撤销" else "Ctrl+Z", theme) {
                            MacCompanionClient.sendKeyTap("KeyZ", listOf(if (isMacLayout) "cmd" else "ctrl"))
                        }
                    }
                }
            }

            KeyboardPanelMode.TRACKPAD -> {
                DesktopTrackpadSurface(
                    theme = theme,
                    isMac = isMacLayout,
                    sensitivity = trackpadSensitivity,
                    dragLockActive = dragLockActive,
                    onToggleDragLock = {
                        dragLockActive = !dragLockActive
                        MacCompanionClient.sendPointer(if (dragLockActive) "down" else "up", 0.5f, 0.5f, button = 0, relative = true)
                    },
                    naturalScroll = desktopState.settings.naturalScroll,
                    scrollSpeed = desktopState.settings.scrollSpeed,
                    onClickSound = { playKeySound() },
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            }

            KeyboardPanelMode.COMBO -> {
                // Side-by-side Row: Touchpad on LEFT or RIGHT (never underneath!)
                val showOnLeft = tpPos == TrackpadPosition.LEFT
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showOnLeft) {
                        DesktopTrackpadSurface(
                            theme = theme,
                            isMac = isMacLayout,
                            sensitivity = trackpadSensitivity,
                            dragLockActive = dragLockActive,
                            onToggleDragLock = {
                                dragLockActive = !dragLockActive
                                MacCompanionClient.sendPointer(if (dragLockActive) "down" else "up", 0.5f, 0.5f, button = 0, relative = true)
                            },
                            naturalScroll = desktopState.settings.naturalScroll,
                            scrollSpeed = desktopState.settings.scrollSpeed,
                            sideMode = true,
                            onClickSound = { playKeySound() },
                            modifier = Modifier.weight(0.24f).fillMaxHeight()
                        )
                    }

                    Box(modifier = Modifier.weight(0.76f).fillMaxHeight()) {
                        if (isMacLayout) {
                            MacBookKeyboardLayout(
                                theme = theme,
                                shiftActive = shiftActive,
                                capsOn = capsOn,
                                modStates = modStates,
                                onKey = ::onKeyPress,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Windows104KeyboardLayout(
                                theme = theme,
                                shiftActive = shiftActive,
                                capsOn = capsOn,
                                showNumpad = showWinNumpad,
                                modStates = modStates,
                                onKey = ::onKeyPress,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    if (!showOnLeft) {
                        DesktopTrackpadSurface(
                            theme = theme,
                            isMac = isMacLayout,
                            sensitivity = trackpadSensitivity,
                            dragLockActive = dragLockActive,
                            onToggleDragLock = {
                                dragLockActive = !dragLockActive
                                MacCompanionClient.sendPointer(if (dragLockActive) "down" else "up", 0.5f, 0.5f, button = 0, relative = true)
                            },
                            naturalScroll = desktopState.settings.naturalScroll,
                            scrollSpeed = desktopState.settings.scrollSpeed,
                            sideMode = true,
                            onClickSound = { playKeySound() },
                            modifier = Modifier.weight(0.24f).fillMaxHeight()
                        )
                    }
                }
            }

            KeyboardPanelMode.VIRTUAL -> {
                if (isMacLayout) {
                    MacBookKeyboardLayout(
                        theme = theme,
                        shiftActive = shiftActive,
                        capsOn = capsOn,
                        modStates = modStates,
                        onKey = ::onKeyPress,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                } else {
                    Windows104KeyboardLayout(
                        theme = theme,
                        shiftActive = shiftActive,
                        capsOn = capsOn,
                        showNumpad = showWinNumpad,
                        modStates = modStates,
                        onKey = ::onKeyPress,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopTrackpadSurface(
    theme: DesktopKeyboardTheme,
    isMac: Boolean,
    sensitivity: Float,
    dragLockActive: Boolean,
    onToggleDragLock: () -> Unit,
    naturalScroll: Boolean,
    scrollSpeed: Float,
    sideMode: Boolean = false,
    onClickSound: () -> Unit,
    modifier: Modifier = Modifier
) {
    val btnShape = if (theme.shape == KeyboardKeyShape.ROUND) CircleShape else RoundedCornerShape(10.dp)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(theme.tpBg)
                    .border(
                        width = if (dragLockActive) 2.dp else 1.2.dp,
                        color = if (dragLockActive) theme.accentBg else theme.tpBorder,
                        shape = RoundedCornerShape(16.dp)
                    )
                    .pointerInput(sensitivity, dragLockActive) {
                        detectTapGestures(
                            onTap = {
                                onClickSound()
                                MacCompanionClient.sendPointer("down", 0.5f, 0.5f, button = 0, relative = true)
                                MacCompanionClient.sendPointer("up", 0.5f, 0.5f, button = 0, relative = true)
                            },
                            onDoubleTap = {
                                onClickSound()
                                repeat(2) {
                                    MacCompanionClient.sendPointer("down", 0.5f, 0.5f, button = 0, relative = true)
                                    MacCompanionClient.sendPointer("up", 0.5f, 0.5f, button = 0, relative = true)
                                }
                            },
                            onLongPress = {
                                onClickSound()
                                MacCompanionClient.sendPointer("down", 0.5f, 0.5f, button = 1, relative = true)
                                MacCompanionClient.sendPointer("up", 0.5f, 0.5f, button = 1, relative = true)
                            }
                        )
                    }
                    .pointerInput(sensitivity) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val dx = dragAmount.x * sensitivity
                            val dy = dragAmount.y * sensitivity
                            if (abs(dx) > 0.05f || abs(dy) > 0.05f) {
                                MacCompanionClient.sendPointer("move", 0.5f, 0.5f, button = 0, dx = dx, dy = dy, relative = true)
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (dragLockActive) "拖拽锁定中" else if (sideMode) "侧边触摸板\n轻点左键 · 长按右键" else "单指滑动移动光标 · 轻点左键 · 长按右键",
                    color = theme.tpLabel.copy(alpha = if (dragLockActive) 0.95f else 0.62f),
                    fontSize = if (sideMode) 11.sp else 13.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().height(if (sideMode) 36.dp else 44.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                TrackpadButton("左键", theme, btnShape, Modifier.weight(1f)) {
                    onClickSound()
                    MacCompanionClient.sendPointer("down", 0.5f, 0.5f, button = 0, relative = true)
                    MacCompanionClient.sendPointer("up", 0.5f, 0.5f, button = 0, relative = true)
                }
                TrackpadButton(
                    label = if (dragLockActive) "松开" else "拖拽",
                    theme = theme,
                    shape = btnShape,
                    modifier = Modifier.weight(0.85f),
                    highlighted = dragLockActive
                ) {
                    onClickSound()
                    onToggleDragLock()
                }
                TrackpadButton("右键", theme, btnShape, Modifier.weight(1f)) {
                    onClickSound()
                    MacCompanionClient.sendPointer("down", 0.5f, 0.5f, button = 1, relative = true)
                    MacCompanionClient.sendPointer("up", 0.5f, 0.5f, button = 1, relative = true)
                }
                if (!sideMode) {
                    TrackpadButton(if (isMac) "⌘Tab" else "Alt+Tab", theme, btnShape, Modifier.weight(0.9f)) {
                        onClickSound()
                        MacCompanionClient.sendKeyTap("Tab", listOf(if (isMac) "cmd" else "alt"))
                    }
                    TrackpadButton(if (isMac) "⌘Space" else "Win搜", theme, btnShape, Modifier.weight(0.9f)) {
                        onClickSound()
                        if (isMac) MacCompanionClient.sendKeyTap("Space", listOf("cmd"))
                        else MacCompanionClient.sendKeyTap("KeyS", listOf("cmd"))
                    }
                }
            }
        }

        // Dedicated vertical scroll strip
        Box(
            modifier = Modifier
                .width(if (sideMode) 32.dp else 56.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(14.dp))
                .background(theme.tpBg)
                .border(1.dp, theme.tpBorder, RoundedCornerShape(14.dp))
                .pointerInput(naturalScroll, scrollSpeed) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val dir = if (naturalScroll) 1f else -1f
                        val dy = dragAmount.y * 1.4f * scrollSpeed * dir
                        if (abs(dy) > 0.2f) {
                            MacCompanionClient.sendPointer("scroll", 0.5f, 0.5f, dx = 0f, dy = dy, relative = true)
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "▲\n滚\n轮\n▼",
                color = theme.tpLabel.copy(alpha = 0.65f),
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
                lineHeight = 14.sp
            )
        }
    }
}

@Composable
private fun TrackpadButton(
    label: String,
    theme: DesktopKeyboardTheme,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .background(if (highlighted) theme.accentBg else theme.modBg)
            .border(1.dp, theme.keyBorder, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (highlighted) theme.accentFg else theme.modFg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun MacBookKeyboardLayout(
    theme: DesktopKeyboardTheme,
    shiftActive: Boolean,
    capsOn: Boolean,
    modStates: Map<String, ModState>,
    onKey: (VKey) -> Unit,
    modifier: Modifier = Modifier
) {
    val rowFn = remember {
        listOf(
            VKey("esc", "Escape", 1.35f, tone = KeyTone.ACCENT),
            VKey("F1", "F1"), VKey("F2", "F2"), VKey("F3", "F3"), VKey("F4", "F4"),
            VKey("F5", "F5"), VKey("F6", "F6"), VKey("F7", "F7"), VKey("F8", "F8"),
            VKey("F9", "F9"), VKey("F10", "F10"), VKey("F11", "F11"), VKey("F12", "F12"),
            VKey("⌦", "ForwardDelete", 1.15f, tone = KeyTone.MOD, sound = QuestKeySoundKind.DELETE)
        )
    }
    val rowNum = remember {
        listOf(
            VKey("`", "Backquote", shiftLabel = "~"),
            VKey("1", "Digit1", shiftLabel = "!"), VKey("2", "Digit2", shiftLabel = "@"),
            VKey("3", "Digit3", shiftLabel = "#"), VKey("4", "Digit4", shiftLabel = "$"),
            VKey("5", "Digit5", shiftLabel = "%"), VKey("6", "Digit6", shiftLabel = "^"),
            VKey("7", "Digit7", shiftLabel = "&"), VKey("8", "Digit8", shiftLabel = "*"),
            VKey("9", "Digit9", shiftLabel = "("), VKey("0", "Digit0", shiftLabel = ")"),
            VKey("-", "Minus", shiftLabel = "_"), VKey("=", "Equal", shiftLabel = "+"),
            VKey("delete", "Backspace", 1.65f, tone = KeyTone.ACCENT2, sound = QuestKeySoundKind.DELETE)
        )
    }
    val rowQ = remember {
        listOf(
            VKey("tab", "Tab", 1.5f, tone = KeyTone.MOD),
            VKey("Q", "KeyQ"), VKey("W", "KeyW"), VKey("E", "KeyE"), VKey("R", "KeyR"), VKey("T", "KeyT"),
            VKey("Y", "KeyY"), VKey("U", "KeyU"), VKey("I", "KeyI"), VKey("O", "KeyO"), VKey("P", "KeyP"),
            VKey("[", "BracketLeft", shiftLabel = "{"), VKey("]", "BracketRight", shiftLabel = "}"),
            VKey("\\", "Backslash", 1.15f, shiftLabel = "|")
        )
    }
    val rowA = remember {
        listOf(
            VKey("caps", "CapsLock", 1.8f, tone = KeyTone.MOD),
            VKey("A", "KeyA"), VKey("S", "KeyS"), VKey("D", "KeyD"), VKey("F", "KeyF"), VKey("G", "KeyG"),
            VKey("H", "KeyH"), VKey("J", "KeyJ"), VKey("K", "KeyK"), VKey("L", "KeyL"),
            VKey(";", "Semicolon", shiftLabel = ":"), VKey("'", "Quote", shiftLabel = "\""),
            VKey("return", "Enter", 1.85f, tone = KeyTone.ACCENT, sound = QuestKeySoundKind.RETURN)
        )
    }
    val rowZ = remember {
        listOf(
            VKey("⇧ shift", "ShiftLeft", 2.35f, modifierKey = "shift", tone = KeyTone.MOD),
            VKey("Z", "KeyZ"), VKey("X", "KeyX"), VKey("C", "KeyC"), VKey("V", "KeyV"), VKey("B", "KeyB"),
            VKey("N", "KeyN"), VKey("M", "KeyM"),
            VKey(",", "Comma", shiftLabel = "<"), VKey(".", "Period", shiftLabel = ">"),
            VKey("/", "Slash", shiftLabel = "?"),
            VKey("shift ⇧", "ShiftRight", 2.35f, modifierKey = "shift", tone = KeyTone.MOD)
        )
    }

    BoxWithConstraints(modifier = modifier) {
        // Compute exact 1:1 square unit size for circular themes so 1u keys are TRUE circles and wide keys match exact height!
        val gap = 5.dp
        val unitFromWidth = (maxWidth - gap * 13) / 14.65f
        val unitFromHeight = (maxHeight - gap * 5) / 5.85f
        val circleCapHeight = minOf(unitFromWidth, unitFromHeight).coerceAtLeast(24.dp)
        val uniformHeight: Dp? = if (theme.shape == KeyboardKeyShape.ROUND) circleCapHeight else null

        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)) {
            KeyRow(rowFn, theme, shiftActive, capsOn, modStates, onKey, isFnRow = true, fixedHeight = uniformHeight?.times(0.76f), modifier = if (uniformHeight == null) Modifier.weight(0.82f) else Modifier)
            KeyRow(rowNum, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
            KeyRow(rowQ, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
            KeyRow(rowA, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
            KeyRow(rowZ, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)

            Row(
                modifier = (if (uniformHeight == null) Modifier.weight(1f) else Modifier.height(uniformHeight)).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically
            ) {
                KeyCap(VKey("fn", "Fn", 1.0f, tone = KeyTone.MOD), theme, false, false, ModState.OFF, onKey, fixedHeight = uniformHeight)
                KeyCap(VKey("⌃", "ControlLeft", 1.05f, modifierKey = "ctrl", tone = KeyTone.MOD), theme, false, false, modStates["ctrl"] ?: ModState.OFF, onKey, fixedHeight = uniformHeight)
                KeyCap(VKey("⌥", "AltLeft", 1.05f, modifierKey = "alt", tone = KeyTone.MOD), theme, false, false, modStates["alt"] ?: ModState.OFF, onKey, fixedHeight = uniformHeight)
                KeyCap(VKey("⌘", "MetaLeft", 1.35f, modifierKey = "cmd", tone = KeyTone.ACCENT2), theme, false, false, modStates["cmd"] ?: ModState.OFF, onKey, fixedHeight = uniformHeight)
                KeyCap(VKey("", "Space", 5.2f, tone = KeyTone.SPACE, sound = QuestKeySoundKind.SPACE), theme, false, false, ModState.OFF, onKey, fixedHeight = uniformHeight)
                KeyCap(VKey("⌘", "MetaRight", 1.35f, modifierKey = "cmd", tone = KeyTone.ACCENT2), theme, false, false, modStates["cmd"] ?: ModState.OFF, onKey, fixedHeight = uniformHeight)
                KeyCap(VKey("⌥", "AltRight", 1.05f, modifierKey = "alt", tone = KeyTone.MOD), theme, false, false, modStates["alt"] ?: ModState.OFF, onKey, fixedHeight = uniformHeight)

                Row(modifier = Modifier.weight(2.9f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    KeyCap(VKey("◀", "ArrowLeft", 1f, tone = KeyTone.MOD), theme, false, false, ModState.OFF, onKey, fixedHeight = uniformHeight)
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        CompactArrowCap("▲", theme) { onKey(VKey("▲", "ArrowUp")) }
                        CompactArrowCap("▼", theme) { onKey(VKey("▼", "ArrowDown")) }
                    }
                    KeyCap(VKey("▶", "ArrowRight", 1f, tone = KeyTone.MOD), theme, false, false, ModState.OFF, onKey, fixedHeight = uniformHeight)
                }
            }
        }
    }
}

@Composable
private fun Windows104KeyboardLayout(
    theme: DesktopKeyboardTheme,
    shiftActive: Boolean,
    capsOn: Boolean,
    showNumpad: Boolean,
    modStates: Map<String, ModState>,
    onKey: (VKey) -> Unit,
    modifier: Modifier = Modifier
) {
    val mainFn = remember {
        listOf(
            VKey("Esc", "Escape", 1.2f, tone = KeyTone.ACCENT),
            VKey("F1", "F1"), VKey("F2", "F2"), VKey("F3", "F3"), VKey("F4", "F4"),
            VKey("F5", "F5"), VKey("F6", "F6"), VKey("F7", "F7"), VKey("F8", "F8"),
            VKey("F9", "F9"), VKey("F10", "F10"), VKey("F11", "F11"), VKey("F12", "F12")
        )
    }
    val mainNum = remember {
        listOf(
            VKey("`", "Backquote", shiftLabel = "~"),
            VKey("1", "Digit1", shiftLabel = "!"), VKey("2", "Digit2", shiftLabel = "@"),
            VKey("3", "Digit3", shiftLabel = "#"), VKey("4", "Digit4", shiftLabel = "$"),
            VKey("5", "Digit5", shiftLabel = "%"), VKey("6", "Digit6", shiftLabel = "^"),
            VKey("7", "Digit7", shiftLabel = "&"), VKey("8", "Digit8", shiftLabel = "*"),
            VKey("9", "Digit9", shiftLabel = "("), VKey("0", "Digit0", shiftLabel = ")"),
            VKey("-", "Minus", shiftLabel = "_"), VKey("=", "Equal", shiftLabel = "+"),
            VKey("Back", "Backspace", 1.85f, tone = KeyTone.ACCENT2, sound = QuestKeySoundKind.DELETE)
        )
    }
    val mainQ = remember {
        listOf(
            VKey("Tab", "Tab", 1.5f, tone = KeyTone.MOD),
            VKey("Q", "KeyQ"), VKey("W", "KeyW"), VKey("E", "KeyE"), VKey("R", "KeyR"), VKey("T", "KeyT"),
            VKey("Y", "KeyY"), VKey("U", "KeyU"), VKey("I", "KeyI"), VKey("O", "KeyO"), VKey("P", "KeyP"),
            VKey("[", "BracketLeft", shiftLabel = "{"), VKey("]", "BracketRight", shiftLabel = "}"),
            VKey("\\", "Backslash", 1.35f, shiftLabel = "|")
        )
    }
    val mainA = remember {
        listOf(
            VKey("Caps", "CapsLock", 1.75f, tone = KeyTone.MOD),
            VKey("A", "KeyA"), VKey("S", "KeyS"), VKey("D", "KeyD"), VKey("F", "KeyF"), VKey("G", "KeyG"),
            VKey("H", "KeyH"), VKey("J", "KeyJ"), VKey("K", "KeyK"), VKey("L", "KeyL"),
            VKey(";", "Semicolon", shiftLabel = ":"), VKey("'", "Quote", shiftLabel = "\""),
            VKey("Enter", "Enter", 2.1f, tone = KeyTone.ACCENT, sound = QuestKeySoundKind.RETURN)
        )
    }
    val mainZ = remember {
        listOf(
            VKey("Shift", "ShiftLeft", 2.25f, modifierKey = "shift", tone = KeyTone.MOD),
            VKey("Z", "KeyZ"), VKey("X", "KeyX"), VKey("C", "KeyC"), VKey("V", "KeyV"), VKey("B", "KeyB"),
            VKey("N", "KeyN"), VKey("M", "KeyM"),
            VKey(",", "Comma", shiftLabel = "<"), VKey(".", "Period", shiftLabel = ">"),
            VKey("/", "Slash", shiftLabel = "?"),
            VKey("Shift", "ShiftRight", 2.6f, modifierKey = "shift", tone = KeyTone.MOD)
        )
    }
    val mainBot = remember {
        listOf(
            VKey("Ctrl", "ControlLeft", 1.3f, modifierKey = "ctrl", tone = KeyTone.MOD),
            VKey("Win", "MetaLeft", 1.2f, modifierKey = "cmd", tone = KeyTone.ACCENT2),
            VKey("Alt", "AltLeft", 1.2f, modifierKey = "alt", tone = KeyTone.MOD),
            VKey("", "Space", 6.0f, tone = KeyTone.SPACE, sound = QuestKeySoundKind.SPACE),
            VKey("Alt", "AltRight", 1.2f, modifierKey = "alt", tone = KeyTone.MOD),
            VKey("Win", "MetaRight", 1.2f, modifierKey = "cmd", tone = KeyTone.ACCENT2),
            VKey("Menu", "ContextMenu", 1.15f, tone = KeyTone.MOD),
            VKey("Ctrl", "ControlRight", 1.3f, modifierKey = "ctrl", tone = KeyTone.MOD)
        )
    }

    BoxWithConstraints(modifier = modifier) {
        val gap = 4.dp
        val totalUnits = if (showNumpad) 22.4f else 18.2f
        val unitFromWidth = (maxWidth - gap * 20) / totalUnits
        val unitFromHeight = (maxHeight - gap * 5) / 5.85f
        val circleCapHeight = minOf(unitFromWidth, unitFromHeight).coerceAtLeast(22.dp)
        val uniformHeight: Dp? = if (theme.shape == KeyboardKeyShape.ROUND) circleCapHeight else null
        val fnHeight = uniformHeight?.times(0.76f)

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1. Main 61-key block
            Column(
                modifier = Modifier.weight(14.85f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)
            ) {
                KeyRow(mainFn, theme, shiftActive, capsOn, modStates, onKey, isFnRow = true, fixedHeight = fnHeight, modifier = if (uniformHeight == null) Modifier.weight(0.82f) else Modifier)
                KeyRow(mainNum, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                KeyRow(mainQ, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                KeyRow(mainA, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                KeyRow(mainZ, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                KeyRow(mainBot, theme, shiftActive, capsOn, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
            }

            // 2. Navigation & Arrow 13-key block
            Column(
                modifier = Modifier.weight(3.1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)
            ) {
                KeyRow(listOf(VKey("Prt", "PrintScreen", tone = KeyTone.MOD), VKey("Scr", "ScrollLock", tone = KeyTone.MOD), VKey("Pau", "Pause", tone = KeyTone.MOD)), theme, false, false, modStates, onKey, isFnRow = true, fixedHeight = fnHeight, modifier = if (uniformHeight == null) Modifier.weight(0.82f) else Modifier)
                KeyRow(listOf(VKey("Ins", "Insert", tone = KeyTone.MOD), VKey("Hm", "Home", tone = KeyTone.MOD), VKey("PgU", "PageUp", tone = KeyTone.MOD)), theme, false, false, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                KeyRow(listOf(VKey("Del", "ForwardDelete", tone = KeyTone.MOD), VKey("End", "End", tone = KeyTone.MOD), VKey("PgD", "PageDown", tone = KeyTone.MOD)), theme, false, false, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                Spacer(if (uniformHeight == null) Modifier.weight(1f) else Modifier.height(uniformHeight))
                Row(
                    modifier = (if (uniformHeight == null) Modifier.weight(1f) else Modifier.height(uniformHeight)).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    Spacer(Modifier.weight(1f))
                    KeyCap(VKey("▲", "ArrowUp", 1f, tone = KeyTone.MOD), theme, false, false, ModState.OFF, onKey, fixedHeight = uniformHeight)
                    Spacer(Modifier.weight(1f))
                }
                KeyRow(listOf(VKey("◀", "ArrowLeft", tone = KeyTone.MOD), VKey("▼", "ArrowDown", tone = KeyTone.MOD), VKey("▶", "ArrowRight", tone = KeyTone.MOD)), theme, false, false, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
            }

            // 3. Numpad 17-key block with TRUE single 2u-tall '+' and 'Ent' keys!
            if (showNumpad) {
                Column(
                    modifier = Modifier.weight(4.15f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)
                ) {
                    Spacer(if (fnHeight == null) Modifier.weight(0.82f) else Modifier.height(fnHeight))
                    KeyRow(
                        listOf(
                            VKey("Num", "NumLock", tone = KeyTone.MOD),
                            VKey("/", "NumpadDivide", tone = KeyTone.MOD),
                            VKey("*", "NumpadMultiply", tone = KeyTone.MOD),
                            VKey("-", "NumpadSubtract", tone = KeyTone.MOD)
                        ),
                        theme, false, false, modStates, onKey, fixedHeight = uniformHeight,
                        modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier
                    )
                    // Rows 2-3: 7-8-9 / 4-5-6 beside a single 2u-tall '+' key
                    val twoRowMod = if (uniformHeight == null) Modifier.weight(2f) else Modifier.height(uniformHeight * 2 + gap)
                    Row(modifier = twoRowMod.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Column(modifier = Modifier.weight(3f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                            KeyRow(listOf(VKey("7", "Numpad7"), VKey("8", "Numpad8"), VKey("9", "Numpad9")), theme, false, false, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                            KeyRow(listOf(VKey("4", "Numpad4"), VKey("5", "Numpad5"), VKey("6", "Numpad6")), theme, false, false, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                        }
                        KeyCap(
                            key = VKey("+", "NumpadAdd", 1f, tone = KeyTone.ACCENT2),
                            theme = theme,
                            shiftActive = false,
                            capsHighlight = false,
                            modState = ModState.OFF,
                            onKey = onKey,
                            fixedHeight = uniformHeight?.let { it * 2 + gap },
                            forceFillHeight = true
                        )
                    }
                    // Rows 4-5: 1-2-3 / 0-. beside a single 2u-tall 'Ent' key
                    Row(modifier = twoRowMod.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Column(modifier = Modifier.weight(3f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                            KeyRow(listOf(VKey("1", "Numpad1"), VKey("2", "Numpad2"), VKey("3", "Numpad3")), theme, false, false, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                            KeyRow(listOf(VKey("0", "Numpad0", 2f), VKey(".", "NumpadDecimal")), theme, false, false, modStates, onKey, fixedHeight = uniformHeight, modifier = if (uniformHeight == null) Modifier.weight(1f) else Modifier)
                        }
                        KeyCap(
                            key = VKey("Ent", "NumpadEnter", 1f, tone = KeyTone.ACCENT, sound = QuestKeySoundKind.RETURN),
                            theme = theme,
                            shiftActive = false,
                            capsHighlight = false,
                            modState = ModState.OFF,
                            onKey = onKey,
                            fixedHeight = uniformHeight?.let { it * 2 + gap },
                            forceFillHeight = true
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyRow(
    keys: List<VKey>,
    theme: DesktopKeyboardTheme,
    shiftActive: Boolean,
    capsOn: Boolean,
    modStates: Map<String, ModState>,
    onKey: (VKey) -> Unit,
    isFnRow: Boolean = false,
    fixedHeight: Dp? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = (if (fixedHeight != null) modifier.height(fixedHeight) else modifier).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        keys.forEach { k ->
            val modState = k.modifierKey?.let { modStates[it] } ?: ModState.OFF
            KeyCap(k, theme, shiftActive, capsOn && k.code == "CapsLock", modState, onKey, isFnRow = isFnRow, fixedHeight = fixedHeight)
        }
    }
}

@Composable
private fun RowScope.KeyCap(
    key: VKey,
    theme: DesktopKeyboardTheme,
    shiftActive: Boolean,
    capsHighlight: Boolean,
    modState: ModState,
    onKey: (VKey) -> Unit,
    isFnRow: Boolean = false,
    fixedHeight: Dp? = null,
    forceFillHeight: Boolean = false
) {
    val active = modState != ModState.OFF || capsHighlight
    val bg = when {
        modState == ModState.LOCKED || capsHighlight -> theme.accentBg
        modState == ModState.LATCHED -> theme.accent2Bg
        key.tone == KeyTone.ACCENT -> theme.accentBg
        key.tone == KeyTone.ACCENT2 -> theme.accent2Bg
        key.tone == KeyTone.MOD -> theme.modBg
        key.tone == KeyTone.SPACE -> theme.spaceBg
        else -> theme.keyBg
    }
    val fg = when {
        modState == ModState.LOCKED || capsHighlight -> theme.accentFg
        modState == ModState.LATCHED -> theme.accent2Fg
        key.tone == KeyTone.ACCENT -> theme.accentFg
        key.tone == KeyTone.ACCENT2 -> theme.accent2Fg
        key.tone == KeyTone.MOD -> theme.modFg
        key.tone == KeyTone.SPACE -> theme.spaceFg
        else -> theme.keyFg
    }
    val display = if (shiftActive && key.shiftLabel != null) key.shiftLabel
        else if (!shiftActive && key.label.length == 1 && key.label[0].isLetter()) key.label.lowercase()
        else key.label

    val isRound1u = theme.shape == KeyboardKeyShape.ROUND && !isFnRow && !forceFillHeight && key.weight <= 1.05f
    val capShape = if (theme.shape == KeyboardKeyShape.ROUND) CircleShape else RoundedCornerShape(8.dp)
    val borderWidth = if (theme.style == KeyboardKeyStyle.TYPEWRITER) 2.dp else if (active) 1.5.dp else 1.dp

    Box(
        modifier = Modifier
            .weight(key.weight)
            .then(if (fixedHeight != null) Modifier.height(fixedHeight) else Modifier.fillMaxHeight()),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .then(
                    if (isRound1u) {
                        Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true)
                    } else {
                        Modifier.fillMaxSize()
                    }
                )
                .clip(capShape)
                .background(bg)
                .border(borderWidth, if (active) Color(0xFF38BDF8) else theme.keyBorder, capShape)
                .clickable { onKey(key) },
            contentAlignment = Alignment.Center
        ) {
            if (theme.style == KeyboardKeyStyle.MECHANICAL) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 3.dp, end = 3.dp, top = 2.dp, bottom = 4.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.White.copy(alpha = if (theme.isDark) 0.06f else 0.16f))
                )
            }
            Text(
                text = display,
                color = fg,
                fontSize = if (isFnRow) 10.sp else if (display.length > 2) 10.5.sp else 12.5.sp,
                fontWeight = if (active || key.tone == KeyTone.ACCENT) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.CompactArrowCap(
    label: String,
    theme: DesktopKeyboardTheme,
    onClick: () -> Unit
) {
    val shape = if (theme.shape == KeyboardKeyShape.ROUND) CircleShape else RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .clip(shape)
            .background(theme.modBg)
            .border(1.dp, theme.keyBorder, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = theme.modFg, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ThemedHeaderChip(
    label: String,
    selected: Boolean,
    theme: DesktopKeyboardTheme,
    onClick: () -> Unit
) {
    val bg = if (selected) theme.accentBg else if (theme.isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)
    val fg = if (selected) theme.accentFg else if (theme.isDark) Color.White.copy(alpha = 0.85f) else Color(0xFF1F2937)
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun QuickActionChip(label: String, theme: DesktopKeyboardTheme, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(theme.modBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(label, color = theme.modFg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
