package com.omniquest.app.qgo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.VisionSliderTableRow
import com.omniquest.app.ui.VisionToggleRow
import dev.questui.QuestSegmentedControl
import kotlin.math.roundToInt

@Composable
internal fun QgoLaunchSettings(profile: QgoGameProfile, large: Boolean, change: (QgoGameProfile) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("启动前联动 OmniGuard" + if (large) " · 大型 VR 游戏建议开启" else "", color = Color.White)
        val options = listOf(null, true, false)
        QuestSegmentedControl(labels = listOf("跟随全局", "清理非保护后台", "关闭"),
            selected = options.indexOf(profile.cleanOnLaunch), modifier = Modifier.fillMaxWidth(),
            onSelect = { change(profile.copy(cleanOnLaunch = options[it])) })
        VisionToggleRow(title = "绑定专属录屏参数", subtitle = "返回 Horizon Home 时恢复全局录屏设置",
            checked = profile.capture != null, onCheckedChange = {
                change(profile.copy(capture = if (it) QgoCaptureSettings(activeOverride = true) else null))
            })
        profile.capture?.let { capture ->
            fun update(value: QgoCaptureSettings) = change(profile.copy(capture = value))
            val widths = listOf(1920, 2560, 3840)
            QuestSegmentedControl(labels = listOf("1080p", "1440p", "4K"), modifier = Modifier.fillMaxWidth(),
                selected = widths.indexOf(capture.width).coerceAtLeast(0),
                onSelect = { update(capture.copy(width = widths[it], height = widths[it] * 9 / 16)) })
            QuestSegmentedControl(labels = QgoCaptureEye.entries.map { it.label }, modifier = Modifier.fillMaxWidth(),
                selected = capture.eyeMode.ordinal, onSelect = { update(capture.copy(eyeMode = QgoCaptureEye.entries[it])) })
            VisionToggleRow(title = "Full-Rate · 目标 60 fps", subtitle = "实际帧率以系统支持为准",
                checked = capture.fullRateCapture, onCheckedChange = { update(capture.copy(fullRateCapture = it)) })
            VisionSliderTableRow(title = "录制码率", valueLabel = "${capture.bitrateMbps} Mbps",
                value = capture.bitrateMbps.toFloat(), valueRange = 15f..100f, steps = 16,
                onValueChange = { update(capture.copy(bitrateMbps = (it / 5).roundToInt() * 5)) })
        }
    }
}

@Composable
internal fun QgoAdviceRow(report: QgoSessionReport, config: QgoConfig, controller: QgoController, notice: (String) -> Unit) {
    val advice = report.advice() ?: return
    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text((report.targetHz?.let { "目标 $it Hz · " } ?: "") + advice.message,
            color = Color(0xFFB6DCF8), fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (report.adopted) Text("已采纳", color = Color.White)
        else if (report.packageName in config.gameProfiles) CleanActionBtn("微调当前配置") {
            controller.updateConfig { it.adoptAdvice(report.id) }
            notice("已更新当前启动方案，下次启动时应用")
        }
    }
}
