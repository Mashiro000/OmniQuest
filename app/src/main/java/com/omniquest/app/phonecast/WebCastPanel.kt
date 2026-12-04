package com.omniquest.app.phonecast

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.omniquest.app.webcast.WebCastCropMode
import com.omniquest.app.webcast.WebCastResolution
import com.omniquest.app.webcast.WebCastSource
import com.omniquest.app.webcast.WebCastTarget
import com.omniquest.app.webcast.webCastBitrates

@Composable
internal fun WebCastPanel(onStart: () -> Unit) {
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
        state.notice?.let { VisionGroup(title = "音频状态") { VisionRow(title = it) } }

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
                VisionRow(title = state.source.label,
                    subtitle = if (state.target == WebCastTarget.SYSTEM_WINDOW) "系统所选应用窗口" else state.target.label,
                    showDivider = true)
                VisionRow(title = "${state.width} × ${state.height} · ${state.fps} FPS",
                    subtitle = if (state.sourceWidth > 0 && state.sourceHeight > 0) {
                        val scaled = if (state.width > state.sourceWidth || state.height > state.sourceHeight) " · 放大输出" else ""
                        "源画面 ${state.sourceWidth} × ${state.sourceHeight}$scaled · ${state.videoKbps} kbps"
                    } else "源画面尺寸未知 · ${state.videoKbps} kbps")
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

        VisionGroup(title = "投屏设置 · 下次开启生效") {
            WebCastOption("录屏来源", config.source, WebCastSource.entries, { it.label }) { value ->
                QuestWebCast.updateConfig(context) { it.copy(source = value) }
            }
            WebCastOption("投屏目标", config.target, WebCastTarget.entries, { it.label }) { value ->
                QuestWebCast.updateConfig(context) { it.copy(target = value) }
            }
            if (config.target == WebCastTarget.SYSTEM_WINDOW) {
                VisionRow(title = if (config.source == WebCastSource.ADB) "ADB 无窗口选择接口" else "在系统授权页选取应用",
                    subtitle = "使用普通录屏的系统选择器。请选择单个应用，如果系统只提供整屏，请取消。", showDivider = true)
            }
            WebCastOption("分辨率", config.resolution, WebCastResolution.entries, { it.label }) { value ->
                QuestWebCast.updateConfig(context) { it.copy(resolution = value) }
            }
            if (config.source == WebCastSource.PROJECTION) {
                WebCastOption("帧率", config.fps, listOf(30, 60), { "$it FPS" }) { value ->
                    QuestWebCast.updateConfig(context) { it.copy(fps = value) }
                }
            } else {
                VisionRow(title = "帧率由系统录屏决定", subtitle = "ADB 录屏需要正在运行的 Shizuku；同步声音需要额外的系统录屏授权。", showDivider = true)
            }
            WebCastOption("码率", config.bitrateMbps, webCastBitrates, { "$it Mbps" }) { value ->
                QuestWebCast.updateConfig(context) { it.copy(bitrateMbps = value) }
            }
            if (config.source == WebCastSource.PROJECTION || config.target == WebCastTarget.SYSTEM_WINDOW) {
                VisionToggleRow("自动调节视频码率", subtitle = "多数网页观众拥塞时降低码率，连接稳定后恢复",
                    checked = config.adaptiveBitrate, showDivider = true,
                    onCheckedChange = { value -> QuestWebCast.updateConfig(context) { it.copy(adaptiveBitrate = value) } })
            }
            if (config.target == WebCastTarget.DISPLAY) {
                VisionToggleRow("同步头显声音", checked = config.captureAudio, showDivider = true,
                    onCheckedChange = { value -> QuestWebCast.updateConfig(context) { it.copy(captureAudio = value) } })
            }
            VisionToggleRow("访问密码", subtitle = "扫码自动带入四位密码", checked = config.accessCodeEnabled,
                showDivider = true,
                onCheckedChange = { value -> QuestWebCast.updateConfig(context) { it.copy(accessCodeEnabled = value) } })
            val selectedCrop = if (config.defaultCrop in listOf(WebCastCropMode.LEFT_EYE, WebCastCropMode.RIGHT_EYE))
                WebCastCropMode.AUTO else config.defaultCrop
            WebCastOption("默认画面裁切", selectedCrop, WebCastCropMode.entries.filter { it != WebCastCropMode.LEFT_EYE && it != WebCastCropMode.RIGHT_EYE && (config.source == WebCastSource.ADB || it != WebCastCropMode.ADB_EYE_WIDE) }, { it.label },
                showDivider = false) { value ->
                QuestWebCast.updateConfig(context) { it.copy(defaultCrop = value) }
            }
        }

        VisionGroup(title = "Meta Horizon OS 系统限制") {
            VisionRow(title = "透视与 DRM 内容可能显示为黑色", subtitle = "Meta Horizon OS 可能屏蔽透视（Passthrough）实景画面和受保护内容。")
        }
    }
}

@Composable
private fun <T> WebCastOption(
    title: String,
    selected: T,
    options: List<T>,
    label: (T) -> String,
    showDivider: Boolean = true,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    VisionRow(
        title = title,
        showDivider = showDivider,
        onClick = { expanded = true },
        trailing = {
            VisionChevronTrailing(label(selected))
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(label(option)) }, onClick = {
                        expanded = false
                        onSelect(option)
                    })
                }
            }
        }
    )
}
