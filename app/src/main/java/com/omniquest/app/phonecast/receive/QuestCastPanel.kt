package com.omniquest.app.phonecast.receive

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniContainer
import com.omniquest.app.ui.*
import dev.questui.QuestTextField
import kotlinx.coroutines.launch

internal const val AIR = "AirPlay"
internal const val MIR = "Miracast"
internal fun Context.castPrefs() = getSharedPreferences("quest_cast", Context.MODE_PRIVATE)

@Composable
internal fun QuestCastPanel() {
    val context = LocalContext.current
    val prefs = remember { context.castPrefs() }
    val scope = rememberCoroutineScope()
    val sh = remember { OmniContainer.get(context).shizuku }
    val ready by sh.status.collectAsState()
    var name by remember { mutableStateOf(prefs.getString("name","OMNI Quest").orEmpty()) }
    var highFps by remember { mutableStateOf(prefs.getBoolean("highFps",true)) }
    var hd by remember { mutableStateOf(prefs.getBoolean("hd",true)) }
    var fast by remember { mutableStateOf(prefs.getBoolean("fast",true)) }
    var awake by remember { mutableStateOf(prefs.getBoolean("awake",true)) }
    var tip by remember { mutableStateOf("") }
    fun open(mode: String) {
        context.startActivity(Intent(context, CastWaiting::class.java).putExtra("mode",mode)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
    }
    val nearby = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) open(MIR) else tip="请在系统设置中允许附近设备权限"
    }
    Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
        VisionGroup(title="投屏到 Quest") {
            VisionRow("AirPlay","iPhone、iPad 或 Mac 与 Quest 连接同一 Wi-Fi，打开控制中心 → 屏幕镜像。",showDivider=true)
            VisionRow("接收名称", "仅在接收窗口开启时可发现。无 PIN，请使用可信网络。",trailing={
                VisionGlassActionButton("开启 AirPlay",VisionButtonStyle.Primary) { open(AIR) }
            })
            QuestTextField(value=name,onValueChange={ value ->
                if (value.toByteArray().size <= 42 && value.none { it.isISOControl() || it == '.' }) {
                    name=value
                    prefs.edit().putString("name",value.trim().ifEmpty { "OMNI Quest" }).apply()
                }
            },label="AirPlay 名称",placeholder="OMNI Quest",modifier=Modifier.fillMaxWidth().padding(12.dp))
        }
        VisionGroup(title="无线显示") {
            VisionRow("Miracast · Wi-Fi Direct","安卓选择无线投屏，Windows 按 Win + K。按头显提示接受直连，设备名由系统提供。仅支持 Miracast 发送端。",trailing={
                VisionGlassActionButton(if (ready.connected) "开启 Miracast" else "启动 Shizuku") {
                    tip=""
                    if (!ready.connected) scope.launch {
                        runCatching { sh.startManagerService() }.onFailure { tip=it.message.orEmpty() }
                    } else if (Build.VERSION.SDK_INT >= 33) nearby.launch(android.Manifest.permission.NEARBY_WIFI_DEVICES)
                    else tip="无线显示需要 Android 13 或以上的头显系统"
                }
            })
            if (tip.isNotBlank()) Text(tip,color=Color(0xffffbb84))
        }
        VisionGroup(title="下次开启接收时生效") {
            VisionToggleRow("优先 60 帧","AirPlay 和 Miracast 共用。实际帧率由发送端决定，关闭后优先 30 帧。",checked=highFps,onCheckedChange={
                highFps=it; prefs.edit().putBoolean("highFps",it).apply()
            })
            VisionToggleRow("优先 1080p","关闭后使用 720p。高帧率下出现卡顿时，可先降低分辨率。", checked=hd,onCheckedChange={
                hd=it; prefs.edit().putBoolean("hd",it).apply()
            })
            VisionToggleRow("Miracast 低延迟","缩短播放缓冲。网络不稳定时建议关闭。",checked=fast,onCheckedChange={
                fast=it; prefs.edit().putBoolean("fast",it).apply()
            })
            VisionToggleRow("保持唤醒","接收窗口打开时保持屏幕常亮。",checked=awake,onCheckedChange={
                awake=it; prefs.edit().putBoolean("awake",it).apply()
            })
            VisionRow("连接说明","一次接收一种协议。声音在头显播放，窗口跟随画面比例，旋转设备会自动切换横竖窗口。受保护的视频可能黑屏。")
        }
    }
}
