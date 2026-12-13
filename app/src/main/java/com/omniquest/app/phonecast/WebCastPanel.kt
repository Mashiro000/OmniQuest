package com.omniquest.app.phonecast

import com.omniquest.app.ui.VisionTokens
import com.omniquest.core.designsystem.SpatialDropdownMenu
import com.omniquest.core.designsystem.OmniVisionMenuRow
import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.runtime.LaunchedEffect
import com.omniquest.app.service.QuestWebCastService
import kotlinx.coroutines.delay
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omniquest.app.ui.VisionButtonStyle
import com.omniquest.app.ui.VisionChevronTrailing
import com.omniquest.app.ui.VisionGlassActionButton
import com.omniquest.app.ui.VisionGroup
import com.omniquest.app.ui.VisionHeroStatusCard
import com.omniquest.app.ui.VisionRow
import com.omniquest.app.ui.VisionToggleRow
import com.omniquest.app.ui.category.qrBitmap
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.app.webcast.WebCastBgMode
import com.omniquest.app.webcast.WebCastCropMode
import com.omniquest.app.webcast.WebCastFitMode
import com.omniquest.app.webcast.WebCastResolution
import com.omniquest.app.webcast.WebCastSource
import com.omniquest.app.webcast.WebCastTarget
import com.omniquest.app.webcast.webCastBitrates
import com.omniquest.app.webcast.webCastFrameRates
import com.omniquest.app.webcast.webCastAdbRefreshRates
import com.omniquest.app.webcast.webCastRotations

@Composable
internal fun WebCastPanel(onStart: () -> Unit, onSwitchToProjection: () -> Unit) {
    val context = LocalContext.current
    remember(context) { QuestWebCast.ensureLoaded(context) }
    val state by QuestWebCast.state.collectAsState()
    val config by QuestWebCast.config.collectAsState()

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        VisionHeroStatusCard(
            icon = Icons.Rounded.Cast,
            accent = Color(0xFF38BDF8),
            title = when {
                state.running -> "投屏中"
                state.starting -> "正在开启投屏"
                else -> "未开启"
            },
            subtitle = if (state.running) state.baseUrl ?: "正在等待局域网地址"
                else "在同一局域网的浏览器中观看 Quest 画面",
            badgeText = if (state.running) "${state.viewers.size} 位观众" else null,
            trailing = {
                VisionGlassActionButton(
                    label = when {
                        state.running -> "停止投屏"
                        config.target == WebCastTarget.SYSTEM_WINDOW -> "用系统窗口选择器"
                        else -> "开始投屏"
                    },
                    style = if (state.running) VisionButtonStyle.Destructive else VisionButtonStyle.Primary,
                    enabled = !state.starting,
                    onClick = { if (state.running) QuestWebCast.stop(context) else onStart() }
                )
            }
        )

        state.error?.let { VisionGroup(title = "投屏错误") { VisionRow(title = it) } }
        // 黑屏告警与音频降级提示都走 notice，分组标题必须如实反映内容，
        // 不能一律标成「音频状态」——那会让用户以为画面正常、只是没声音。
        state.notice?.let {
            VisionGroup(title = if (state.blackSuspected) "画面异常" else "提示") {
                VisionRow(title = it)
            }
        }

        state.shareUrl?.takeIf { state.running }?.let { url ->
            val qr = remember(url) { qrBitmap(url, 512).asImageBitmap() }
            VisionGroup(title = "扫码观看") {
                VisionRow(title = "用浏览器扫码", subtitle = state.baseUrl, showDivider = true,
                    trailing = { Image(qr, "投屏链接二维码", modifier = Modifier.size(144.dp)) })
                VisionRow(
                    title = "端口 ${state.port}",
                    subtitle = state.accessCode?.let { "访问密码 $it" },
                    trailing = {
                        VisionGlassActionButton(label = "复制链接", icon = Icons.Rounded.ContentCopy) {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("OmniLink", url))
                        }
                    }
                )
            }
        }

        if (state.running || state.recordingPath != null || state.recordingNotice != null) {
            val freeSpace = remember(state.recordingPath, state.running) {
                Formatter.formatFileSize(context, StatFs(Environment.getExternalStorageDirectory().path).availableBytes)
            }
            var duration by remember(state.recordingStartedMs) { mutableStateOf(0L) }
            LaunchedEffect(state.recordingStartedMs) {
                while (state.recordingStartedMs > 0) {
                    duration = (SystemClock.elapsedRealtime() - state.recordingStartedMs) / 1000
                    delay(1000)
                }
            }
            VisionGroup(title = "录制到头显") {
                VisionRow(title = if (state.recordingStartedMs > 0) "正在录制 · ${duration} 秒" else "录制 MP4",
                    subtitle = state.recordingNotice ?: state.recordingPath
                        ?: "Movies/OmniLink · ${state.width} × ${state.height} · ${if (state.audioActive) "含音频" else "纯视频"} · 可用 $freeSpace",
                    trailing = if (state.running) {{
                        VisionGlassActionButton(
                            label = if (state.recordingStartedMs > 0) "结束录制" else "开始录制",
                            enabled = state.codec != null
                        ) { QuestWebCast.sessionAction(context, QuestWebCastService.ACTION_RECORD) }
                    }} else null)
            }
        }
        if (state.running) {
            if (state.source == WebCastSource.PROJECTION) {
                VisionGroup(title = "采集帧截图") {
                    VisionRow(title = "保存编码前画面", subtitle = state.screenshotStatus ?: "Pictures/OmniLink",
                        trailing = {
                            VisionGlassActionButton(label = "截图", enabled = state.codec != null) {
                                QuestWebCast.sessionAction(context, QuestWebCastService.ACTION_CAPTURE_FRAME)
                            }
                        })
                }
            }
            VisionGroup(title = "当前采集") {
                VisionRow(title = state.source.label,                    subtitle = if (state.target == WebCastTarget.SYSTEM_WINDOW) "系统所选应用窗口" else state.target.label,
                    showDivider = true)
                // 目标档位与实测值必须分开显示：目标值不代表设备实际可达。
                VisionRow(
                    title = "目标 ${state.targetFps} FPS · 实测输出 ${state.fps} FPS" +
                        if (state.targetFps > 0 && !state.meetsTargetFps) " · 未达标" else "",
                    subtitle = when {
                        state.source == WebCastSource.PROJECTION ->
                            "采集 ${state.captureFps} FPS · 送入编码器 ${state.submittedFps} FPS（MediaProjection 系统上限 30 FPS）"
                        state.passthrough ->
                            "Cast 2.0 零转码直通（低负载）· 采集 ${state.captureFps} FPS"
                        else ->
                            "Cast 2.0 兼容转码模式（高负载）· 采集 ${state.captureFps} FPS · 送编 ${state.submittedFps} FPS"
                    },
                    showDivider = true
                )
                if (state.source == WebCastSource.ADB) {
                    val reqText = if (state.adbRefreshRate > 0) "${state.adbRefreshRate} Hz" else "跟随系统"
                    val actualText = if (state.displayRefreshHz > 0) "${state.displayRefreshHz} Hz" else "未知"
                    val hzWarning = if (state.targetFps >= 90 && state.displayRefreshHz in 1 until state.targetFps) {
                        "系统当前运行在 ${state.displayRefreshHz} Hz，请在 Quest 系统设置开启 120 Hz 或切到支持高刷的应用"
                    } else null
                    VisionRow(
                        title = "头显刷新率 · 请求 $reqText · 实际 $actualText",
                        subtitle = hzWarning,
                        showDivider = true
                    )
                }
                VisionRow(
                    title = "实际编码 ${state.width} × ${state.height}",
                    subtitle = if (state.sourceWidth > 0 && state.sourceHeight > 0) {
                        val scaled = if (state.upscaled) " · 放大输出" else " · 未放大"
                        "源画面 ${state.sourceWidth} × ${state.sourceHeight}$scaled · ${state.videoKbps} kbps"
                    } else "源画面尺寸未知 · ${state.videoKbps} kbps",
                    showDivider = true
                )
                state.capabilities?.note?.let { note ->
                    VisionRow(title = "采集方式说明", subtitle = note, showDivider = true)
                }
            }
            if (state.source == WebCastSource.ADB) {
                VisionGroup(title = "系统投屏恢复") {
                    VisionRow(title = "黑屏时切换采集路径",
                        subtitle = "会结束当前会话，再请求普通录屏授权",
                        trailing = { VisionGlassActionButton(label = "切换到普通录屏", onClick = onSwitchToProjection) })
                }
            }
            VisionGroup(title = "在线观众") {
                VisionRow(title = "会话邀请码", subtitle = "轮换后，当前观众需使用新链接连接", showDivider = true,
                    trailing = {
                        VisionGlassActionButton(label = "轮换邀请码") {
                            QuestWebCast.sessionAction(context, QuestWebCastService.ACTION_ROTATE_CODE)
                        }
                    })
                if (state.viewers.isEmpty()) VisionRow(title = "暂无观众")
                state.viewers.forEachIndexed { index, viewer ->
                    VisionRow(
                        title = viewer.ip,
                        subtitle = "${viewer.mode} · 移除后此地址无法重新加入，直到轮换邀请码",
                        trailing = {
                            VisionGlassActionButton(label = "移除") {
                                QuestWebCast.sessionAction(context, QuestWebCastService.ACTION_REMOVE_VIEWER, viewer.id)
                            }
                        },
                        showDivider = index < state.viewers.lastIndex
                    )
                }
            }
        }

        VisionGroup(title = if (state.running) "流与画质 · 实时同步生效" else "流与画质") {
            CastMenuOption("分辨率", config.resolution, WebCastResolution.entries, { it.label }) { value ->
                QuestWebCast.updateConfigAndApply(context) {
                    it.copy(resolution = value, bitrateMbps = value.suggestedMbps)
                }
            }
            CastMenuOption("目标帧率", config.fps, webCastFrameRates, { "$it FPS" }) { value ->
                QuestWebCast.updateConfigAndApply(context) { it.withTargetFps(value) }
            }
            if (config.source == WebCastSource.PROJECTION || config.target == WebCastTarget.SYSTEM_WINDOW) {
                VisionRow(
                    title = "普通录屏实测上限 30 FPS",
                    subtitle = "Horizon OS 对 MediaProjection 限速 30 FPS；如需 60–120 FPS 请切到 Cast 2.0",
                    showDivider = true
                )
            } else {
                CastMenuOption("头显刷新率请求", config.adbRefreshRate, webCastAdbRefreshRates,
                    { hz -> if (hz == 0) "跟随系统" else "$hz Hz" }) { hz ->
                    QuestWebCast.updateConfigAndApply(context) { it.withAdbRefreshRate(hz) }
                }
            }
            CastMenuOption(
                title = "视频码率",
                selected = config.bitrateMbps,
                options = webCastBitrates,
                label = { "$it Mbps" },
                showDivider = config.source == WebCastSource.PROJECTION || config.target == WebCastTarget.SYSTEM_WINDOW || config.transcodeCompat
            ) { value ->
                QuestWebCast.updateConfigAndApply(context) { it.copy(bitrateMbps = value) }
            }
            if (config.source == WebCastSource.PROJECTION || config.target == WebCastTarget.SYSTEM_WINDOW || config.transcodeCompat) {
                VisionToggleRow("自动调节视频码率", subtitle = "多数网页观众拥塞时降低码率，连接稳定后恢复",
                    checked = config.adaptiveBitrate, showDivider = false,
                    onCheckedChange = { value -> QuestWebCast.updateConfigAndApply(context) { it.copy(adaptiveBitrate = value) } })
            }
        }

        VisionGroup(title = "画面与空间视觉 · 与网页端双向同步") {
            CastMenuOption("背景风格", config.bgMode, WebCastBgMode.entries, { it.label }) { value ->
                QuestWebCast.updateConfigAndApply(context) { it.copy(bgMode = value) }
            }
            // 单眼类画幅只对非合成器的物理双目源开放；Cast 2.0 合成器与普通录屏使用整幅画幅。
            val capturesCompositor = QuestWebCast.capabilitiesFor(config.source).capturesCompositor
            val cropOptions = if (config.source == WebCastSource.ADB && !capturesCompositor && config.target == WebCastTarget.DISPLAY) {
                listOf(
                    WebCastCropMode.AUTO, WebCastCropMode.FULL, WebCastCropMode.WIDE,
                    WebCastCropMode.EYE_SQUARE, WebCastCropMode.EYE_WIDE,
                    WebCastCropMode.LEFT_EYE, WebCastCropMode.RIGHT_EYE,
                    WebCastCropMode.LEFT_EYE_WIDE, WebCastCropMode.RIGHT_EYE_WIDE
                )
            } else {
                listOf(WebCastCropMode.AUTO, WebCastCropMode.FULL, WebCastCropMode.WIDE, WebCastCropMode.EYE_SQUARE)
            }
            val selectedCrop = if (config.defaultCrop in cropOptions) config.defaultCrop else WebCastCropMode.AUTO
            CastMenuOption(
                title = "画幅裁切",
                selected = selectedCrop,
                options = cropOptions,
                label = { if (it == WebCastCropMode.EYE_SQUARE && capturesCompositor) "中央 1:1" else it.label }
            ) { value ->
                QuestWebCast.updateConfigAndApply(context) { it.copy(defaultCrop = value) }
            }
            CastMenuOption("缩放填充", config.fitMode, WebCastFitMode.entries, { it.label }) { value ->
                QuestWebCast.updateConfigAndApply(context) { it.copy(fitMode = value) }
            }
            CastMenuOption("画面旋转", config.rotation, webCastRotations, { "${it}°" }) { value ->
                QuestWebCast.updateConfigAndApply(context) { it.copy(rotation = value) }
            }
            VisionToggleRow(
                "水平镜像",
                subtitle = "实时同步翻转浏览器观看画面",
                checked = config.mirrored,
                showDivider = false,
                onCheckedChange = { value -> QuestWebCast.updateConfigAndApply(context) { it.copy(mirrored = value) } }
            )
        }

        VisionGroup(title = if (state.running) "采集方式与会话 · 下次开启生效" else "采集方式与会话") {
            val availableSources = remember {
                WebCastSource.entries.filter { QuestWebCast.capabilitiesFor(it).available }
            }
            val selectedSource = if (config.source in availableSources) config.source else WebCastSource.PROJECTION
            CastMenuOption("录屏来源", selectedSource, availableSources, { option ->
                option.shortLabel
            }) { value ->
                QuestWebCast.updateConfig(context) { it.withSource(value) }
            }
            CastMenuOption("投屏目标", config.target, WebCastTarget.entries, { it.label }) { value ->
                QuestWebCast.updateConfig(context) { it.copy(target = value) }
            }
            if (config.target == WebCastTarget.SYSTEM_WINDOW) {
                VisionRow(title = if (config.source == WebCastSource.ADB) "使用系统窗口选择器" else "在系统授权页选取应用",
                    subtitle = "使用普通录屏的系统选择器。请选择单个应用，如果系统只提供整屏，请取消。", showDivider = true)
            }
            if (config.source == WebCastSource.ADB && config.target == WebCastTarget.DISPLAY) {
                VisionToggleRow(
                    "周期关键帧稳流（推荐开启）",
                    subtitle = "系统 Cast 2.0 原生流不含周期关键帧，局域网浏览器播放 1–3 分钟会因缓冲满卡死；开启后由本机硬件 VPU 注入 2 秒关键帧并支持截图与 MJPEG",
                    checked = config.transcodeCompat,
                    showDivider = true,
                    onCheckedChange = { value -> QuestWebCast.updateConfig(context) { it.copy(transcodeCompat = value) } }
                )
            }
            if (config.target == WebCastTarget.DISPLAY) {
                VisionToggleRow("同步头显声音", checked = config.captureAudio, showDivider = true,
                    onCheckedChange = { value -> QuestWebCast.updateConfig(context) { it.copy(captureAudio = value) } })
            }
            VisionToggleRow("访问密码", subtitle = "扫码自动带入四位密码", checked = config.accessCodeEnabled,
                showDivider = false,
                onCheckedChange = { value -> QuestWebCast.updateConfig(context) { it.copy(accessCodeEnabled = value) } })
        }

        VisionGroup(title = "Meta Horizon OS 系统限制") {
            VisionRow(title = "透视与 DRM 内容可能显示为黑色", subtitle = "Meta Horizon OS 可能屏蔽透视（Passthrough）实景画面和受保护内容。")
        }
    }
}

@Composable
internal fun <T> CastMenuOption(
    title: String,
    selected: T,
    options: List<T>,
    label: (T) -> String,
    showDivider: Boolean = true,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = VisionTokens.Blue,
    optionSubtitle: (T) -> String? = { null },
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    VisionRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconTint = iconTint,
        showDivider = showDivider,
        onClick = { expanded = true },
        trailing = {
            Box {
                VisionChevronTrailing(label(selected))
                SpatialDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    options.forEach { option ->
                        OmniVisionMenuRow(
                            label = label(option),
                            subtitle = optionSubtitle(option),
                            checkmarkSlot = true,
                            checked = option == selected,
                            onClick = {
                                expanded = false
                                onSelect(option)
                            }
                        )
                    }
                }
            }
        }
    )
}
