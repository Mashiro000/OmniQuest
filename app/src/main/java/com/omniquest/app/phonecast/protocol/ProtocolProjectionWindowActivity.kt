package com.omniquest.app.phonecast.protocol

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.omniquest.app.OmniContainer
import com.omniquest.app.homescreen.HomeAccessory
import com.omniquest.app.homescreen.HomeToolbarHeight
import com.omniquest.app.phonecast.VideoQuickControlsSurface
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import dev.questui.QuestActivityIndicator
import dev.questui.QuestOrnamentToolbar
import dev.questui.QuestSelectionItem
import dev.questui.QuestSlider
import dev.questui.QuestSliderSize
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.delay
import metavrx.layout.compose.SpatialScene
import metavrx.layout.window.compose.layout.OffsetStep
import metavrx.layout.window.compose.layout.WindowAnchor
import metavrx.layout.window.compose.layout.WindowEdge
import metavrx.layout.window.compose.layout.WindowModifier
import metavrx.layout.window.compose.layout.anchor
import metavrx.layout.window.compose.layout.offset
import metavrx.layout.window.compose.layout.size

/**
 * 多协议独立空间投屏窗口 —— 视觉与交互与 [com.omniquest.app.phonecast.PhoneAppWindowActivity] 保持 100% 一致：
 * - 无顶部工具栏，整窗圆角纯画面铺满；
 * - 底部外挂 VisionOS Ornament 胶囊工具条（返回 / 主页 / 语音助手 / 更多），点击「更多」向上展开玻璃快捷控制子窗口；
 * - 拖拽四角缩放时实时归一化触摸坐标，松手防抖 自动校准物理尺寸 (widthPhysicalMm) 或 DPI。
 */
class ProtocolProjectionWindowActivity : ComponentActivity() {
    companion object {
        private val OrnamentShadowPadding = 16.dp
        private val OrnamentOuterGap = 28.dp
        private val QuickControlsGap = 17.dp
        private val QuickControlsWidth = 340.dp
        private val QuickControlsHeight = 360.dp

        fun launch(context: Context) {
            val intent = Intent(context, ProtocolProjectionWindowActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }
            context.startActivity(intent)
        }

        private fun externalBottomOrnamentPlacement(accessoryWidth: Dp, accessoryHeight: Dp): WindowModifier {
            val toolbarBottomY = -(OrnamentOuterGap + HomeToolbarHeight)
            val centerY = toolbarBottomY + accessoryHeight / 2
            return WindowModifier.size(
                accessoryWidth + OrnamentShadowPadding * 2,
                accessoryHeight + OrnamentShadowPadding * 2
            )
                .anchor(WindowAnchor(parent = WindowEdge.Bottom, child = WindowEdge.Center))
                .offset(x = 0.dp, y = centerY, z = OffsetStep.Near)
        }

        private fun externalQuickControlsPlacement(): WindowModifier =
            WindowModifier.size(
                QuickControlsWidth + OrnamentShadowPadding * 2,
                QuickControlsHeight + OrnamentShadowPadding * 2
            )
                .anchor(WindowAnchor(parent = WindowEdge.Bottom, child = WindowEdge.Center))
                .offset(
                    x = 0.dp,
                    y = QuickControlsHeight / 2 - OrnamentOuterGap + QuickControlsGap,
                    z = OffsetStep.Near
                )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass(blurRadiusPx = 0)
        val hub = OmniContainer.get(this).protocolHub

        setContent {
            QuestTheme {
                SpatialScene {
                    ProtocolProjectionWindowContent(
                        hub = hub,
                        onOpenClusterHud = { CarPlayClusterHudWindowActivity.launch(this) },
                        onCloseWindow = { finishAndRemoveTask() },
                        onStopAndClose = {
                            hub.stopActiveProtocol()
                            finish()
                        }
                    )
                }
            }
        }
    }


    @SuppressLint("ClickableViewAccessibility")
    @Composable
    private fun ProtocolProjectionWindowContent(
        hub: ProtocolHubManager,
        onOpenClusterHud: () -> Unit,
        onCloseWindow: () -> Unit,
        onStopAndClose: () -> Unit
    ) {
        val runtime by hub.runtime.collectAsState()
        val config by hub.config.collectAsState()
        val proto = runtime.activeProtocol ?: config.selectedProtocol
        val density = LocalDensity.current.density

        var initialLayout by remember(proto) { mutableStateOf(true) }
        var containerSize by remember { mutableStateOf(IntSize.Zero) }

        val videoViewRef = remember { arrayOfNulls<android.view.View>(1) }
        var moreExpanded by remember { mutableStateOf(false) }

        // 窗口尺寸防抖：拖拽停止后自动校准像素分辨率、物理毫米 (widthPhysicalMm) 或 DPI
        LaunchedEffect(
            containerSize, proto, density, config.carPlay.maxLongEdgePx, config.carPlay.dynamicViewAreaHotSwitch,
            config.carPlay.uiDensity,
            config.carPlay.manualWidthOffsetMm,
            config.androidAuto.uiDensity,
            config.androidAuto.customDpi,
            config.hiCar.uiDensity,
            config.carLink.uiDensity
        ) {
            if (containerSize.width >= 320 && containerSize.height >= 240) {
                if (initialLayout && proto == ProjectionProtocol.CARPLAY) {
                    initialLayout = false
                    return@LaunchedEffect
                }
                delay(if (proto == ProjectionProtocol.CARPLAY) 1000L else 450L)
                hub.onWindowResized(containerSize.width, containerSize.height, density)

            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .onSizeChanged { containerSize = it }
        ) {
            // 整窗纯画面圆角画布（与 PhoneAppWindowActivity 完全一致，无顶栏遮挡）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF0A0D14)),
                contentAlignment = Alignment.Center
            ) {
                val videoModifier = if (proto == ProjectionProtocol.CARPLAY && runtime.canvasWidth > 0 &&
                    runtime.canvasHeight > 0 && containerSize.width > 0 && containerSize.height > 0) {
                    val scale = minOf(containerSize.width.toFloat() / runtime.videoWidth,
                        containerSize.height.toFloat() / runtime.videoHeight) / density
                    Modifier.absoluteOffset(
                        ((runtime.canvasWidth - runtime.videoWidth) * scale / 2).dp,
                        ((runtime.canvasHeight - runtime.videoHeight) * scale / 2).dp
                    ).requiredSize((runtime.canvasWidth * scale).dp, (runtime.canvasHeight * scale).dp)
                } else Modifier.fillMaxSize()
                AndroidView(
                    modifier = videoModifier,
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            videoViewRef[0] = this
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) {
                                    hub.attachSurface(holder.surface, width.coerceAtLeast(1), height.coerceAtLeast(1))
                                }

                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                    hub.attachSurface(holder.surface, width.coerceAtLeast(1), height.coerceAtLeast(1))
                                }

                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    hub.detachSurface(holder.surface)
                                }
                            })
                            setOnTouchListener { v, event ->
                                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                                    v.performClick()
                                    moreExpanded = false
                                }
                                hub.onTouchEvent(event, v.width, v.height)
                                true
                            }
                        }
                    }
                )

                // 未出画时的轻量居中状态浮层
                if (runtime.phase != ProtocolConnectionPhase.CONNECTED) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xCC14171F))
                            .padding(horizontal = 28.dp, vertical = 22.dp)
                    ) {
                        if (runtime.phase != ProtocolConnectionPhase.ERROR) {
                            QuestActivityIndicator(size = 30.dp, animated = true)
                        }
                        Text(
                            text = runtime.statusText,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        runtime.pairingPin?.let { pin ->
                            Text(
                                text = "配对连接码：$pin",
                                color = Color(0xFF60A5FA),
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 4.sp
                            )
                        }
                        if (proto == ProjectionProtocol.CARPLAY && runtime.phase == ProtocolConnectionPhase.ERROR) {
                            Text("重新连接", color = Color.White, modifier = Modifier
                                .clip(RoundedCornerShape(18.dp)).background(Color(0xFF246BCE))
                                .clickable { hub.startProtocol(ProjectionProtocol.CARPLAY) }
                                .padding(horizontal = 22.dp, vertical = 10.dp))
                        } else if (runtime.localIp.isNotBlank()) {
                            Text(
                                text = "本机 IP ${runtime.localIp}",
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // 向上展开的 VisionOS 玻璃快捷控制子窗口（对齐 PhoneAppWindowActivity）
            if (moreExpanded) {
                HomeAccessory(
                    key = "protocol-quick-controls-${proto.id}",
                    placement = externalQuickControlsPlacement(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    VideoQuickControlsSurface(
                        videoViewRef, containerSize, QuickControlsWidth, QuickControlsHeight,
                        OrnamentOuterGap - QuickControlsGap
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 标题 + 当前实时分辨率/物理尺寸读数
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = proto.displayName,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${runtime.videoWidth}×${runtime.videoHeight} · " +
                                        if (proto.supportsPhysicalMmCalibration) "${runtime.physicalWidthMm}mm"
                                        else "${runtime.effectiveDpi} DPI",
                                    color = proto.accentColor,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }

                            // 2×2 快捷按钮格
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QuickControlTile(
                                    icon = Icons.Rounded.AspectRatio,
                                    label = "图标密度",
                                    modifier = Modifier.weight(1f)
                                ) {
                                    hub.updateConfig { cfg ->
                                        val next = when (cfg.carPlay.uiDensity) {
                                            ProtocolUiDensity.LARGE -> ProtocolUiDensity.STANDARD
                                            ProtocolUiDensity.STANDARD -> ProtocolUiDensity.COMPACT
                                            ProtocolUiDensity.COMPACT -> ProtocolUiDensity.LARGE
                                        }
                                        cfg.copy(
                                            carPlay = cfg.carPlay.copy(uiDensity = next),
                                            androidAuto = cfg.androidAuto.copy(uiDensity = next),
                                            hiCar = cfg.hiCar.copy(uiDensity = next),
                                            carLink = cfg.carLink.copy(uiDensity = next)
                                        )
                                    }
                                }
                                if (proto.supportsClusterHud) {
                                    QuickControlTile(
                                        icon = Icons.Rounded.Map,
                                        label = "副屏 HUD",
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        moreExpanded = false
                                        onOpenClusterHud()
                                    }
                                } else {
                                    QuickControlTile(
                                        icon = Icons.Rounded.Refresh,
                                        label = "重新校准",
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        hub.onControlAction(ProtocolControlAction.RECALIBRATE_DISPLAY)
                                    }
                                }
                                QuickControlTile(
                                    icon = if (runtime.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    label = if (runtime.muted) "取消静音" else "静音",
                                    active = runtime.muted,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    hub.setVolume(runtime.volume, !runtime.muted)
                                }
                                QuickControlTile(
                                    icon = Icons.Rounded.DarkMode,
                                    label = "日夜模式",
                                    modifier = Modifier.weight(1f)
                                ) {
                                    hub.onControlAction(ProtocolControlAction.TOGGLE_NIGHT_MODE)
                                }
                            }

                            // 音量滑块
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("窗口音量", color = Color(0xE6FFFFFF), fontSize = 12.sp)
                                    Text(
                                        text = if (runtime.muted) "已静音" else "${(runtime.volume * 100).toInt()}%",
                                        color = Color(0xFF38BDF8),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                QuestSlider(
                                    value = if (runtime.muted) 0f else runtime.volume,
                                    onValueChange = { v -> hub.setVolume(v, v <= 0.01f) },
                                    valueRange = 0f..1f,
                                    size = QuestSliderSize.Small,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            // CarPlay 物理宽度微调滑块
                            if (proto.supportsPhysicalMmCalibration) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("物理宽度校准", color = Color(0xE6FFFFFF), fontSize = 12.sp)
                                        Text(
                                            text = "${runtime.physicalWidthMm} mm",
                                            color = Color(0xFF38BDF8),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    QuestSlider(
                                        value = config.carPlay.manualWidthOffsetMm.toFloat(),
                                        onValueChange = { v ->
                                            hub.updateConfig { it.copy(carPlay = it.carPlay.copy(manualWidthOffsetMm = v.toInt())) }
                                        },
                                        valueRange = -50f..50f,
                                        size = QuestSliderSize.Small,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            Spacer(Modifier.weight(1f))
                            OmniVisionMenuDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    OmniVisionMenuRow(
                                        label = "关闭窗口",
                                        leadingIcon = Icons.Rounded.Close,
                                        checkmarkSlot = false,
                                        onClick = {
                                            moreExpanded = false
                                            onCloseWindow()
                                        }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    OmniVisionMenuRow(
                                        label = "断开服务",
                                        leadingIcon = Icons.Rounded.PowerSettingsNew,
                                        checkmarkSlot = false,
                                        destructive = true,
                                        onClick = {
                                            moreExpanded = false
                                            onStopAndClose()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 底部外挂 VisionOS Ornament 胶囊子窗口（与 PhoneAppWindowActivity 100% 一致）
            val primaryItems = listOf(
                Triple(Icons.AutoMirrored.Rounded.ArrowBack, "返回") {
                    moreExpanded = false
                    hub.onControlAction(ProtocolControlAction.BACK)
                },
                Triple(Icons.Rounded.Home, "主页") {
                    moreExpanded = false
                    hub.onControlAction(ProtocolControlAction.HOME)
                },
                Triple(Icons.Rounded.Mic, "语音") {
                    moreExpanded = false
                    hub.onControlAction(ProtocolControlAction.VOICE_ASSISTANT)
                },
                Triple(Icons.Rounded.MoreHoriz, "更多") {
                    moreExpanded = !moreExpanded
                }
            )
            val slotWidth = 52.dp
            val toolbarWidth = (primaryItems.size * 52 + 24).dp

            HomeAccessory(
                key = "protocol-ornament-${proto.id}",
                placement = externalBottomOrnamentPlacement(toolbarWidth, HomeToolbarHeight),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                QuestOrnamentToolbar(
                    modifier = Modifier
                        .width(toolbarWidth)
                        .shadow(12.dp, CircleShape),
                    color = Color(0xF024201D),
                    horizontalPadding = 12.dp
                ) {
                    primaryItems.forEachIndexed { idx, (icon, label, action) ->
                        val isMore = idx == primaryItems.lastIndex
                        QuestSelectionItem(
                            selected = isMore && moreExpanded,
                            label = label,
                            onClick = action,
                            modifier = Modifier
                                .width(slotWidth)
                                .height(48.dp)
                        ) { active ->
                            Icon(
                                imageVector = icon,
                                contentDescription = label,
                                tint = if (active || (isMore && moreExpanded)) Color.White else Color(0xEBFFFFFF),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickControlTile(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color(0x4038BDF8) else Color(0x1CFFFFFF))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(label, color = Color.White.copy(alpha = 0.90f), fontSize = 11.sp, maxLines = 1)
    }
}
