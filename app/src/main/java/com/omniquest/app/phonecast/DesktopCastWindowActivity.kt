package com.omniquest.app.phonecast

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewOutlineProvider
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.OmniVisionMenuSurface
import com.omniquest.core.designsystem.VisionPopoverCloseTween
import com.omniquest.core.designsystem.VisionPopoverOpenSpring
import com.omniquest.core.designsystem.visionPopoverOpacity
import com.omniquest.core.designsystem.visionPopoverScale
import dev.questui.QuestActivityIndicator
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class CastDropdownKind { NONE, SETTINGS, CLARITY, AUDIO, INPUT }

/**
 * Independent HorizonOS 2D desktop cast window (slot 0 = main, slot 1 & 2 = side-by-side right windows):
 * - Opens at exact native display/window aspect ratio via setLaunchBounds (ZERO black bars & ZERO stretch!)
 * - Renders through TextureView + HazeState so the borderless top floating pill, hover tooltips,
 *   and OmniFiles-style animated dropdown menus have real live Gaussian blur over the desktop stream
 * - Separates 清晰度 (Clarity, auto-selected from LAN speed) from 分辨率 (Windows / virtual displays)
 */
open class DesktopCastWindowActivity : ComponentActivity() {

    private var castSlot: Int = 0
    private var slotCleanedUp: Boolean = false
    internal var pointerAtTopZone by mutableStateOf(false)
    @Volatile internal var lastHoverNx: Float = 0.5f
    @Volatile internal var lastHoverNy: Float = 0.5f

    companion object {
        const val EXTRA_CAST_SLOT = "cast_slot"
        private val activeWindows = java.util.concurrent.ConcurrentHashMap<Int, java.lang.ref.WeakReference<DesktopCastWindowActivity>>()

        fun closeAll() {
            activeWindows.values.toList().forEach { ref ->
                ref.get()?.let { act ->
                    act.runOnUiThread {
                        if (!act.isFinishing && !act.isDestroyed) {
                            act.finishAndRemoveTask()
                        }
                    }
                }
            }
            activeWindows.clear()
        }

        fun launch(context: Context, hintWidth: Int = 0, hintHeight: Int = 0) =
            launchSlot(context, 0, hintWidth, hintHeight)

        fun launchSlot(context: Context, slot: Int, hintWidth: Int = 0, hintHeight: Int = 0) {
            val normalized = slot.coerceIn(0, 2)
            val state = MacCompanionClient.state.value
            val (srcW, srcH) = resolveTargetAspect(state, normalized, hintWidth, hintHeight)
            val activityClass = pickActivityClass(srcW, srcH)

            val intent = Intent(context, activityClass).apply {
                data = Uri.parse("omniquest-cast://slot/$normalized")
                putExtra(EXTRA_CAST_SLOT, normalized)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                )
                if (normalized > 0) {
                    addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                }
            }
            context.startActivity(intent)
        }

        private fun pickActivityClass(width: Int, height: Int): Class<out DesktopCastWindowActivity> {
            val ratio = (width.toFloat() / height.coerceAtLeast(1).toFloat()).coerceIn(0.3f, 4.0f)
            return when {
                ratio >= 2.80f -> DesktopCastUltrawide32x9::class.java
                ratio >= 2.05f -> DesktopCastUltrawide21x9::class.java
                ratio >= 1.68f -> DesktopCastWide16x9::class.java
                ratio >= 1.52f -> DesktopCastLaptop16x10::class.java
                ratio >= 1.42f -> DesktopCastClassic3x2::class.java
                ratio >= 1.16f -> DesktopCastStandard4x3::class.java
                ratio >= 0.85f -> DesktopCastSquare::class.java
                else -> DesktopCastPortrait::class.java
            }
        }

        private fun resolveTargetAspect(
            state: MacCompanionState,
            slot: Int,
            hintW: Int,
            hintH: Int
        ): Pair<Int, Int> {
            if (hintW > 0 && hintH > 0) return hintW to hintH
            state.activeCasts[slot]?.let { if (it.width > 0 && it.height > 0) return it.width to it.height }
            val dispId = if (slot == 0) state.settings.selectedDisplayId else (state.virtualScreenSlots[slot] ?: 0)
            val disp = (if (dispId > 0) state.displays.firstOrNull { it.id == dispId } else null)
                ?: state.displays.firstOrNull { it.isMain }
                ?: state.displays.firstOrNull()
            if (disp != null && disp.physicalWidth > 0 && disp.physicalHeight > 0) {
                return disp.physicalWidth to disp.physicalHeight
            }
            return 16 to 9
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val cfg = MacCompanionClient.state.value.settings
        if (!cfg.viewOnly) {
            val isRightClickKey = event.keyCode == KeyEvent.KEYCODE_BUTTON_B ||
                event.keyCode == KeyEvent.KEYCODE_BACK
            val isLeftClickKey = event.keyCode == KeyEvent.KEYCODE_BUTTON_A
            if (isRightClickKey || isLeftClickKey) {
                if (event.repeatCount == 0) {
                    val btn = if (isRightClickKey) 1 else 0
                    val action = when (event.action) {
                        KeyEvent.ACTION_DOWN -> "down"
                        KeyEvent.ACTION_UP -> "up"
                        else -> null
                    }
                    if (action != null) {
                        MacCompanionClient.sendPointer(
                            action = action,
                            x = lastHoverNx,
                            y = lastHoverNy,
                            button = btn,
                            relative = cfg.trackpadMode,
                            slot = castSlot
                        )
                    }
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun cleanupSlotOnce() {
        if (slotCleanedUp) return
        slotCleanedUp = true
        activeWindows.remove(castSlot)
        if (castSlot == 0) {
            DesktopKeyboardWindowActivity.closeIfOpen()
            MacCompanionClient.stopDesktopCast(0)
        } else {
            MacCompanionClient.closeSubScreen(castSlot)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setTranslucent(true)
        window.setFormat(PixelFormat.TRANSLUCENT)
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        MacCompanionClient.ensureInit(this)
        castSlot = intent?.getIntExtra(EXTRA_CAST_SLOT, 0)?.coerceIn(0, 2) ?: 0
        activeWindows[castSlot] = java.lang.ref.WeakReference(this)
        setContent {
            DesktopCastWindowContent(
                slot = castSlot,
                onClose = {
                    cleanupSlotOnce()
                    finishAndRemoveTask()
                }
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) {
            cleanupSlotOnce()
        }
    }
}

@Composable
private fun DesktopCastWindowContent(
    slot: Int,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val state by MacCompanionClient.state.collectAsState()
    val keyboardOpen by DesktopKeyboardWindowActivity.isOpen.collectAsState()
    val cast = state.activeCasts[slot]
    val cfg = state.settings
    val isMac = state.connectedOs.equals("macos", ignoreCase = true)
    val opaqueSurfaceColor = Color(0xFF1C212A)

    var rightClickMode by remember { mutableStateOf(false) }
    var powerSave30 by remember(slot) { mutableStateOf(false) }
    var openMenu by remember { mutableStateOf(CastDropdownKind.NONE) }
    var hoveredTip by remember { mutableStateOf<String?>(null) }

    val triggerHoverSource = remember { MutableInteractionSource() }
    val hoveringTrigger by triggerHoverSource.collectIsHoveredAsState()
    val barHoverSource = remember { MutableInteractionSource() }
    val hoveringBar by barHoverSource.collectIsHoveredAsState()
    var barVisible by remember { mutableStateOf(false) }
    var revealNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(hoveringTrigger, hoveringBar, openMenu, revealNonce) {
        if (hoveringTrigger || hoveringBar || openMenu != CastDropdownKind.NONE) {
            barVisible = true
        } else if (barVisible) {
            delay(2200L)
            barVisible = false
            hoveredTip = null
        }
    }

    var liveFps by remember { mutableIntStateOf(0) }
    var liveMbps by remember { mutableFloatStateOf(0f) }
    var streamW by remember { mutableIntStateOf(cast?.width ?: 1920) }
    var streamH by remember { mutableIntStateOf(cast?.height ?: 1200) }
    var activeCodec by remember { mutableStateOf(cast?.codec ?: cfg.codec) }
    var hasFirstFrame by remember { mutableStateOf(false) }
    var statusLabel by remember { mutableStateOf(if (slot > 0) "正在连接扩展屏 $slot…" else "正在连接电脑画面流…") }

    LaunchedEffect(state.connected, slot) {
        if (state.connected && state.activeCasts[slot] == null && !state.startingCast) {
            if (slot == 0) {
                MacCompanionClient.startDesktopCast(slot = 0)
            } else {
                val dispId = state.virtualScreenSlots[slot]
                if (dispId != null && dispId > 0) {
                    MacCompanionClient.startDesktopCast(slot = slot, displayIdOverride = dispId)
                }
            }
        }
    }

    val screenShape = RoundedCornerShape(cfg.screenCornerDp.coerceIn(0, 48).dp)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .clip(screenShape),
        contentAlignment = Alignment.Center
    ) {
        val parentW = maxWidth
        val parentH = maxHeight

        // Single Mac window: dynamically resize remote Mac window to follow Quest window resize
        val activeWindowId = if (slot == 0) (cast?.windowId ?: 0) else 0
        var lastRequestedSize by remember(activeWindowId) { mutableStateOf<Pair<Int, Int>?>(null) }
        LaunchedEffect(activeWindowId, parentW, parentH) {
            if (activeWindowId <= 0) return@LaunchedEffect
            delay(420L)
            val targetW = parentW.value.roundToInt().coerceIn(480, 2560)
            val targetH = parentH.value.roundToInt().coerceIn(320, 1600)
            val prev = lastRequestedSize
            if (prev == null || abs(prev.first - targetW) >= 48 || abs(prev.second - targetH) >= 48) {
                if (prev != null) {
                    MacCompanionClient.resizeRemoteWindow(activeWindowId, targetW, targetH)
                }
                lastRequestedSize = targetW to targetH
            }
        }

        // 1. Hardware compositor SurfaceView (full native decoded 2K/4K resolution, razor-sharp text!)
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CastVideoSurface(
                slot = slot,
                cast = cast,
                cornerDp = cfg.screenCornerDp.coerceIn(0, 48),
                rightClickMode = rightClickMode,
                onClearRightClick = { rightClickMode = false },
                onSurfaceTap = {
                    if (barVisible || openMenu != CastDropdownKind.NONE) {
                        barVisible = false
                        openMenu = CastDropdownKind.NONE
                        hoveredTip = null
                    }
                },
                onStats = { w, h, fps, mbps, codec, first, st ->
                    streamW = w
                    streamH = h
                    liveFps = fps
                    liveMbps = mbps
                    activeCodec = codec
                    hasFirstFrame = first
                    statusLabel = st
                }
            )
        }

        // Optional compact floating HUD in bottom-left (solid opaque, borderless)
        if (cfg.showStatsHud && hasFirstFrame) {
            Text(
                text = "${streamW}×${streamH} · ${liveFps} FPS · ${activeCodec.uppercase()} · ${String.format("%.1f", liveMbps)} Mbps · ${state.rttMs}ms",
                color = Color.White.copy(alpha = 0.90f),
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .clip(CircleShape)
                    .background(opaqueSurfaceColor)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        // 2. OmniFiles-identical animated frosted glass dropdown menu
        CastAnimatedDropdownHost(
            openMenu = openMenu,
            isMac = isMac,
            lanMbps = state.lanLinkSpeedMbps,
            onDismiss = { openMenu = CastDropdownKind.NONE },
            activeWindowId = activeWindowId,
            cfg = cfg,
            streamW = streamW,
            streamH = streamH,
            liveFps = liveFps,
            activeCodec = activeCodec,
            rttMs = state.rttMs,
            rightClickMode = rightClickMode,
            onToggleRightClick = { rightClickMode = !rightClickMode }
        )

        // 3. In-window top hover auto-expanding borderless Gaussian-blur icon-only capsule
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            if (!barVisible) {
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .width(88.dp)
                        .height(22.dp)
                        .hoverable(triggerHoverSource)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            barVisible = true
                            revealNonce++
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 52.dp, height = 5.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.58f))
                    )
                }
            }

            AnimatedVisibility(
                visible = barVisible,
                enter = slideInVertically(tween(180)) { -it } + fadeIn(tween(160)),
                exit = slideOutVertically(tween(160)) { -it } + fadeOut(tween(140))
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 10.dp)
                ) {
                    // Solid opaque borderless top control pill (zero blur)
                    Row(
                        modifier = Modifier
                            .shadow(14.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
                            .clip(CircleShape)
                            .background(opaqueSurfaceColor)
                            .hoverable(barHoverSource)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (slot == 0) {
                            TopPillIconButton(
                                icon = Icons.Rounded.Settings,
                                tip = "更多设置",
                                active = openMenu == CastDropdownKind.SETTINGS,
                                onHoverChange = { h -> hoveredTip = if (h) "更多设置" else null },
                                onClick = {
                                    openMenu = if (openMenu == CastDropdownKind.SETTINGS) CastDropdownKind.NONE else CastDropdownKind.SETTINGS
                                }
                            )
                            TopPillIconButton(
                                icon = Icons.Rounded.Keyboard,
                                tip = if (keyboardOpen) "关闭虚拟键盘" else "打开虚拟键盘",
                                active = keyboardOpen,
                                enabled = !cfg.viewOnly,
                                onHoverChange = { h -> hoveredTip = if (h) (if (keyboardOpen) "关闭虚拟键盘" else "打开虚拟键盘") else null },
                                onClick = { DesktopKeyboardWindowActivity.toggle(context) }
                            )
                            val audioTip = when (cfg.audioMode) {
                                "headset" -> "音量 ${cfg.playbackVolume}% · 仅头显"
                                "both" -> "音量 ${cfg.playbackVolume}% · 电脑与头显同时"
                                else -> "声音：仅电脑播放"
                            }
                            TopPillIconButton(
                                icon = if (cfg.audioMode == "computer" || cfg.playbackVolume == 0) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                tip = audioTip,
                                active = openMenu == CastDropdownKind.AUDIO || (cfg.audioMode != "computer" && cfg.playbackVolume > 0),
                                onHoverChange = { h -> hoveredTip = if (h) audioTip else null },
                                onClick = {
                                    openMenu = if (openMenu == CastDropdownKind.AUDIO) CastDropdownKind.NONE else CastDropdownKind.AUDIO
                                }
                            )
                            val inputTip = when {
                                cfg.viewOnly -> "输入模式：仅观看（防误触）"
                                cfg.trackpadMode -> "输入模式：触控板相对拖动"
                                else -> "输入模式：手势 / 控制器直点"
                            }
                            TopPillIconButton(
                                icon = if (cfg.viewOnly) Icons.Rounded.Visibility else if (cfg.trackpadMode) Icons.Rounded.Mouse else Icons.Rounded.TouchApp,
                                tip = inputTip,
                                active = openMenu == CastDropdownKind.INPUT || cfg.trackpadMode || cfg.viewOnly,
                                onHoverChange = { h -> hoveredTip = if (h) inputTip else null },
                                onClick = {
                                    openMenu = if (openMenu == CastDropdownKind.INPUT) CastDropdownKind.NONE else CastDropdownKind.INPUT
                                }
                            )
                            val clarityTip = if (isMac) {
                                if (cfg.resolutionPreset == "auto") {
                                    "清晰度：自动（${cfg.autoClarityLabel(state.lanLinkSpeedMbps, state.rttMs)}）"
                                } else {
                                    "清晰度 · ${streamW}×${streamH} · ${liveFps} FPS"
                                }
                            } else {
                                "分辨率与清晰度 · ${streamW}×${streamH} · ${liveFps} FPS"
                            }
                            TopPillIconButton(
                                icon = Icons.Rounded.HighQuality,
                                tip = clarityTip,
                                active = openMenu == CastDropdownKind.CLARITY,
                                onHoverChange = { h -> hoveredTip = if (h) clarityTip else null },
                                onClick = {
                                    openMenu = if (openMenu == CastDropdownKind.CLARITY) CastDropdownKind.NONE else CastDropdownKind.CLARITY
                                }
                            )
                            val subCount = state.virtualScreenSlots.size
                            val addTip = if (subCount >= 2) "已达上限（最多 2 个扩展屏）" else "右侧新建扩展屏 ($subCount/2)"
                            TopPillIconButton(
                                icon = Icons.Rounded.Add,
                                tip = addTip,
                                active = subCount > 0,
                                enabled = state.canCastDesktop && subCount < 2 && !state.creatingSubScreen,
                                onHoverChange = { h -> hoveredTip = if (h) addTip else null },
                                onClick = {
                                    openMenu = CastDropdownKind.NONE
                                    MacCompanionClient.createVirtualSubScreen()
                                }
                            )
                            TopPillIconButton(
                                icon = Icons.Rounded.Close,
                                tip = "断开并关闭",
                                destructive = true,
                                onHoverChange = { h -> hoveredTip = if (h) "断开并关闭" else null },
                                onClick = onClose
                            )
                        } else {
                            val fpsTip = if (powerSave30) "当前省流 30 FPS（点击切满帧）" else "当前满帧 ${liveFps} FPS（点击省流 30）"
                            TopPillIconButton(
                                icon = Icons.Rounded.Speed,
                                tip = fpsTip,
                                active = powerSave30,
                                onHoverChange = { h -> hoveredTip = if (h) fpsTip else null },
                                onClick = {
                                    val next = !powerSave30
                                    powerSave30 = next
                                    MacCompanionClient.startDesktopCast(
                                        slot = slot,
                                        displayIdOverride = cast?.displayId ?: state.virtualScreenSlots[slot],
                                        fpsOverride = if (next) 30 else cfg.fps
                                    )
                                }
                            )
                            val rcTip = if (rightClickMode) "右键模式：开" else "点击开启下一次右键"
                            TopPillIconButton(
                                icon = Icons.Rounded.Mouse,
                                tip = rcTip,
                                active = rightClickMode,
                                onHoverChange = { h -> hoveredTip = if (h) rcTip else null },
                                onClick = { rightClickMode = !rightClickMode }
                            )
                            val resTip = "扩展屏 $slot · ${streamW}×${streamH} · ${liveFps} FPS"
                            TopPillIconButton(
                                icon = Icons.Rounded.AspectRatio,
                                tip = resTip,
                                active = false,
                                onHoverChange = { h -> hoveredTip = if (h) resTip else null },
                                onClick = {}
                            )
                            TopPillIconButton(
                                icon = Icons.Rounded.Close,
                                tip = "关闭并销毁扩展屏 $slot",
                                destructive = true,
                                onHoverChange = { h -> hoveredTip = if (h) "关闭并销毁扩展屏 $slot" else null },
                                onClick = onClose
                            )
                        }
                    }

                    // Solid opaque borderless hover Tooltip right below the capsule
                    AnimatedVisibility(
                        visible = hoveredTip != null && openMenu == CastDropdownKind.NONE,
                        enter = fadeIn(tween(110)),
                        exit = fadeOut(tween(90))
                    ) {
                        Text(
                            text = hoveredTip.orEmpty(),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(opaqueSurfaceColor)
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopPillIconButton(
    icon: ImageVector,
    tip: String,
    active: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onHoverChange: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onHoverChange(hovered) }

    val bg by animateColorAsState(
        targetValue = when {
            destructive && hovered -> Color(0xFFFF4D4F)
            destructive -> Color(0xFFE53935)
            active -> Color(0x5538BDF8)
            hovered -> Color.White.copy(alpha = 0.22f)
            else -> Color.White.copy(alpha = 0.08f)
        },
        label = "TopPillBg"
    )
    val fg = when {
        !enabled -> Color.White.copy(alpha = 0.32f)
        destructive -> Color.White
        active -> Color(0xFF7DD3FC)
        else -> Color.White.copy(alpha = 0.94f)
    }

    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(bg)
            .hoverable(source)
            .clickable(enabled = enabled, interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = tip, tint = fg, modifier = Modifier.size(20.dp))
    }
}

/**
 * Animated glass dropdown panel 100% identical to OmniFiles (real HazeState Gaussian blur +
 * VisionPopoverOpenSpring / VisionPopoverCloseTween + OmniVisionMenuSurface).
 */
@Composable
private fun CastAnimatedDropdownHost(
    openMenu: CastDropdownKind,
    isMac: Boolean,
    lanMbps: Int,
    onDismiss: () -> Unit,
    activeWindowId: Int,
    cfg: DesktopCastSettings,
    streamW: Int,
    streamH: Int,
    liveFps: Int,
    activeCodec: String,
    rttMs: Int,
    rightClickMode: Boolean,
    onToggleRightClick: () -> Unit
) {
    val context = LocalContext.current
    var lastMenu by remember { mutableStateOf(openMenu) }
    if (openMenu != CastDropdownKind.NONE) lastMenu = openMenu

    var mounted by remember { mutableStateOf(openMenu != CastDropdownKind.NONE) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(openMenu) {
        if (openMenu != CastDropdownKind.NONE) {
            mounted = true
            progress.snapTo(0f)
            progress.animateTo(1f, VisionPopoverOpenSpring)
        } else if (mounted) {
            progress.animateTo(0f, VisionPopoverCloseTween)
            mounted = false
        }
    }

    if (!mounted || lastMenu == CastDropdownKind.NONE) return

    val alpha = visionPopoverOpacity(progress.value)
    val scale = visionPopoverScale(progress.value)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .padding(top = 68.dp)
                .graphicsLayer {
                    this.alpha = alpha
                    this.scaleX = scale
                    this.scaleY = scale
                    this.transformOrigin = TransformOrigin(0.5f, 0f)
                }
        ) {
            OmniVisionMenuSurface(
                hazeState = null,
                drawOwnBackdrop = false,
                drawOwnHaze = false,
                modifier = Modifier
                    .width(292.dp)
                    .shadow(18.dp, RoundedCornerShape(26.dp))
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color(0xFF1C212A)),
                hazeAlpha = 1f,
                maxHeight = 460.dp
            ) {
                when (lastMenu) {
                    CastDropdownKind.SETTINGS -> {
                        if (activeWindowId > 0) {
                            OmniVisionMenuRow(
                                label = "切回整屏桌面",
                                leadingIcon = Icons.Rounded.Computer,
                                onClick = {
                                    MacCompanionClient.startDesktopCast(slot = 0, windowId = 0)
                                    onDismiss()
                                }
                            )
                            OmniVisionMenuDivider()
                        }
                        OmniVisionMenuRow(
                            label = "手势与控制器",
                            subtitle = if (!cfg.viewOnly) "已开启 · 允许手势/手柄操控电脑" else "已关闭 · 当前为纯投屏观看模式",
                            leadingIcon = Icons.Rounded.TouchApp,
                            checkmarkSlot = true,
                            checked = !cfg.viewOnly,
                            onClick = {
                                val nextViewOnly = !cfg.viewOnly
                                if (nextViewOnly) DesktopKeyboardWindowActivity.closeIfOpen()
                                MacCompanionClient.updateSettings { it.copy(viewOnly = nextViewOnly) }
                            }
                        )
                        OmniVisionMenuRow(
                            label = "电脑输入（UHID 跨屏鼠标）",
                            subtitle = if (cfg.pcInputToQuest) {
                                val edgeLabel = when (cfg.pcInputEdge) {
                                    "any" -> "四边任意边缘"
                                    "left" -> "左边缘"
                                    "top" -> "顶边缘"
                                    "bottom" -> "底边缘"
                                    else -> "右边缘"
                                }
                                "已开启 · 鼠标滑出电脑${edgeLabel}进入头显"
                            } else "开启后可将电脑鼠标滑入头显并显示原生 3D 光标",
                            leadingIcon = Icons.Rounded.Mouse,
                            checkmarkSlot = true,
                            checked = cfg.pcInputToQuest,
                            onClick = {
                                MacCompanionClient.setPcInput(!cfg.pcInputToQuest)
                            }
                        )
                        if (cfg.pcInputToQuest) {
                            val edgeName = when (cfg.pcInputEdge) {
                                "any" -> "四边任意滑出"
                                "left" -> "左边缘"
                                "top" -> "顶边缘"
                                "bottom" -> "底边缘"
                                else -> "右边缘"
                            }
                            OmniVisionMenuRow(
                                label = "跨屏边界（当前：$edgeName）",
                                subtitle = "点击切换 四边任意 / 右 / 左 / 顶 / 底",
                                onClick = {
                                    val order = listOf("any", "right", "left", "top", "bottom")
                                    val next = order[(order.indexOf(cfg.pcInputEdge) + 1) % order.size]
                                    MacCompanionClient.setPcInput(true, next)
                                }
                            )
                        }
                        OmniVisionMenuDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "屏幕圆角",
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${cfg.screenCornerDp} dp",
                                    color = Color.White.copy(alpha = 0.68f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            QuestSlider(
                                value = cfg.screenCornerDp.toFloat(),
                                onValueChange = { v ->
                                    MacCompanionClient.updateSettings { it.copy(screenCornerDp = v.toInt().coerceIn(0, 48)) }
                                },
                                valueRange = 0f..48f,
                                size = QuestSliderSize.Small,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        OmniVisionMenuDivider()
                        OmniVisionMenuRow(
                            label = "帧率上限（当前 ${cfg.fps} FPS）",
                            subtitle = "点击循环切换 30 / 60 / 90 / 120 FPS",
                            leadingIcon = Icons.Rounded.Speed,
                            onClick = {
                                val order = listOf(30, 60, 90, 120)
                                val next = order[(order.indexOf(cfg.fps) + 1) % order.size]
                                MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(fps = next) }
                            }
                        )
                        OmniVisionMenuRow(
                            label = "编码器（当前 ${activeCodec.uppercase()}）",
                            subtitle = "点击切换 H.265 / H.264",
                            leadingIcon = Icons.Rounded.HighQuality,
                            onClick = {
                                val next = if (cfg.codec == "hevc") "h264" else "hevc"
                                MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(codec = next) }
                            }
                        )
                        OmniVisionMenuRow(
                            label = "显示电脑鼠标光标",
                            leadingIcon = Icons.Rounded.Mouse,
                            checkmarkSlot = true,
                            checked = cfg.showCursor,
                            onClick = {
                                MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(showCursor = !it.showCursor) }
                            }
                        )
                        OmniVisionMenuRow(
                            label = "显示性能统计浮标",
                            subtitle = "${streamW}×${streamH} · ${liveFps} FPS · ${rttMs}ms",
                            leadingIcon = Icons.Rounded.Visibility,
                            checkmarkSlot = true,
                            checked = cfg.showStatsHud,
                            onClick = {
                                MacCompanionClient.updateSettings { it.copy(showStatsHud = !it.showStatsHud) }
                            }
                        )
                        OmniVisionMenuDivider()
                        OmniVisionMenuRow(
                            label = "发送剪贴板到电脑",
                            leadingIcon = Icons.Rounded.ContentCopy,
                            onClick = {
                                MacCompanionClient.pushClipboardToDesktop(context)
                                onDismiss()
                            }
                        )
                        OmniVisionMenuRow(
                            label = "从电脑拉取剪贴板",
                            leadingIcon = Icons.Rounded.ContentCopy,
                            onClick = {
                                MacCompanionClient.pullClipboardFromDesktop()
                                onDismiss()
                            }
                        )
                    }

                    CastDropdownKind.INPUT -> {
                        OmniVisionMenuRow(
                            label = "手势与控制器",
                            subtitle = if (!cfg.viewOnly) "已开启 · 允许手柄与手势点击控制" else "已关闭 · 纯投屏模式（不可操控）",
                            leadingIcon = Icons.Rounded.TouchApp,
                            checkmarkSlot = true,
                            checked = !cfg.viewOnly,
                            onClick = {
                                val nextViewOnly = !cfg.viewOnly
                                if (nextViewOnly) DesktopKeyboardWindowActivity.closeIfOpen()
                                MacCompanionClient.updateSettings { it.copy(viewOnly = nextViewOnly) }
                            }
                        )
                        OmniVisionMenuDivider()
                        OmniVisionMenuRow(
                            label = "直接点击模式",
                            checkmarkSlot = true,
                            checked = !cfg.viewOnly && !cfg.trackpadMode,
                            enabled = !cfg.viewOnly,
                            onClick = {
                                MacCompanionClient.updateSettings { it.copy(viewOnly = false, trackpadMode = false) }
                                onDismiss()
                            }
                        )
                        OmniVisionMenuRow(
                            label = "触控板相对拖动",
                            checkmarkSlot = true,
                            checked = !cfg.viewOnly && cfg.trackpadMode,
                            enabled = !cfg.viewOnly,
                            onClick = {
                                MacCompanionClient.updateSettings { it.copy(viewOnly = false, trackpadMode = true) }
                                onDismiss()
                            }
                        )
                        OmniVisionMenuDivider()
                        OmniVisionMenuRow(
                            label = if (rightClickMode) "关闭下一次右键" else "下一次点击作为右键",
                            leadingIcon = Icons.Rounded.Mouse,
                            checkmarkSlot = true,
                            checked = rightClickMode,
                            enabled = !cfg.viewOnly,
                            onClick = {
                                onToggleRightClick()
                                onDismiss()
                            }
                        )
                    }

                    CastDropdownKind.CLARITY -> {
                        if (isMac) {
                            // macOS: Clarity (清晰度) options — never conflated with physical display resolution!
                            OmniVisionMenuRow(
                                label = "自动清晰度（推荐）",
                                subtitle = cfg.autoClarityLabel(lanMbps, rttMs),
                                checkmarkSlot = true,
                                checked = cfg.resolutionPreset == "auto",
                                onClick = {
                                    MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(resolutionPreset = "auto") }
                                    onDismiss()
                                }
                            )
                            val macTiers = listOf(
                                Triple("native", "原画超清", 32),
                                Triple("4k", "4K 超清", 28),
                                Triple("1440p", "2K 高清", 20),
                                Triple("1080p", "1080p 标清", 14),
                                Triple("720p", "720p 流畅", 8)
                            )
                            macTiers.forEach { (key, label, mbps) ->
                                OmniVisionMenuRow(
                                    label = label,
                                    checkmarkSlot = true,
                                    checked = cfg.resolutionPreset == key,
                                    onClick = {
                                        MacCompanionClient.updateSettings(restartCastIfActive = true) {
                                            it.copy(resolutionPreset = key, bitrateMbps = mbps)
                                        }
                                        onDismiss()
                                    }
                                )
                            }
                        } else {
                            // Windows: Resolution + independent Clarity (bitrate)
                            OmniVisionMenuRow(
                                label = "自动清晰度（推荐）",
                                subtitle = cfg.autoClarityLabel(lanMbps, rttMs),
                                checkmarkSlot = true,
                                checked = cfg.resolutionPreset == "auto",
                                onClick = {
                                    MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(resolutionPreset = "auto") }
                                    onDismiss()
                                }
                            )
                            val winResolutions = listOf(
                                "native" to "原生分辨率",
                                "4k" to "分辨率 · 4K (3840×2160)",
                                "1440p" to "分辨率 · 2K (2560×1440)",
                                "1080p" to "分辨率 · 1080p (1920×1080)",
                                "720p" to "分辨率 · 720p (1280×720)",
                                "custom" to "自定义分辨率 (${cfg.customWidth}×${cfg.customHeight})"
                            )
                            winResolutions.forEach { (key, label) ->
                                OmniVisionMenuRow(
                                    label = label,
                                    checkmarkSlot = true,
                                    checked = cfg.resolutionPreset == key,
                                    onClick = {
                                        MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(resolutionPreset = key) }
                                        onDismiss()
                                    }
                                )
                            }
                            OmniVisionMenuDivider()
                            OmniVisionMenuRow(
                                label = "画质码率（当前 ${cfg.bitrateMbps} Mbps）",
                                subtitle = "点击切换 10 / 16 / 24 / 34 Mbps",
                                onClick = {
                                    val tiers = listOf(10, 16, 24, 34)
                                    val next = tiers.firstOrNull { it > cfg.bitrateMbps } ?: tiers.first()
                                    MacCompanionClient.updateSettings(restartCastIfActive = true) { it.copy(bitrateMbps = next) }
                                }
                            )
                        }
                    }

                    CastDropdownKind.AUDIO -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "头显播放音量",
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${cfg.playbackVolume}%",
                                    color = Color.White.copy(alpha = 0.68f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            QuestSlider(
                                value = cfg.playbackVolume.toFloat(),
                                onValueChange = { v ->
                                    MacCompanionClient.updateSettings { it.copy(playbackVolume = v.toInt().coerceIn(0, 100)) }
                                },
                                valueRange = 0f..100f,
                                size = QuestSliderSize.Small,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        OmniVisionMenuDivider()
                        val modes = listOf(
                            "headset" to "仅在头显播放（默认）",
                            "both" to "电脑与头显同时播放",
                            "computer" to "仅在电脑播放"
                        )
                        modes.forEach { (key, label) ->
                            OmniVisionMenuRow(
                                label = label,
                                checkmarkSlot = true,
                                checked = cfg.audioMode == key,
                                onClick = {
                                    MacCompanionClient.updateAudioMode(key)
                                    onDismiss()
                                }
                            )
                        }
                        OmniVisionMenuDivider()
                        val micActive = MacCompanionClient.state.collectAsState().value.micUploadActive
                        val micDev = MacCompanionClient.state.collectAsState().value.micOutputDevice
                        val castMicPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                            contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
                        ) { granted ->
                            if (granted) MacCompanionClient.startMicUpload(context)
                        }
                        OmniVisionMenuRow(
                            label = "将头显用作电脑麦克风",
                            subtitle = if (micActive) {
                                if (micDev.isNotBlank()) "已连接 → $micDev" else "正在实时传输头显麦克风"
                            } else "开启后可作为电脑通话/录音麦克风（带回声消除）",
                            leadingIcon = Icons.Rounded.Mic,
                            checkmarkSlot = true,
                            checked = micActive,
                            onClick = {
                                if (micActive) {
                                    MacCompanionClient.stopMicUpload()
                                } else if (QuestMicStreamer.hasRecordPermission(context)) {
                                    MacCompanionClient.startMicUpload(context)
                                } else {
                                    castMicPermLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        )
                    }

                    CastDropdownKind.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun CastVideoSurface(
    slot: Int,
    cast: ActiveDesktopCast?,
    cornerDp: Int,
    rightClickMode: Boolean,
    onClearRightClick: () -> Unit,
    onSurfaceTap: () -> Unit,
    onStats: (w: Int, h: Int, fps: Int, mbps: Float, codec: String, hasFirstFrame: Boolean, status: String) -> Unit
) {
    val state by MacCompanionClient.state.collectAsState()
    var activeSurface by remember { mutableStateOf<Surface?>(null) }
    var surfaceHolderRef by remember { mutableStateOf<SurfaceHolder?>(null) }
    var hasFirstFrame by remember { mutableStateOf(false) }
    var streamStatus by remember { mutableStateOf(if (slot > 0) "正在连接扩展屏 $slot…" else "正在连接电脑画面流…") }
    var streamError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(cast?.host, cast?.streamPort, activeSurface, slot) {
        val currentCast = cast
        val surface = activeSurface
        val running = AtomicBoolean(true)
        val bytesWindow = AtomicLong(0L)
        var workerThread: Thread? = null
        var activeSocket: Socket? = null

        if (currentCast != null && surface != null && surface.isValid) {
            var curW = currentCast.width
            var curH = currentCast.height
            var curCodec = currentCast.codec
            hasFirstFrame = false
            streamError = null
            streamStatus = "正在建立视频流…"
            onStats(curW, curH, 0, 0f, curCodec, false, streamStatus)

            workerThread = Thread({
                var codec: MediaCodec? = null
                var drainThread: Thread? = null
                var audioTrack: AudioTrack? = null
                var lastVolume = -1
                try {
                    val creds = MacCompanionClient.currentAuthCredentials()
                        ?: throw IllegalStateException("未找到有效配对凭证")

                    val sock = Socket()
                    sock.connect(InetSocketAddress(currentCast.host, currentCast.streamPort), 5_000)
                    sock.tcpNoDelay = true
                    sock.receiveBufferSize = 512 * 1024
                    activeSocket = sock

                    val writer = OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8)
                    val authLine = JSONObject()
                        .put("type", "stream_auth")
                        .put("deviceId", creds.first)
                        .put("token", creds.second)
                        .toString() + "\n"
                    writer.write(authLine)
                    writer.flush()

                    val buffered = BufferedInputStream(sock.getInputStream(), 512 * 1024)
                    val readyLine = readAsciiLine(buffered)
                        ?: throw IllegalStateException("电脑端关闭了视频流连接")
                    val readyObj = JSONObject(readyLine)
                    if (readyObj.optString("type") != "stream_ready") {
                        throw IllegalStateException("视频流握手失败")
                    }
                    curW = readyObj.optInt("width", currentCast.width).coerceAtLeast(320)
                    curH = readyObj.optInt("height", currentCast.height).coerceAtLeast(240)
                    curCodec = readyObj.optString("codec", currentCast.codec).lowercase()
                    val sampleRate = readyObj.optInt("sampleRate", 48000)
                    // Lock SurfaceView buffer to exact full native decoded pixel resolution (razor-sharp on Quest 3!)
                    surfaceHolderRef?.let { h ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            runCatching { h.setFixedSize(curW, curH) }
                        }
                    }
                    streamStatus = "等待关键帧…"
                    onStats(curW, curH, 0, 0f, curCodec, false, streamStatus)

                    val mimeType = if (curCodec == "hevc") MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
                    val targetRate = MacCompanionClient.state.value.settings.fps.coerceIn(60, 120)
                    val format = MediaFormat.createVideoFormat(mimeType, curW, curH).apply {
                        setInteger(MediaFormat.KEY_PRIORITY, 0)
                        setInteger(MediaFormat.KEY_OPERATING_RATE, targetRate)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        runCatching { surface.setFrameRate(targetRate.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
                    }
                    val decoder = MediaCodec.createDecoderByType(mimeType)
                    decoder.configure(format, surface, null, 0)
                    decoder.start()
                    codec = decoder

                    if (slot == 0) {
                        val minBuf = AudioTrack.getMinBufferSize(
                            sampleRate,
                            AudioFormat.CHANNEL_OUT_STEREO,
                            AudioFormat.ENCODING_PCM_16BIT
                        ).coerceAtLeast(8192)
                        audioTrack = AudioTrack.Builder()
                            .setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                    .build()
                            )
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(sampleRate)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                    .build()
                            )
                            .setBufferSizeInBytes(minBuf * 2)
                            .setTransferMode(AudioTrack.MODE_STREAM)
                            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                            .build()
                        audioTrack?.play()
                    }

                    drainThread = Thread({
                        val info = MediaCodec.BufferInfo()
                        var frames = 0
                        var statStart = System.currentTimeMillis()
                        while (running.get()) {
                            var latestIdx = try {
                                decoder.dequeueOutputBuffer(info, 10_000L)
                            } catch (_: Exception) {
                                break
                            }
                            if (latestIdx < 0) continue

                            while (true) {
                                val nextIdx = try {
                                    decoder.dequeueOutputBuffer(info, 0L)
                                } catch (_: Exception) {
                                    -1
                                }
                                if (nextIdx >= 0) {
                                    runCatching { decoder.releaseOutputBuffer(latestIdx, false) }
                                    latestIdx = nextIdx
                                } else {
                                    break
                                }
                            }

                            try {
                                decoder.releaseOutputBuffer(latestIdx, true)
                            } catch (_: Exception) {
                                break
                            }
                            if (!hasFirstFrame) {
                                hasFirstFrame = true
                                streamStatus = "已连接"
                                onStats(curW, curH, 0, 0f, curCodec, true, streamStatus)
                            }
                            frames++
                            val now = System.currentTimeMillis()
                            val elapsed = now - statStart
                            if (elapsed >= 1_000L) {
                                val fpsNow = (frames * 1000L / elapsed).toInt()
                                val bytes = bytesWindow.getAndSet(0L)
                                val mbpsNow = (bytes * 8f) / (elapsed * 1000f)
                                onStats(curW, curH, fpsNow, mbpsNow, curCodec, true, "已连接")
                                frames = 0
                                statStart = now
                            }
                        }
                    }, "OmniLink-VideoOut-$slot").apply {
                        isDaemon = true
                        start()
                    }

                    val dataIn = DataInputStream(buffered)
                    var gotKeyFrame = false
                    while (running.get()) {
                        val payloadLen = dataIn.readInt()
                        if (payloadLen <= 0 || payloadLen > 16 * 1024 * 1024) {
                            throw IllegalStateException("数据包长度异常：$payloadLen")
                        }
                        val ptsUs = dataIn.readLong()
                        val flags = dataIn.readUnsignedByte()
                        val payload = ByteArray(payloadLen)
                        dataIn.readFully(payload)
                        bytesWindow.addAndGet(payloadLen.toLong() + 13L)

                        if ((flags and 0x80) != 0) {
                            val cfgNow = MacCompanionClient.state.value.settings
                            if (slot == 0 && cfgNow.audioMode != "computer") {
                                if (cfgNow.playbackVolume != lastVolume) {
                                    lastVolume = cfgNow.playbackVolume
                                    runCatching { audioTrack?.setVolume(lastVolume / 100f) }
                                }
                                runCatching { audioTrack?.write(payload, 0, payloadLen, AudioTrack.WRITE_NON_BLOCKING) }
                            }
                            continue
                        }

                        val isKey = (flags and 0x01) != 0
                        if (!gotKeyFrame) {
                            if (!isKey) continue
                            gotKeyFrame = true
                        }

                        val inIdx = decoder.dequeueInputBuffer(20_000L)
                        if (inIdx >= 0) {
                            val buf = decoder.getInputBuffer(inIdx)
                            if (buf != null) {
                                buf.clear()
                                buf.put(payload)
                                val codecFlags = if (isKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                                decoder.queueInputBuffer(inIdx, 0, payloadLen, ptsUs, codecFlags)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        streamError = e.message ?: "视频流已断开"
                        streamStatus = "投屏中断"
                        onStats(curW, curH, 0, 0f, curCodec, false, streamStatus)
                    }
                } finally {
                    running.set(false)
                    runCatching { activeSocket?.close() }
                    runCatching { drainThread?.join(300) }
                    runCatching { codec?.stop() }
                    runCatching { codec?.release() }
                    runCatching { audioTrack?.stop() }
                    runCatching { audioTrack?.release() }
                }
            }, "OmniLink-VideoIn-$slot").apply {
                isDaemon = true
                start()
            }
        }

        onDispose {
            running.set(false)
            runCatching { activeSocket?.close() }
            workerThread?.interrupt()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        // Native SurfaceView -> Horizon OS hardware compositor overlay at full decoded 2K/4K resolution!
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                val radiusPx = cornerDp * view.resources.displayMetrics.density
                view.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
                    }
                }
                view.clipToOutline = cornerDp > 0
                view.invalidateOutline()
            },
            factory = { ctx ->
                var lastTouchX = 0f
                var lastTouchY = 0f
                var downTime = 0L
                var movedDistance = 0f

                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surfaceHolderRef = holder
                            activeSurface = holder.surface
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            surfaceHolderRef = holder
                            activeSurface = holder.surface
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surfaceHolderRef = null
                            activeSurface = null
                        }
                    })

                    setOnTouchListener { v, event ->
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                            onSurfaceTap()
                        }
                        val settings = MacCompanionClient.state.value.settings
                        if (settings.viewOnly) return@setOnTouchListener true

                        val w = v.width.coerceAtLeast(1).toFloat()
                        val h = v.height.coerceAtLeast(1).toFloat()
                        val nx = (event.x / w).coerceIn(0f, 1f)
                        val ny = (event.y / h).coerceIn(0f, 1f)
                        (ctx as? DesktopCastWindowActivity)?.let { act ->
                            act.lastHoverNx = nx
                            act.lastHoverNy = ny
                        }
                        val btn = if (rightClickMode || event.buttonState == MotionEvent.BUTTON_SECONDARY) 1 else 0

                        if (settings.trackpadMode) {
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    lastTouchX = event.x
                                    lastTouchY = event.y
                                    downTime = System.currentTimeMillis()
                                    movedDistance = 0f
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    val dx = (event.x - lastTouchX) * 1.35f
                                    val dy = (event.y - lastTouchY) * 1.35f
                                    lastTouchX = event.x
                                    lastTouchY = event.y
                                    movedDistance += abs(dx) + abs(dy)
                                    MacCompanionClient.sendPointer("move", nx, ny, button = 0, dx = dx, dy = dy, relative = true, slot = slot)
                                }
                                MotionEvent.ACTION_UP -> {
                                    if (movedDistance < 14f && System.currentTimeMillis() - downTime < 300L) {
                                        MacCompanionClient.sendPointer("down", nx, ny, button = btn, relative = true, slot = slot)
                                        MacCompanionClient.sendPointer("up", nx, ny, button = btn, relative = true, slot = slot)
                                        if (rightClickMode) onClearRightClick()
                                    }
                                }
                            }
                        } else {
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    MacCompanionClient.sendPointer("down", nx, ny, button = btn, slot = slot)
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    MacCompanionClient.sendPointer("move", nx, ny, button = btn, slot = slot)
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    MacCompanionClient.sendPointer("up", nx, ny, button = btn, slot = slot)
                                    if (rightClickMode) onClearRightClick()
                                }
                            }
                        }
                        true
                    }

                    setOnGenericMotionListener { v, event ->
                        val settings = MacCompanionClient.state.value.settings
                        if (settings.viewOnly) return@setOnGenericMotionListener false

                        val w = v.width.coerceAtLeast(1).toFloat()
                        val h = v.height.coerceAtLeast(1).toFloat()
                        val nx = (event.x / w).coerceIn(0f, 1f)
                        val ny = (event.y / h).coerceIn(0f, 1f)
                        (ctx as? DesktopCastWindowActivity)?.let { act ->
                            act.lastHoverNx = nx
                            act.lastHoverNy = ny
                        }
                        when (event.actionMasked) {
                            MotionEvent.ACTION_HOVER_MOVE -> {
                                if (!settings.trackpadMode) {
                                    MacCompanionClient.sendPointer("move", nx, ny, button = 0, slot = slot)
                                }
                                true
                            }
                            MotionEvent.ACTION_SCROLL -> {
                                val dir = if (settings.naturalScroll) 1f else -1f
                                val mult = 48f * settings.scrollSpeed * dir
                                val dy = event.getAxisValue(MotionEvent.AXIS_VSCROLL) * mult
                                val dx = event.getAxisValue(MotionEvent.AXIS_HSCROLL) * mult
                                MacCompanionClient.sendPointer("scroll", nx, ny, dx = dx, dy = dy, slot = slot)
                                true
                            }
                            else -> false
                        }
                    }
                }
            }
        )

        if (!hasFirstFrame) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC141923))
                    .padding(horizontal = 24.dp, vertical = 18.dp)
            ) {
                if (streamError == null && state.lastError == null) {
                    QuestActivityIndicator(size = 28.dp, animated = true)
                }
                Text(
                    text = streamError ?: state.lastError ?: streamStatus,
                    color = if (streamError != null || state.lastError != null) Color(0xFFFF8A8A) else Color.White,
                    fontSize = 13.5.sp
                )
            }
        }
    }
}

private fun readAsciiLine(input: BufferedInputStream): String? {
    val sb = StringBuilder()
    while (true) {
        val b = input.read()
        if (b == -1) return if (sb.isEmpty()) null else sb.toString()
        if (b == '\n'.code) return sb.toString()
        if (b != '\r'.code) sb.append(b.toChar())
        if (sb.length > 8192) return sb.toString()
    }
}


class DesktopCastUltrawide32x9 : DesktopCastWindowActivity()
class DesktopCastUltrawide21x9 : DesktopCastWindowActivity()
class DesktopCastWide16x9 : DesktopCastWindowActivity()
class DesktopCastLaptop16x10 : DesktopCastWindowActivity()
class DesktopCastClassic3x2 : DesktopCastWindowActivity()
class DesktopCastStandard4x3 : DesktopCastWindowActivity()
class DesktopCastSquare : DesktopCastWindowActivity()
class DesktopCastPortrait : DesktopCastWindowActivity()
