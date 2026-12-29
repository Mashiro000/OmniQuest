package com.omniquest.app.appvolume

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.omniquest.app.OmniQuestApplication
import com.omniquest.app.SystemWindowBlur
import com.omniquest.app.configureTranslucentWindow
import com.omniquest.app.rememberSyncedAmbientColor
import com.omniquest.app.ui.VisionTokens
import com.omniquest.app.ui.openToolWindow
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.questui.QuestSeparator
import dev.questui.QuestTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * 独立应用音量弹窗（普通不可调整大小的 Horizon OS 空间窗口）。
 *
 * - 使用独立 `ComponentActivity`（`resizeableActivity="false"`）而非系统悬浮窗，
 *   弹出时不会隐藏空间中的其他窗口，也不需要悬浮窗权限。
 * - 外层圆角与玻璃由 Horizon OS 合成，内部去除高光描边，保持干净的 visionOS 面板样式。
 * - 支持纯键盘控制（↑/↓/←/→/Space/Esc）与无操作自动隐藏。
 */
class AppVolumePopupWindowActivity : ComponentActivity() {

    private data class PopupRowItem(
        val key: String,
        val packageName: String?,
        val label: String,
        val volumePercent: Int,
        val muted: Boolean,
        val isPlaying: Boolean
    )

    private val controller: AppVolumeController
        get() = (application as OmniQuestApplication).container.appVolume

    private val expandedAll = MutableStateFlow(false)
    private val selectedIndex = MutableStateFlow(0)
    private val labelCache = HashMap<String, String>()
    private var autoHideJob: Job? = null
    private var systemPreMuteVolume = 50

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureTranslucentWindow()
        controller.refreshAllOnce()

        setContent {
            val container = remember { (application as OmniQuestApplication).container }
            val appSettings by container.settingsRepository.settingsFlow.collectAsState(
                initial = com.omniquest.core.model.AppSettingsState()
            )
            val ambientColor = rememberSyncedAmbientColor(appSettings)
            SystemWindowBlur(window = window, lowOverheadMode = appSettings.lowOverheadMode)
            OmniQuestSpatialTheme(
                themeMode = appSettings.themeMode,
                glassOpacity = appSettings.glassOpacity,
                blurStrength = appSettings.blurStrength,
                lowOverheadMode = appSettings.lowOverheadMode,
                animationsEnabled = appSettings.animationsEnabled,
                glassSpecularHighlight = appSettings.glassSpecularHighlight,
                sidebarOpacity = appSettings.sidebarOpacity,
                ambientColor = ambientColor
            ) {
                QuestTheme {
                    AppVolumePopupContent(
                        controller = controller,
                        glassAlpha = appSettings.glassOpacity.coerceIn(0.32f, 0.70f),
                        expandedAllFlow = expandedAll,
                        selectedIndexFlow = selectedIndex,
                        resolveLabel = ::resolveAppLabel,
                        onToggleSystemMute = ::toggleSystemMute,
                        onUserInteraction = ::resetAutoHideTimer,
                        onOpenFullMixer = {
                            closePopup()
                            openToolWindow(this, "appvolume")
                        },
                        onDismiss = ::closePopup
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        activeRef = WeakReference(this)
        isPopupVisible = true
        controller.refreshAllOnce()
        resetAutoHideTimer()
    }

    override fun onStop() {
        autoHideJob?.cancel()
        if (activeRef?.get() === this) {
            activeRef = null
            isPopupVisible = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        autoHideJob?.cancel()
        if (activeRef?.get() === this) {
            activeRef = null
            isPopupVisible = false
        }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (handlePopupKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    internal fun handlePopupKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val handledKeys = code == KeyEvent.KEYCODE_DPAD_UP ||
            code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT ||
            code == KeyEvent.KEYCODE_DPAD_RIGHT ||
            code == KeyEvent.KEYCODE_SPACE ||
            code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_DPAD_CENTER ||
            code == KeyEvent.KEYCODE_ESCAPE ||
            code == KeyEvent.KEYCODE_BACK
        if (!handledKeys) return false

        if (event.action == KeyEvent.ACTION_UP) return true
        if (event.action != KeyEvent.ACTION_DOWN) return false

        val rows = buildDisplayRows()
        if (rows.isEmpty()) {
            if (code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BACK) {
                if (event.repeatCount == 0) runOnUiThread { closePopup() }
            }
            return true
        }

        val step = controller.config.value.sliderStep.coerceIn(1, 20)
        when (code) {
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK -> {
                if (event.repeatCount == 0) runOnUiThread { closePopup() }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                val next = if (selectedIndex.value <= 0) rows.lastIndex else selectedIndex.value - 1
                selectedIndex.value = next.coerceIn(0, rows.lastIndex)
                runOnUiThread { resetAutoHideTimer() }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                val next = if (selectedIndex.value >= rows.lastIndex) 0 else selectedIndex.value + 1
                selectedIndex.value = next.coerceIn(0, rows.lastIndex)
                runOnUiThread { resetAutoHideTimer() }
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val idx = selectedIndex.value.coerceIn(0, rows.lastIndex)
                val target = rows[idx]
                val delta = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) step else -step
                val cur = if (target.muted) 0 else target.volumePercent
                val nextVol = (cur + delta).coerceIn(0, 100)
                runOnUiThread {
                    if (target.packageName == null) {
                        controller.setSystemMediaVolume(nextVol)
                    } else {
                        controller.setAppVolume(target.packageName, target.label, nextVol)
                    }
                    resetAutoHideTimer()
                }
            }
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (event.repeatCount == 0) {
                    val idx = selectedIndex.value.coerceIn(0, rows.lastIndex)
                    val target = rows[idx]
                    runOnUiThread {
                        if (target.packageName == null) {
                            toggleSystemMute()
                        } else {
                            controller.toggleAppMute(target.packageName, target.label)
                        }
                        resetAutoHideTimer()
                    }
                }
            }
        }
        return true
    }

    private fun resolveAppLabel(packageName: String): String {
        labelCache[packageName]?.let { return it }
        val resolved = runCatching {
            val info = packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            packageManager.getApplicationLabel(info).toString().takeIf { it.isNotBlank() }
        }.getOrElse {
            @Suppress("DEPRECATION")
            runCatching {
                val info = packageManager.getApplicationInfo(packageName, 0)
                packageManager.getApplicationLabel(info).toString().takeIf { it.isNotBlank() }
            }.getOrNull()
        } ?: packageName
        labelCache[packageName] = resolved
        return resolved
    }

    private fun buildDisplayRows(): List<PopupRowItem> {
        val rt = controller.runtime.value
        val effMap = controller.effectiveVolumes.value

        val playingApps = effMap.values
            .filter { it.isPlaying }
            .sortedBy { resolveAppLabel(it.packageName).lowercase() }

        val allApps = effMap.values
            .sortedWith(
                compareByDescending<EffectiveAppVolume> { it.isPlaying }
                    .thenByDescending { it.players.isNotEmpty() }
                    .thenByDescending { it.pinned }
                    .thenBy { resolveAppLabel(it.packageName).lowercase() }
            )

        val rows = ArrayList<PopupRowItem>()
        if (expandedAll.value) {
            val sysVol = rt.systemMediaVolumePercent
            rows += PopupRowItem(
                key = SYSTEM_ROW_KEY,
                packageName = null,
                label = "系统媒体",
                volumePercent = sysVol,
                muted = sysVol <= 0,
                isPlaying = false
            )
        }

        val visibleApps = if (expandedAll.value) allApps.take(12) else playingApps
        visibleApps.forEach { eff ->
            rows += PopupRowItem(
                key = eff.packageName,
                packageName = eff.packageName,
                label = resolveAppLabel(eff.packageName),
                volumePercent = eff.effectiveVolume,
                muted = eff.effectiveMuted,
                isPlaying = eff.isPlaying
            )
        }
        return rows
    }

    private fun toggleSystemMute() {
        val cur = controller.runtime.value.systemMediaVolumePercent
        if (cur > 0) {
            systemPreMuteVolume = cur.coerceAtLeast(10)
            controller.setSystemMediaVolume(0)
        } else {
            controller.setSystemMediaVolume(systemPreMuteVolume.coerceIn(10, 100))
        }
    }

    private fun resetAutoHideTimer() {
        autoHideJob?.cancel()
        val seconds = controller.config.value.overlayAutoHideSeconds
        if (seconds <= 0) return
        autoHideJob = lifecycleScope.launch {
            delay(seconds.coerceIn(2, 30) * 1000L)
            closePopup()
        }
    }

    internal fun closePopup() {
        autoHideJob?.cancel()
        if (activeRef?.get() === this) {
            activeRef = null
            isPopupVisible = false
        }
        finishAndRemoveTask()
    }

    companion object {
        private const val SYSTEM_ROW_KEY = "__system_media__"

        private val visibility = MutableStateFlow(false)
        internal val popupVisibility: kotlinx.coroutines.flow.StateFlow<Boolean> = visibility
        var isPopupVisible: Boolean
            get() = visibility.value
            private set(value) { visibility.value = value }

        @Volatile
        private var activeRef: WeakReference<AppVolumePopupWindowActivity>? = null

        fun handleGlobalKeyEvent(event: KeyEvent): Boolean {
            if (!isPopupVisible) return false
            return activeRef?.get()?.handlePopupKeyEvent(event) ?: false
        }

        fun toggle(context: Context) {
            val existing = activeRef?.get()
            if (isPopupVisible && existing != null && !existing.isFinishing) {
                existing.runOnUiThread { existing.closePopup() }
            } else {
                show(context)
            }
        }

        fun show(context: Context) {
            val intent = Intent(context, AppVolumePopupWindowActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
            runCatching { context.startActivity(intent) }
        }
    }
}

@Composable
private fun AppVolumePopupContent(
    controller: AppVolumeController,
    glassAlpha: Float,
    expandedAllFlow: MutableStateFlow<Boolean>,
    selectedIndexFlow: MutableStateFlow<Int>,
    resolveLabel: (String) -> String,
    onToggleSystemMute: () -> Unit,
    onUserInteraction: () -> Unit,
    onOpenFullMixer: () -> Unit,
    onDismiss: () -> Unit
) {
    val config by controller.config.collectAsState()
    val runtime by controller.runtime.collectAsState()
    val effectiveMap by controller.effectiveVolumes.collectAsState()
    val expanded by expandedAllFlow.collectAsState()
    val selectedIdx by selectedIndexFlow.collectAsState()

    val playingApps = remember(effectiveMap) {
        effectiveMap.values
            .filter { it.isPlaying }
            .sortedBy { resolveLabel(it.packageName).lowercase() }
    }
    val allApps = remember(effectiveMap) {
        effectiveMap.values
            .sortedWith(
                compareByDescending<EffectiveAppVolume> { it.isPlaying }
                    .thenByDescending { it.players.isNotEmpty() }
                    .thenByDescending { it.pinned }
                    .thenBy { resolveLabel(it.packageName).lowercase() }
            )
    }
    val visibleApps = remember(playingApps, allApps, expanded) {
        if (expanded) allApps.take(12) else playingApps
    }
    val systemOffset = if (expanded) 1 else 0

    val listState = rememberLazyListState()
    LaunchedEffect(selectedIdx, visibleApps.size, expanded) {
        val total = systemOffset + visibleApps.size
        if (total == 0) {
            selectedIndexFlow.value = 0
        } else {
            if (selectedIdx >= total) selectedIndexFlow.value = (total - 1).coerceAtLeast(0)
            val appIdx = selectedIdx - systemOffset
            if (appIdx in visibleApps.indices) {
                listState.animateScrollToItem(appIdx)
            }
        }
    }

    val panelBaseColor = LocalSpatialTokens.current.panelBaseColor
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(panelBaseColor.copy(alpha = glassAlpha))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        onUserInteraction()
                    }
                }
            }
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "应用音量",
                    color = VisionTokens.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = buildString {
                        append(runtime.activeOutputDevice.name)
                        if (playingApps.isNotEmpty()) append(" · ${playingApps.size} 个发声中")
                    },
                    color = VisionTokens.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(role = Role.Button) {
                            expandedAllFlow.value = !expanded
                            onUserInteraction()
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = VisionTokens.TextPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (expanded) "仅看发声" else "展开全部",
                        color = VisionTokens.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(role = Role.Button, onClick = onOpenFullMixer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "打开完整混音台",
                        tint = VisionTokens.TextPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = VisionTokens.TextPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }

        QuestSeparator()

        if (expanded) {
            val sysIcon = if (runtime.activeOutputDevice.isBluetooth || runtime.activeOutputDevice.isWired) {
                Icons.Rounded.Headphones
            } else {
                Icons.Rounded.Speaker
            }
            CompactVolumeOverlayRow(
                packageName = null,
                label = "系统媒体",
                volumePercent = runtime.systemMediaVolumePercent,
                muted = runtime.systemMediaVolumePercent <= 0,
                isPlaying = false,
                highlighted = selectedIdx == 0,
                sliderStep = config.sliderStep,
                fallbackIcon = sysIcon,
                fallbackTint = VisionTokens.TextPrimary,
                onVolumeChange = { vol ->
                    selectedIndexFlow.value = 0
                    controller.setSystemMediaVolume(vol)
                    onUserInteraction()
                },
                onToggleMute = {
                    selectedIndexFlow.value = 0
                    onToggleSystemMute()
                    onUserInteraction()
                }
            )
        }

        if (visibleApps.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "当前暂无正在发声的软件",
                    color = VisionTokens.TextSecondary,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                itemsIndexed(visibleApps, key = { _, item -> item.packageName }) { idx, eff ->
                    val rowIndex = idx + systemOffset
                    val label = remember(eff.packageName) { resolveLabel(eff.packageName) }
                    CompactVolumeOverlayRow(
                        packageName = eff.packageName,
                        label = label,
                        volumePercent = eff.effectiveVolume,
                        muted = eff.effectiveMuted,
                        isPlaying = eff.isPlaying,
                        highlighted = selectedIdx == rowIndex,
                        sliderStep = config.sliderStep,
                        onVolumeChange = { vol ->
                            selectedIndexFlow.value = rowIndex
                            controller.setAppVolume(eff.packageName, label, vol)
                            onUserInteraction()
                        },
                        onToggleMute = {
                            selectedIndexFlow.value = rowIndex
                            controller.toggleAppMute(eff.packageName, label)
                            onUserInteraction()
                        }
                    )
                }
            }
        }

        if (config.enableQuickPanelHint) {
            Text(
                text = "点击图标静音 · ↑↓ 选应用 · ←→ 调音量 · Space 静音 · Esc 关闭",
                color = VisionTokens.TextTertiary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
