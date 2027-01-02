package com.omniquest.app.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialHazeState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniVisionMenuSurface
import com.omniquest.core.designsystem.VisionPopoverCloseTween
import com.omniquest.core.designsystem.VisionPopoverOpenSpring
import com.omniquest.core.designsystem.visionPopoverOpacity
import com.omniquest.core.designsystem.visionPopoverScale
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.AppSettingsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class OverlayCheckResult(
    val detected: Boolean,
    val apps: List<String> = emptyList(),
    val reason: String? = null
)

/**
 * 在发起 ADB 授权请求前检测是否存在悬浮窗或窗口遮挡。
 * 优先检查触摸事件的遮挡标志位；若 Shizuku 已连接，则进一步只读查询可见的第三方悬浮窗并识别包名/应用名。
 */
internal object OverlayWindowDetector {
    private val OVERLAY_TYPES = listOf(
        "TYPE_APPLICATION_OVERLAY",
        "TYPE_SYSTEM_ALERT",
        "TYPE_SYSTEM_OVERLAY",
        "TYPE_PHONE"
    )
    private val PKG_REGEX = Regex("package=([A-Za-z0-9_.]+)")

    fun isMotionEventObscured(event: MotionEvent?): Boolean {
        if (event == null) return false
        val mask = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
        return (event.flags and mask) != 0
    }

    suspend fun detect(
        context: Context,
        vm: OmniQuestViewModel,
        touchObscured: Boolean = false
    ): OverlayCheckResult = withContext(Dispatchers.IO) {
        val detectedPackages = LinkedHashSet<String>()
        val selfPkg = context.packageName

        val shellOutput = if (vm.container.shizuku.status.value.connected) {
            vm.container.shizuku.runShell("dumpsys window windows").getOrNull()
        } else null

        if (!shellOutput.isNullOrBlank()) {
            detectedPackages += parseVisibleOverlayPackages(shellOutput, selfPkg)
        }

        val appLabels = detectedPackages.map { pkg -> resolveAppLabel(context, pkg) }
        val detected = touchObscured || appLabels.isNotEmpty()
        if (!detected) {
            return@withContext OverlayCheckResult(detected = false)
        }

        val reason = when {
            appLabels.isNotEmpty() ->
                "检测到悬浮窗（${appLabels.joinToString("、")}），已禁止弹出 ADB 授权请求。请先关闭对应悬浮窗后再试。"
            touchObscured ->
                "检测到当前窗口被悬浮窗遮挡，无法识别具体应用名称，已禁止弹出 ADB 授权请求。请先关闭其他悬浮窗后再试。"
            else ->
                "检测到悬浮窗，已禁止弹出 ADB 授权请求。"
        }
        OverlayCheckResult(detected = true, apps = appLabels, reason = reason)
    }

    internal fun parseVisibleOverlayPackages(dump: String, selfPkg: String): Set<String> {
        val result = LinkedHashSet<String>()
        var block = StringBuilder()

        fun inspectBlock() {
            if (block.isEmpty()) return
            val text = block.toString()
            val isOverlay = OVERLAY_TYPES.any { text.contains(it) }
            if (!isOverlay) return
            val isVisible = text.contains("isVisible=true") ||
                text.contains("mViewVisibility=0x0") ||
                (text.contains("shown=true") && !text.contains("mViewVisibility=0x8"))
            if (!isVisible) return
            val pkg = PKG_REGEX.find(text)?.groupValues?.getOrNull(1) ?: return
            if (pkg == selfPkg || pkg == "android" || pkg == "com.android.systemui") return
            if (pkg.startsWith("com.oculus.") || pkg.startsWith("com.meta.")) return
            result += pkg
        }

        for (line in dump.lineSequence()) {
            if (line.trimStart().startsWith("Window #")) {
                inspectBlock()
                block = StringBuilder()
            }
            block.appendLine(line)
        }
        inspectBlock()
        return result
    }

    private fun resolveAppLabel(context: Context, pkg: String): String {
        val pm = context.packageManager
        val label = runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(info)?.toString()?.trim()
        }.getOrNull()
        return if (!label.isNullOrBlank() && label != pkg) "$label（$pkg）" else pkg
    }
}

@Composable
internal fun ConnectionShortcuts(vm: OmniQuestViewModel, settings: AppSettingsState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var showAdbDialog by remember { mutableStateOf(false) }
    AdbConnectGuardDialog(
        visible = showAdbDialog,
        vm = vm,
        settings = settings,
        onDismiss = { showAdbDialog = false }
    )
    val adbState by vm.container.adbClient.connectionState.collectAsState()
    val shizukuStatus by vm.container.shizuku.status.collectAsState()

    val (adbLabel, adbColor) = when (adbState) {
        AdbConnectionState.CONNECTED -> "ADB" to Color(0xFF34D399)
        AdbConnectionState.CONNECTING -> "ADB 连接中" to Color(0xFF38BDF8)
        AdbConnectionState.UNAUTHORIZED -> "ADB 待授权" to Color(0xFFFBBF24)
        else -> "ADB 未连接" to Color(0xFFF87171)
    }
    val (shizukuLabel, shizukuColor) = when {
        shizukuStatus.external && shizukuStatus.connected -> "外部 Shizuku" to Color(0xFF34D399)
        shizukuStatus.connected -> "Shizuku" to Color(0xFF34D399)
        shizukuStatus.external -> "外部 Shizuku 待授权" to Color(0xFFFBBF24)
        else -> "Shizuku 未连接" to Color(0xFFFBBF24)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        StatusPill(label = adbLabel, dotColor = adbColor, onClick = { showAdbDialog = true })
        Text(
            text = "·",
            color = Color.White.copy(alpha = 0.28f),
            fontSize = 11.sp
        )
        StatusPill(label = shizukuLabel, dotColor = shizukuColor, onClick = { openToolWindow(context, "shizuku") })
    }
}

@Composable
private fun StatusPill(
    label: String,
    dotColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.5.dp)
                .clip(CircleShape)
                .background(dotColor.copy(alpha = 0.9f))
        )
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * ADB 连接与授权窗口：
 * - 先检测悬浮窗遮挡；若检测到悬浮窗则禁止请求 ADB 权限并提示（能识别应用名则直接列出）
 * - 点击「请求 ADB 权限」按钮时会再次检查该次点击事件的遮挡标志位，防止窗口打开后出现悬浮窗
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AdbConnectGuardDialog(
    visible: Boolean,
    vm: OmniQuestViewModel,
    settings: AppSettingsState,
    onDismiss: () -> Unit
) {
    var mounted by remember { mutableStateOf(visible) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible) {
            if (!mounted) progress.snapTo(0f)
            mounted = true
            progress.animateTo(1f, VisionPopoverOpenSpring)
        } else if (mounted) {
            progress.animateTo(0f, VisionPopoverCloseTween)
            mounted = false
        }
    }

    if (!mounted) return

    BackHandler(enabled = visible, onBack = onDismiss)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = LocalSpatialTokens.current
    val hazeState = LocalSpatialHazeState.current

    val adbState by vm.container.adbClient.connectionState.collectAsState()
    val adbLastError by vm.container.adbClient.lastError.collectAsState()

    val host = settings.adbHost.trim().ifBlank { "127.0.0.1" }
    val port = settings.adbPort.takeIf { it in 1..65535 } ?: 5555

    var checkResult by remember { mutableStateOf<OverlayCheckResult?>(null) }
    var checking by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var lastTapObscured by remember { mutableStateOf(false) }

    fun runCheck(touchObscured: Boolean = false) {
        if (checking) return
        checking = true
        scope.launch {
            try {
                checkResult = OverlayWindowDetector.detect(context, vm, touchObscured)
            } finally {
                checking = false
            }
        }
    }

    LaunchedEffect(visible) {
        if (visible) {
            statusMessage = null
            runCheck(touchObscured = false)
        }
    }

    fun requestAdbWithGuard(tapObscured: Boolean) {
        if (connecting || checking) return
        connecting = true
        statusMessage = null
        scope.launch {
            try {
                val result = OverlayWindowDetector.detect(context, vm, tapObscured)
                checkResult = result
                if (result.detected) {
                    statusMessage = result.reason
                    vm.showNotice(result.reason ?: "检测到悬浮窗，已禁止请求 ADB 权限")
                    return@launch
                }
                val connectRes = vm.container.adbClient.connect(host, port, 15_000)
                connectRes.onSuccess {
                    val isLocal = host.equals("localhost", ignoreCase = true) ||
                        host in setOf("127.0.0.1", "::1", "[::1]")
                    if (isLocal) {
                        context.getSharedPreferences("omniquest_shizuku", Context.MODE_PRIVATE)
                            .edit()
                            .putInt("authorized_local_port", port)
                            .apply()
                    }
                    statusMessage = "ADB 已连接（$host:$port），正在自动激活内置 Shizuku…"
                    vm.showNotice("ADB 已连接，正在激活内置 Shizuku")
                    if (isLocal && !vm.container.shizuku.status.value.connected) {
                        runCatching {
                            vm.container.shizuku.activateLocal(port)
                            if (vm.container.shizuku.status.value.connected && !vm.container.shizuku.status.value.external) {
                                vm.container.shizuku.setStartOnLocalAdb(true)
                            }
                        }
                    }
                    statusMessage = if (vm.container.shizuku.status.value.connected) {
                        "ADB 与内置 Shizuku 已全部激活"
                    } else {
                        "ADB 已连接（$host:$port）"
                    }
                }.onFailure { err ->
                    val raw = err.message.orEmpty()
                    statusMessage = if (raw.contains("ECONNREFUSED", ignoreCase = true) ||
                        raw.contains("Connection refused", ignoreCase = true)
                    ) {
                        "头显本机 $port 端口未开启（重启头显后会自动关闭）。请改用「Shizuku 无线调试配对」免电脑激活，或连接电脑用 Omni 小帮手开启。"
                    } else {
                        raw.ifBlank { "ADB 连接或授权未完成" }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage = e.message ?: "ADB 请求失败"
            } finally {
                connecting = false
            }
        }
    }

    val isDark = tokens.isDark
    val textPrimary = if (isDark) Color.White.copy(alpha = 0.96f) else Color(0xFF0F172A)
    val textSecondary = if (isDark) Color.White.copy(alpha = 0.74f) else Color(0xFF334155)
    val blocked = checkResult?.detected == true
    val isConnected = adbState == AdbConnectionState.CONNECTED

    val (stateLabel, stateColor) = when (adbState) {
        AdbConnectionState.CONNECTED -> "已连接" to Color(0xFF34D399)
        AdbConnectionState.CONNECTING -> "连接中…" to Color(0xFF38BDF8)
        AdbConnectionState.UNAUTHORIZED -> "等待授权" to Color(0xFFFBBF24)
        else -> "未连接" to Color(0xFFF87171)
    }

    val curProgress = progress.value
    val curScale = visionPopoverScale(curProgress)
    val curAlpha = visionPopoverOpacity(curProgress)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = (if (isDark) 0.42f else 0.24f) * curAlpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        OmniVisionMenuSurface(
            hazeState = hazeState,
            cornerRadius = 26.dp,
            drawOwnBackdrop = false,
            modifier = Modifier
                .widthIn(min = 380.dp, max = 480.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = curScale
                    scaleY = curScale
                    alpha = curAlpha
                    transformOrigin = TransformOrigin.Center
                }
                .background(tokens.panelBaseColor.copy(alpha = 0.96f), RoundedCornerShape(26.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(stateColor)
                        )
                        Column {
                            Text(
                                text = "ADB 权限与连接",
                                color = textPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "状态：$stateLabel · $host:$port",
                                color = textSecondary,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // 悬浮窗检测结果提示
                val bannerColor = when {
                    blocked -> Color(0xFFF87171)
                    checking || checkResult == null -> Color(0xFF38BDF8)
                    else -> Color(0xFF34D399)
                }
                val bannerIcon = when {
                    blocked -> Icons.Rounded.Block
                    checking || checkResult == null -> Icons.Rounded.WarningAmber
                    else -> Icons.Rounded.CheckCircle
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(bannerColor.copy(alpha = 0.12f))
                        .border(1.dp, bannerColor.copy(alpha = 0.36f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = bannerIcon,
                            contentDescription = null,
                            tint = bannerColor,
                            modifier = Modifier.size(19.dp)
                        )
                        Text(
                            text = when {
                                blocked -> "检测到悬浮窗，已禁止请求 ADB 权限"
                                checking || checkResult == null -> "正在检测悬浮窗…"
                                else -> "未检测到悬浮窗遮挡，可安全请求"
                            },
                            color = textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    when {
                        blocked -> {
                            Text(
                                text = checkResult?.reason ?: "请先关闭其他悬浮窗后再重新检测。",
                                color = textSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }
                        checking || checkResult == null -> {
                            Text(
                                text = "请求 ADB 授权前会先检查是否存在悬浮窗，防止系统授权弹窗被遮挡无法点击。",
                                color = textSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }
                        else -> {
                            Text(
                                text = "点击下方按钮时会再次检测遮挡状态；若检测到悬浮窗将立即中止且不弹出系统授权窗。",
                                color = textSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }

                val detailText = statusMessage ?: adbLastError
                if (!detailText.isNullOrBlank()) {
                    Text(
                        text = detailText,
                        color = if (blocked) Color(0xFFFCA5A5) else textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                }

                Spacer(Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable(enabled = !checking && !connecting) { runCheck(touchObscured = false) }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = textPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (checking) "检测中…" else "重新检测",
                            color = textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    if (isConnected) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFEF4444).copy(alpha = 0.20f))
                                .border(1.dp, Color(0xFFF87171).copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .clickable(enabled = !connecting) {
                                    scope.launch {
                                        vm.container.adbClient.disconnect()
                                        statusMessage = "已断开 ADB 连接"
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LinkOff,
                                contentDescription = null,
                                tint = Color(0xFFFCA5A5),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = " 断开连接",
                                color = Color(0xFFFCA5A5),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        val canRequest = !blocked && !checking && !connecting && checkResult != null
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (canRequest) Color(0xFF0EA5E9).copy(alpha = 0.90f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    1.dp,
                                    if (canRequest) Color(0xFF7DD3FC).copy(alpha = 0.65f)
                                    else Color.White.copy(alpha = 0.12f),
                                    RoundedCornerShape(12.dp)
                                )
                                .pointerInteropFilter { event ->
                                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                                        lastTapObscured = OverlayWindowDetector.isMotionEventObscured(event)
                                    }
                                    false
                                }
                                .clickable(enabled = canRequest) {
                                    requestAdbWithGuard(lastTapObscured)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (blocked) Icons.Rounded.Block else Icons.Rounded.Link,
                                contentDescription = null,
                                tint = if (canRequest) Color.White else textSecondary.copy(alpha = 0.55f),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = when {
                                    blocked -> " 已禁止请求"
                                    connecting -> " 正在请求…"
                                    else -> " 请求 ADB 权限"
                                },
                                color = if (canRequest) Color.White else textSecondary.copy(alpha = 0.55f),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}
