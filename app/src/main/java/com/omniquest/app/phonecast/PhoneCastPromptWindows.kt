package com.omniquest.app.phonecast

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniContainer
import dev.questui.QuestPromptAction
import dev.questui.QuestTextField
import dev.questui.QuestTheme
import dev.questui.QuestVerificationCodeField
import dev.questui.configureQuestGlass
import kotlinx.coroutines.launch
import java.util.UUID

private val PromptGlassBg = Color(0xFF959595).copy(alpha = 0.25f)
private val PromptLabelColor = Color(0xF5FFFFFF)
private val PromptDescColor = Color(0xB3FFFFFF)
private val PromptRedColor = Color(0xFFFF4245)
private val PromptDividerColor = Color.White.copy(alpha = 0.19f)

internal object OmniLinkPromptLauncher {
    const val EXTRA_HOST = "omnilink_host"
    const val EXTRA_PORT = "omnilink_port"
    const val EXTRA_CONNECT_PORT = "omnilink_connect_port"
    const val EXTRA_HOST_NAME = "omnilink_host_name"

    fun launchConnectWindow(context: Context, initialHost: String = "", initialPort: String = "") {
        launchStandalone(context, PhoneConnectWindowActivity::class.java, "connect") {
            putExtra(EXTRA_HOST, initialHost)
            putExtra(EXTRA_PORT, initialPort)
        }
    }

    fun launchDesktopPairWindow(
        context: Context,
        initialHost: String = "",
        initialPort: String = "45880",
        hostName: String = ""
    ) {
        launchStandalone(context, DesktopPairWindowActivity::class.java, "desktop-pair") {
            putExtra(EXTRA_HOST, initialHost)
            putExtra(EXTRA_PORT, initialPort)
            putExtra(EXTRA_HOST_NAME, hostName)
        }
    }

    fun launchPairWindow(
        context: Context,
        initialHost: String = "",
        initialPairPort: String = "",
        knownConnectPort: Int? = null
    ) {
        launchStandalone(context, PhonePairWindowActivity::class.java, "pair") {
            putExtra(EXTRA_HOST, initialHost)
            putExtra(EXTRA_PORT, initialPairPort)
            if (knownConnectPort != null && knownConnectPort in 1..65535) {
                putExtra(EXTRA_CONNECT_PORT, knownConnectPort)
            }
        }
    }

    private fun launchStandalone(
        context: Context,
        activity: Class<out ComponentActivity>,
        tag: String,
        configure: Intent.() -> Unit
    ) {
        context.startActivity(Intent(context, activity).apply {
            data = Uri.parse("omniquest://omnilink-prompt/$tag/${UUID.randomUUID()}")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
            configure()
        })
    }
}

/**
 * Edge-to-edge Horizon OS standalone glass window container, matching
 * `vision os design for quest` (`CodeAlertWindow` / `ShizukuStandalonePromptRoot`).
 * Outer corners, clipping, and passthrough glass blur are handled by Horizon OS.
 */
@Composable
private fun OmniLinkStandalonePromptRoot(
    content: @Composable ColumnScope.() -> Unit
) {
    QuestTheme {
        Box(
            Modifier
                .fillMaxSize()
                .background(PromptGlassBg)
                .systemBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content
            )
        }
    }
}

/**
 * Standalone VisionOS Code Alert window for Android 11+ Wireless Debugging 6-digit Pairing.
 * Automatically picks up discovered `_adb-tls-pairing._tcp` phones on the LAN so the user only
 * needs to type the 6-digit pairing code.
 */
class PhonePairWindowActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val controller = OmniContainer.get(this).phoneCast
        val initialHost = intent.getStringExtra(OmniLinkPromptLauncher.EXTRA_HOST).orEmpty()
        val initialPort = intent.getStringExtra(OmniLinkPromptLauncher.EXTRA_PORT).orEmpty()
        val knownConnectPort = intent.getIntExtra(OmniLinkPromptLauncher.EXTRA_CONNECT_PORT, 0).takeIf { it in 1..65535 }

        setContent {
            val scope = rememberCoroutineScope()
            val runtime by controller.runtime.collectAsState()

            var host by rememberSaveable { mutableStateOf(initialHost) }
            var port by rememberSaveable { mutableStateOf(initialPort) }
            var code by rememberSaveable { mutableStateOf("") }
            var manualFields by rememberSaveable { mutableStateOf(initialHost.isBlank() || initialPort.isBlank()) }
            var pairing by rememberSaveable { mutableStateOf(false) }
            var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }

            BackHandler(enabled = !pairing) { finishAndRemoveTask() }

            LaunchedEffect(Unit) {
                controller.startMdnsDiscovery()
            }

            // Auto-fill host & pairing port as soon as a pairing service appears on LAN
            val discoveredPair = runtime.discoveredDevices.firstOrNull {
                it.isPairingService && (host.isBlank() || it.host == host.trim())
            } ?: runtime.discoveredDevices.firstOrNull { it.isPairingService }

            LaunchedEffect(discoveredPair?.host, discoveredPair?.port) {
                if (discoveredPair != null && !pairing) {
                    if (host.isBlank() || host == discoveredPair.host) {
                        host = discoveredPair.host
                        port = discoveredPair.port.toString()
                        manualFields = false
                        errorMessage = null
                    }
                }
            }

            val endpointReady = host.isNotBlank() && port.toIntOrNull() in 1..65535

            OmniLinkStandalonePromptRoot {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                errorMessage != null -> Color(0x2EFF4245)
                                endpointReady -> Color(0x2E30D158)
                                else -> Color(0x2E5AC8FA)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        tint = when {
                            errorMessage != null -> PromptRedColor
                            endpointReady -> Color(0xFF30D158)
                            else -> Color(0xFF5AC8FA)
                        },
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "无线调试配对",
                    color = PromptLabelColor,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when {
                        endpointReady -> "已自动识别 ${host.trim()}:$port，请保持手机配对弹窗不要关闭，直接输入 6 位配对码"
                        else -> "请在手机「无线调试」点击「使用配对码配对设备」并保持该弹窗不要关闭，头显会自动识别 IP 与端口（无需手动填写）"
                    },
                    color = PromptDescColor,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
                errorMessage?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = err,
                        color = PromptRedColor,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center
                    )
                }
                if (manualFields) {
                    Spacer(Modifier.height(12.dp))
                    QuestTextField(
                        value = host,
                        onValueChange = { host = it; errorMessage = null },
                        label = "手机 IP",
                        placeholder = "手机 IP（如 192.168.31.165）",
                        enabled = !pairing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    QuestTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c in '0'..'9' }.take(5); errorMessage = null },
                        label = "配对端口",
                        placeholder = "配对弹窗显示的端口",
                        enabled = !pairing,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(14.dp))
                QuestVerificationCodeField(
                    value = code,
                    label = "六位配对码",
                    textColor = PromptLabelColor,
                    onChange = { code = it; errorMessage = null }
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (manualFields) "收起手动输入" else "手动填 IP/端口",
                        color = Color(0xFF5AC8FA),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !pairing, role = Role.Button) { manualFields = !manualFields }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "重新扫描",
                        color = Color(0xFF5AC8FA),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !pairing, role = Role.Button) {
                                errorMessage = null
                                controller.startMdnsDiscovery()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(thickness = 1.dp, color = PromptDividerColor)
                Spacer(Modifier.height(10.dp))
                val canSubmit = !pairing && endpointReady && code.length == 6
                QuestPromptAction(
                    label = if (pairing) "配对中…" else "配对并连接",
                    color = if (canSubmit) PromptLabelColor else PromptDescColor.copy(alpha = 0.45f),
                    emphasized = true,
                    defaultAction = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canSubmit,
                    onClick = {
                        val pNum = port.toIntOrNull() ?: return@QuestPromptAction
                        pairing = true
                        errorMessage = null
                        scope.launch {
                            val res = controller.pairPhoneWireless(
                                host = host.trim(),
                                pairingPort = pNum,
                                pairingCode = code,
                                knownConnectPort = knownConnectPort
                            )
                            res.onSuccess {
                                finishAndRemoveTask()
                            }.onFailure { err ->
                                errorMessage = err.message ?: "无线配对失败"
                                pairing = false
                            }
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "取消",
                    color = PromptDescColor,
                    emphasized = false,
                    defaultAction = false,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !pairing,
                    onClick = { finishAndRemoveTask() }
                )
            }
        }
    }
}

/**
 * Standalone VisionOS Alert window for manual wireless ADB connection (TLS 1.3 or TCP/IP 5555).
 */
class PhoneConnectWindowActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val controller = OmniContainer.get(this).phoneCast
        val saved = controller.config.value.savedDevices.firstOrNull()
        val initialHost = intent.getStringExtra(OmniLinkPromptLauncher.EXTRA_HOST).orEmpty().ifBlank { saved?.host.orEmpty() }
        val initialPort = intent.getStringExtra(OmniLinkPromptLauncher.EXTRA_PORT).orEmpty()
            .ifBlank { saved?.port?.toString() ?: "5555" }

        setContent {
            var host by rememberSaveable { mutableStateOf(initialHost) }
            var port by rememberSaveable { mutableStateOf(initialPort) }

            BackHandler { finishAndRemoveTask() }

            OmniLinkStandalonePromptRoot {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Color(0x2E5AC8FA)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = Color(0xFF5AC8FA),
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "无线连接 Android 手机",
                    color = PromptLabelColor,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "输入手机「无线调试」主界面的 IP 地址与端口（支持 TLS 1.3 与 5555 端口）",
                    color = PromptDescColor,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                QuestTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = "IP 地址",
                    placeholder = "IP 地址（如 192.168.31.165）",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                QuestTextField(
                    value = port,
                    onValueChange = { port = it.filter { c -> c in '0'..'9' }.take(5) },
                    label = "端口",
                    placeholder = "端口（如 38237 或 5555）",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(thickness = 1.dp, color = PromptDividerColor)
                Spacer(Modifier.height(10.dp))
                val canConnect = host.isNotBlank() && port.toIntOrNull() in 1..65535
                QuestPromptAction(
                    label = "立即连接",
                    color = if (canConnect) PromptLabelColor else PromptDescColor.copy(alpha = 0.45f),
                    emphasized = true,
                    defaultAction = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canConnect,
                    onClick = {
                        val pNum = port.toIntOrNull() ?: 5555
                        controller.connectToPhone(host.trim(), pNum)
                        finishAndRemoveTask()
                    }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "首次连接？先用 6 位配对码配对",
                    color = Color(0xFF5AC8FA),
                    emphasized = false,
                    defaultAction = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val connectP = port.toIntOrNull()
                        OmniLinkPromptLauncher.launchPairWindow(
                            context = this@PhoneConnectWindowActivity,
                            initialHost = host.trim(),
                            knownConnectPort = connectP
                        )
                        finishAndRemoveTask()
                    }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "取消",
                    color = PromptDescColor,
                    emphasized = false,
                    defaultAction = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { finishAndRemoveTask() }
                )
            }
        }
    }
}


/**
 * Standalone VisionOS Code Alert window for Desktop (Mac / Windows) Companion 6-digit Pairing.
 * Visually and structurally identical to PhonePairWindowActivity.
 */
class DesktopPairWindowActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        MacCompanionClient.ensureInit(this)
        val initialHost = intent.getStringExtra(OmniLinkPromptLauncher.EXTRA_HOST).orEmpty()
        val initialPort = intent.getStringExtra(OmniLinkPromptLauncher.EXTRA_PORT).orEmpty().ifBlank { "45880" }
        val initialName = intent.getStringExtra(OmniLinkPromptLauncher.EXTRA_HOST_NAME).orEmpty()

        setContent {
            val desktopState by MacCompanionClient.state.collectAsState()

            var host by rememberSaveable { mutableStateOf(initialHost) }
            var port by rememberSaveable { mutableStateOf(initialPort) }
            var hostName by rememberSaveable { mutableStateOf(initialName) }
            var code by rememberSaveable { mutableStateOf("") }
            var manualFields by rememberSaveable { mutableStateOf(initialHost.isBlank()) }
            var submitted by rememberSaveable { mutableStateOf(false) }

            val pairing = submitted && desktopState.connecting
            val errorMessage = if (submitted) desktopState.lastError else null

            BackHandler(enabled = !pairing) { finishAndRemoveTask() }

            LaunchedEffect(Unit) {
                MacCompanionClient.startDiscovery(this@DesktopPairWindowActivity)
            }

            // Close automatically once paired & connected
            LaunchedEffect(submitted, desktopState.connected) {
                if (submitted && desktopState.connected) {
                    finishAndRemoveTask()
                }
            }

            // Auto-fill discovered desktop host if none was passed
            val discovered = desktopState.discoveredHosts.firstOrNull {
                host.isBlank() || it.host == host.trim()
            } ?: desktopState.discoveredHosts.firstOrNull()

            LaunchedEffect(discovered?.host, discovered?.port) {
                if (discovered != null && !pairing && host.isBlank()) {
                    host = discovered.host
                    port = discovered.port.toString()
                    hostName = discovered.displayName
                    manualFields = false
                }
            }

            val endpointReady = host.isNotBlank() && port.toIntOrNull() in 1..65535

            OmniLinkStandalonePromptRoot {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                errorMessage != null -> Color(0x2EFF4245)
                                endpointReady -> Color(0x2E30D158)
                                else -> Color(0x2E5AC8FA)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Computer,
                        contentDescription = null,
                        tint = when {
                            errorMessage != null -> PromptRedColor
                            endpointReady -> Color(0xFF30D158)
                            else -> Color(0xFF5AC8FA)
                        },
                        modifier = Modifier.size(26.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "首次配对电脑",
                    color = PromptLabelColor,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when {
                        endpointReady -> {
                            val label = hostName.ifBlank { "${host.trim()}:$port" }
                            "已发现 $label，请输入电脑小帮手中的 6 位配对码（后续自动免码连接）"
                        }
                        else -> "请在 Mac 或 Windows 小帮手「连接电脑」页面开启局域网广播，或下方手动输入 IP"
                    },
                    color = PromptDescColor,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
                errorMessage?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = err,
                        color = PromptRedColor,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center
                    )
                }
                if (manualFields) {
                    Spacer(Modifier.height(12.dp))
                    QuestTextField(
                        value = host,
                        onValueChange = { host = it; submitted = false },
                        label = "电脑 IP",
                        placeholder = "电脑 IP（如 192.168.31.50）",
                        enabled = !pairing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    QuestTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c in '0'..'9' }.take(5); submitted = false },
                        label = "端口",
                        placeholder = "默认 45880",
                        enabled = !pairing,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(14.dp))
                QuestVerificationCodeField(
                    value = code,
                    label = "六位配对码",
                    textColor = PromptLabelColor,
                    onChange = { code = it; submitted = false }
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (manualFields) "收起手动输入" else "手动填 IP/端口",
                        color = Color(0xFF5AC8FA),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !pairing, role = Role.Button) { manualFields = !manualFields }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "重新扫描",
                        color = Color(0xFF5AC8FA),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !pairing, role = Role.Button) {
                                submitted = false
                                MacCompanionClient.startDiscovery(this@DesktopPairWindowActivity)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(thickness = 1.dp, color = PromptDividerColor)
                Spacer(Modifier.height(10.dp))
                val canSubmit = !pairing && endpointReady && code.length == 6
                QuestPromptAction(
                    label = if (pairing) "配对中…" else "配对并连接",
                    color = if (canSubmit) PromptLabelColor else PromptDescColor.copy(alpha = 0.45f),
                    emphasized = true,
                    defaultAction = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canSubmit,
                    onClick = {
                        val pNum = port.toIntOrNull() ?: 45880
                        submitted = true
                        MacCompanionClient.pair(
                            context = this@DesktopPairWindowActivity,
                            host = host.trim(),
                            port = pNum,
                            code = code
                        )
                    }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "取消",
                    color = PromptDescColor,
                    emphasized = false,
                    defaultAction = false,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !pairing,
                    onClick = { finishAndRemoveTask() }
                )
            }
        }
    }
}
