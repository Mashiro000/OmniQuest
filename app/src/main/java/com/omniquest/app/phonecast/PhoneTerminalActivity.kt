package com.omniquest.app.phonecast

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import dev.questui.QuestActivityIndicator
import dev.questui.QuestButton
import dev.questui.QuestButtonSize
import dev.questui.QuestScrollIndicator
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniContainer
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Standalone spatial VisionOS ADB Shell terminal window for running quick commands on the phone.
 */
class PhoneTerminalActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val container = OmniContainer.get(this)
        val controller = container.phoneCast
        setContent {
            val settings by container.settingsRepository.settingsFlow.collectAsState(
                initial = com.omniquest.core.model.AppSettingsState()
            )
            val ambientColor = com.omniquest.app.rememberSyncedAmbientColor(settings)
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity,
                ambientColor = ambientColor
            ) {
                PhoneTerminalScreen(
                    controller = controller,
                    onClose = { finish() }
                )
            }
        }
    }
}

@Composable
private fun PhoneTerminalScreen(
    controller: PhoneCastController,
    onClose: () -> Unit
) {
    val runtime by controller.runtime.collectAsState()
    val scope = rememberCoroutineScope()
    val outputScroll = rememberScrollState()

    var commandInput by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var outputLog by remember {
        mutableStateOf(
            "OmniLink ADB Shell (${runtime.activeDevice?.model ?: "Phone"})\n" +
                "点击上方快捷命令，或输入任意 shell 命令回车执行。\n"
        )
    }

    val quickCommands = listOf(
        "设备信息" to "echo \"Model: \$(getprop ro.product.model)\"; echo \"Android: \$(getprop ro.build.version.release) (SDK \$(getprop ro.build.version.sdk))\"; wm size; wm density",
        "电池状态" to "dumpsys battery",
        "IP 地址" to "ip -o -4 addr show | awk '{print \$2, \$4}'",
        "当前前台" to "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -n 4",
        "存储空间" to "df -h /data /sdcard",
        "内存占用" to "free -h",
        "运行进程" to "ps -A -o PID,NAME | head -n 25"
    )

    fun runCommand(cmd: String) {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty() || running) return
        commandInput = ""
        scope.launch {
            running = true
            outputLog += "\n\$ $trimmed\n"
            val res = withContext(Dispatchers.IO) {
                controller.execPhoneShell(trimmed, timeoutMs = 15_000L)
            }
            outputLog += res.fold(
                onSuccess = { out ->
                    if (out.isBlank()) "(无输出)\n" else "${out.trimEnd()}\n"
                },
                onFailure = { err ->
                    "[错误] ${err.message}\n"
                }
            )
            running = false
        }
    }

    LaunchedEffect(outputLog) {
        outputScroll.animateScrollTo(outputScroll.maxValue)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalSpatialTokens.current.windowSurface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0x2834D399)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = null,
                            tint = Color(0xFF6EE7B7),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "ADB 终端 · ${runtime.activeDevice?.model ?: "未连接"}",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = runtime.activeDevice?.let { "${it.host}:${it.port}" } ?: "离线",
                            color = Color(0x99FFFFFF),
                            fontSize = 12.sp
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QuestButton(
                        label = "复制输出",
                        onClick = { controller.copyToBothClipboards(outputLog) },
                        size = QuestButtonSize.Small,
                        leadingIcon = { tint ->
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
                        }
                    )
                    QuestButton(
                        label = "清空",
                        onClick = { outputLog = "" },
                        size = QuestButtonSize.Small,
                        leadingIcon = { tint ->
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                        }
                    )
                    QuestSymbolButton(
                        onClick = onClose,
                        size = QuestSymbolButtonSize.Regular,
                        contentDescription = "关闭"
                    ) { tint ->
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Quick preset commands
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickCommands.forEach { (label, cmd) ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0x1EFFFFFF))
                            .border(1.dp, Color(0x24FFFFFF), CircleShape)
                            .clickable(enabled = !running) { runCommand(cmd) }
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    ) {
                        Text(text = label, color = Color.White, fontSize = 13.sp)
                    }
                }
            }

            // Monospace terminal output console with VisionOS QuestScrollIndicator
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xCC0C0F14))
                    .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(20.dp))
                    .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 6.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = outputLog,
                        color = Color(0xFFE2E8F0),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = 16.dp)
                            .verticalScroll(outputScroll)
                    )
                }
                QuestScrollIndicator(
                    state = outputScroll,
                    label = "终端输出滚动",
                    modifier = Modifier.align(Alignment.CenterEnd)
                )
            }

            // Command input bar (QuestTextField Pill + QuestSymbolButton)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuestTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    label = "ADB Shell 命令",
                    placeholder = "输入 adb shell 命令，例如 getprop ro.product.model",
                    shape = QuestTextFieldShape.Pill,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { runCommand(commandInput) }),
                    modifier = Modifier.weight(1f)
                )
                QuestSymbolButton(
                    onClick = { runCommand(commandInput) },
                    size = QuestSymbolButtonSize.Regular,
                    enabled = commandInput.isNotBlank() && !running,
                    selected = commandInput.isNotBlank() && !running,
                    contentDescription = "运行命令"
                ) { tint ->
                    if (running) {
                        QuestActivityIndicator(size = 20.dp, animated = true)
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}
