package com.omniquest.app.shizuku

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.omniquest.app.OmniQuestApplication
import dev.questui.QuestActivityIndicator
import dev.questui.QuestPromptAction
import dev.questui.QuestTextField
import dev.questui.QuestTheme
import dev.questui.QuestVerificationCodeField
import dev.questui.configureQuestGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

internal val ShizukuPromptGlassBg = Color(0xFF959595).copy(alpha = 0.25f)
internal val ShizukuPromptLabel = Color(0xF5FFFFFF)
internal val ShizukuPromptDescription = Color(0xB3FFFFFF)
internal val ShizukuPromptRed = Color(0xFFFF4245)
internal val ShizukuPromptDividerColor = Color.White.copy(alpha = 0.19f)

internal object ShizukuPromptBridge {
    @Volatile
    var onOpenDebuggingSettings: (() -> Unit)? = null

    @Volatile
    var onPairingSucceeded: ((port: Int) -> Unit)? = null

    @Volatile
    var onConfirmDecision: ((app: ShizukuApp, decision: ShizukuDecision) -> Unit)? = null

    fun launchPairingWindow(context: Context, initialPort: String) {
        launchWindow(context, ShizukuPairingWindow::class.java, "pairing") {
            putExtra(EXTRA_PORT, initialPort)
        }
    }

    fun launchAppActionWindow(context: Context, app: ShizukuApp, isRoot: Boolean) {
        launchWindow(context, ShizukuAppActionWindow::class.java, "app-action") {
            putExtra(EXTRA_PKG, app.packageName)
            putExtra(EXTRA_LABEL, app.label)
            putExtra(EXTRA_UID, app.uid)
            putExtra(EXTRA_FLAGS, app.flags)
            putExtra(EXTRA_IS_ROOT, isRoot)
        }
    }

    fun launchConfirmWindow(context: Context, app: ShizukuApp, decision: ShizukuDecision, isRoot: Boolean) {
        launchWindow(context, ShizukuConfirmWindow::class.java, "confirm") {
            putExtra(EXTRA_PKG, app.packageName)
            putExtra(EXTRA_LABEL, app.label)
            putExtra(EXTRA_UID, app.uid)
            putExtra(EXTRA_FLAGS, app.flags)
            putExtra(EXTRA_DECISION, decision.name)
            putExtra(EXTRA_IS_ROOT, isRoot)
        }
    }

    private fun launchWindow(
        context: Context,
        activity: Class<out ComponentActivity>,
        tag: String,
        configure: Intent.() -> Unit
    ) {
        context.startActivity(Intent(context, activity).apply {
            data = Uri.parse("omniquest://shizuku-prompt/$tag/${UUID.randomUUID()}")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
            )
            configure()
        })
    }

    const val EXTRA_PORT = "port"
    const val EXTRA_PKG = "pkg"
    const val EXTRA_LABEL = "label"
    const val EXTRA_UID = "uid"
    const val EXTRA_FLAGS = "flags"
    const val EXTRA_DECISION = "decision"
    const val EXTRA_IS_ROOT = "is_root"
}

/**
 * Edge-to-edge Horizon OS standalone glass window container, matching
 * `vision os design for quest/sample` ActionSheetsAndAlertsPanel.
 */
@Composable
internal fun ShizukuStandalonePromptRoot(
    content: @Composable ColumnScope.() -> Unit
) {
    QuestTheme {
        Box(
            Modifier
                .fillMaxSize()
                .background(ShizukuPromptGlassBg)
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

@Composable
internal fun ShizukuPromptDivider() {
    HorizontalDivider(
        thickness = 1.dp,
        color = ShizukuPromptDividerColor
    )
}

@Composable
internal fun ShizukuStandaloneAppBadge(context: Context, pkg: String) {
    val bitmap = remember(pkg) {
        runCatching {
            context.packageManager.getApplicationIcon(pkg).toBitmap(width = 112, height = 112).asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.AdminPanelSettings,
                contentDescription = null,
                tint = ShizukuPromptLabel,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

/**
 * Standalone Code Alert window for Wireless Debugging Pairing (matches CodeAlertWindow).
 * Automatically scans for the headset's local `_adb-tls-pairing._tcp` port in the background
 * so the user only needs to enter the 6-digit pairing code once discovered.
 */
class ShizukuPairingWindow : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val initialPort = intent.getStringExtra(ShizukuPromptBridge.EXTRA_PORT).orEmpty()
        setContent {
            val scope = rememberCoroutineScope()
            var port by rememberSaveable { mutableStateOf(initialPort) }
            var discoveredHost by remember { mutableStateOf<String?>(null) }
            var code by remember { mutableStateOf("") }
            var manualPort by rememberSaveable { mutableStateOf(false) }
            var manualOverride by rememberSaveable { mutableStateOf(initialPort.toIntOrNull() in 1..65535) }
            var scanEpoch by remember { mutableIntStateOf(0) }
            var pairing by remember { mutableStateOf(false) }
            var errorMessage by remember { mutableStateOf<String?>(null) }

            BackHandler(enabled = !pairing) { finishAndRemoveTask() }

            LaunchedEffect(scanEpoch, manualOverride) {
                if (manualOverride) return@LaunchedEffect
                observeLocalAdbEndpoint(this@ShizukuPairingWindow, pairing = true).collect { endpoint ->
                    if (endpoint != null && endpoint.port in 1..65535) {
                        port = endpoint.port.toString()
                        discoveredHost = endpoint.host
                        errorMessage = null
                    } else if (!manualOverride) {
                        port = ""
                        discoveredHost = null
                    }
                }
            }

            val portReady = port.toIntOrNull() in 1..65535
            val scanning = !manualOverride && !portReady
            ShizukuStandalonePromptRoot {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                errorMessage != null -> Color(0x2EFF4245)
                                portReady -> Color(0x2E30D158)
                                else -> Color(0x2E5AC8FA)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (pairing || (scanning && !portReady)) {
                        QuestActivityIndicator(size = 26.dp, animated = true)
                    } else {
                        Icon(
                            Icons.Rounded.Wifi,
                            contentDescription = null,
                            tint = when {
                                errorMessage != null -> ShizukuPromptRed
                                portReady -> Color(0xFF30D158)
                                else -> Color(0xFF5AC8FA)
                            },
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    when {
                        pairing -> "正在配对…"
                        portReady -> "输入配对码"
                        else -> "正在扫描配对服务"
                    },
                    color = ShizukuPromptLabel,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (portReady) {
                        "已扫描到本机配对端口 $port，输入六位配对码即可配对"
                    } else {
                        "请在开发者选项中打开「使用配对码配对设备」，扫描到后自动填入端口"
                    },
                    color = ShizukuPromptDescription,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
                errorMessage?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        err,
                        color = ShizukuPromptRed,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center
                    )
                }
                if (manualPort) {
                    Spacer(Modifier.height(12.dp))
                    QuestTextField(
                        value = port,
                        onValueChange = {
                            port = it.filter { c -> c in '0'..'9' }.take(5)
                            manualOverride = port.isNotEmpty()
                            errorMessage = null
                        },
                        label = "配对端口",
                        placeholder = "手动输入配对端口",
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
                Spacer(Modifier.height(14.dp))
                QuestVerificationCodeField(
                    value = code,
                    label = "六位配对码",
                    textColor = ShizukuPromptLabel,
                    onChange = {
                        code = it
                        errorMessage = null
                    }
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (manualPort) "隐藏端口" else "手动填端口",
                        color = Color(0xFF5AC8FA),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !pairing, role = Role.Button) { manualPort = !manualPort }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(
                        "重新扫描",
                        color = Color(0xFF5AC8FA),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !pairing, role = Role.Button) {
                                port = ""
                                discoveredHost = null
                                manualOverride = false
                                errorMessage = null
                                scanEpoch++
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    if (!portReady) {
                        Text(
                            "开发者设置",
                            color = Color(0xFF5AC8FA),
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !pairing, role = Role.Button) {
                                    ShizukuPromptBridge.onOpenDebuggingSettings?.invoke()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                ShizukuPromptDivider()
                Spacer(Modifier.height(10.dp))
                val canSubmit = !pairing && portReady && code.length == 6
                QuestPromptAction(
                    label = if (pairing) "配对中…" else "配对",
                    color = if (canSubmit) ShizukuPromptLabel else ShizukuPromptDescription.copy(alpha = 0.45f),
                    emphasized = true,
                    defaultAction = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canSubmit,
                    onClick = {
                        val portNum = port.toIntOrNull() ?: return@QuestPromptAction
                        val submitCode = code
                        val hostHint = discoveredHost
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                            errorMessage = "当前系统不支持无线调试配对"
                            return@QuestPromptAction
                        }
                        pairing = true
                        errorMessage = null
                        scope.launch {
                            try {
                                val controller = (application as OmniQuestApplication).container.shizuku
                                controller.pairWireless(portNum, submitCode, hostHint)
                                ShizukuPromptBridge.onPairingSucceeded?.invoke(portNum)
                                finishAndRemoveTask()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                Log.e("ShizukuPairingWindow", "Pairing failed on port=$portNum", e)
                                errorMessage = e.message ?: "无线配对失败（${e.javaClass.simpleName}）"
                                pairing = false
                            }
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "取消",
                    color = ShizukuPromptDescription,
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

/** Standalone Alert window for managing a Shizuku client app directly in one step. */
class ShizukuAppActionWindow : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(ShizukuPromptBridge.EXTRA_PKG) ?: return finishAndRemoveTask()
        val label = intent.getStringExtra(ShizukuPromptBridge.EXTRA_LABEL) ?: pkg
        val uid = intent.getIntExtra(ShizukuPromptBridge.EXTRA_UID, -1)
        val flags = intent.getIntExtra(ShizukuPromptBridge.EXTRA_FLAGS, 0)
        val isRoot = intent.getBooleanExtra(ShizukuPromptBridge.EXTRA_IS_ROOT, false)
        if (uid < 0) return finishAndRemoveTask()

        configureQuestGlass()
        val app = ShizukuApp(pkg, label, uid, flags)
        val mode = if (isRoot) "Root" else "ADB Shell"
        val currentStatus = when {
            app.flags and 2 != 0 -> "已授权"
            app.flags and 4 != 0 -> "已拒绝"
            else -> "未决定"
        }
        val decisions = ShizukuDecision.entries.filter { it.flags != app.flags }

        setContent {
            BackHandler { finishAndRemoveTask() }
            ShizukuStandalonePromptRoot {
                ShizukuStandaloneAppBadge(this@ShizukuAppActionWindow, app.packageName)
                Spacer(Modifier.height(14.dp))
                Text(
                    "更改 Shizuku 授权",
                    color = ShizukuPromptLabel,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "${app.label}（$currentStatus）\n允许后，该应用可使用 $mode 权限。",
                    color = ShizukuPromptDescription,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                ShizukuPromptDivider()
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    decisions.forEach { decision ->
                        val isDestructive = decision == ShizukuDecision.Deny
                        QuestPromptAction(
                            label = decision.label,
                            color = if (isDestructive) ShizukuPromptRed else ShizukuPromptLabel,
                            emphasized = true,
                            defaultAction = !isDestructive,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                ShizukuPromptBridge.onConfirmDecision?.invoke(app, decision)
                                finishAndRemoveTask()
                            }
                        )
                    }
                    QuestPromptAction(
                        label = "取消",
                        color = ShizukuPromptDescription,
                        emphasized = false,
                        defaultAction = false,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { finishAndRemoveTask() }
                    )
                }
            }
        }
    }
}

/** Standalone Double Alert window for confirming authorization changes (matches DoubleAlertWindow). */
class ShizukuConfirmWindow : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(ShizukuPromptBridge.EXTRA_PKG) ?: return finishAndRemoveTask()
        val label = intent.getStringExtra(ShizukuPromptBridge.EXTRA_LABEL) ?: pkg
        val uid = intent.getIntExtra(ShizukuPromptBridge.EXTRA_UID, -1)
        val flags = intent.getIntExtra(ShizukuPromptBridge.EXTRA_FLAGS, 0)
        val decisionName = intent.getStringExtra(ShizukuPromptBridge.EXTRA_DECISION) ?: return finishAndRemoveTask()
        val decision = ShizukuDecision.entries.firstOrNull { it.name == decisionName } ?: return finishAndRemoveTask()
        val isRoot = intent.getBooleanExtra(ShizukuPromptBridge.EXTRA_IS_ROOT, false)
        if (uid < 0) return finishAndRemoveTask()

        configureQuestGlass()
        val app = ShizukuApp(pkg, label, uid, flags)
        val mode = if (isRoot) "Root" else "ADB Shell"
        val isDestructive = decision == ShizukuDecision.Deny

        setContent {
            BackHandler { finishAndRemoveTask() }
            ShizukuStandalonePromptRoot {
                ShizukuStandaloneAppBadge(this@ShizukuConfirmWindow, app.packageName)
                Spacer(Modifier.height(14.dp))
                Text(
                    "更改 Shizuku 授权？",
                    color = ShizukuPromptLabel,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "${app.label}：${decision.label}。允许后，该应用可使用 $mode 权限。",
                    color = ShizukuPromptDescription,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                ShizukuPromptDivider()
                Spacer(Modifier.height(12.dp))
                QuestPromptAction(
                    label = "确认执行",
                    color = if (isDestructive) ShizukuPromptRed else ShizukuPromptLabel,
                    emphasized = true,
                    defaultAction = !isDestructive,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        ShizukuPromptBridge.onConfirmDecision?.invoke(app, decision)
                        finishAndRemoveTask()
                    }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "取消",
                    color = ShizukuPromptDescription,
                    emphasized = false,
                    defaultAction = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { finishAndRemoveTask() }
                )
            }
        }
    }
}
