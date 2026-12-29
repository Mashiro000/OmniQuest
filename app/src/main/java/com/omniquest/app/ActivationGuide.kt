package com.omniquest.app

import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.omniquest.app.shizuku.ShizukuController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ActivationGuide(controller: ShizukuController, port: Int, onBasic: () -> Unit) {
    val status by controller.status.collectAsState()
    val busy by controller.activating.collectAsState()
    val scope = rememberCoroutineScope()
    var warning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val activate by rememberUpdatedState {
        scope.launch {
            error = null
            try {
                controller.activateLocal(port)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "激活失败，请检查本机 ADB 端口或使用安装小帮手。\n${e.message.orEmpty()}"
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = Color(0xFF172131), contentColor = Color.White) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (status.external) {
                Text("已检测到外部 Shizuku", style = MaterialTheme.typography.headlineSmall)
                Button(onClick = { controller.requestExternalAccess().onFailure { error = "请在外部管理器中允许 OmniQuest" } }) {
                    Text("申请访问")
                }
            } else {
            Text("激活 OmniQuest 内置 Shizuku", style = MaterialTheme.typography.headlineSmall)
            Text("若系统弹窗无法点击，可尝试按已连接的蓝牙手柄 A 键或蓝牙键盘回车键确认。", color = Color(0xFFFFDA90))
            AndroidView(
                factory = { context ->
                    android.widget.Button(context).apply {
                        var blocked = false
                        setOnTouchListener { view, event ->
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) blocked = false
                            val mask = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
                            if (!blocked && (event.flags and mask) != 0) {
                                blocked = true
                                view.cancelPendingInputEvents()
                                view.isPressed = false
                                warning = true
                            }
                            blocked
                        }
                        setOnClickListener { if (!warning) activate() }
                    }
                },
                update = {
                    it.isEnabled = !busy
                    it.text = if (busy) "正在激活，请在系统弹窗中确认…" else "在头显上无线激活"
                }
            )
            Text("也可用已获调试授权的电脑打开「安装小帮手」，点击「一键激活权限」。激活后会自动进入主界面。")
            }
            Button(onClick = { controller.refresh() }, enabled = !busy) { Text("检测状态") }
            TextButton(enabled = !busy, onClick = onBasic) { Text("暂不激活，继续普通存储扫描", color = Color.White) }
            error?.let { Text(it, color = Color(0xFFFFB4AB)) }
        }
    }
    if (warning) {
        AlertDialog(
            onDismissRequest = { warning = false },
            text = { Text("检测到当前存在第三方悬浮窗（如截图翻译、QGO 等），会导致系统授权框无法点击。请先关闭悬浮窗，或使用电脑端‘安装小帮手’一键激活。") },
            confirmButton = { TextButton(onClick = { warning = false }) { Text("知道了") } }
        )
    }
}
