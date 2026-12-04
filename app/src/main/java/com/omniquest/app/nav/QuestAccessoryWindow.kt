package com.omniquest.app.nav

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.omniquest.core.designsystem.OmniQuestSpatialTheme

/**
 * 把一个 Composable 挂到**独立的系统窗口**（独立 Activity）里。
 *
 * 这是 visionOS「主窗口外的悬浮导航栏」在 Horizon OS 上的落地方式，参考 Animeko
 * 的 `QuestAccessoryWindow` / `QuestAccessoryActivity`：
 * 用 `FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_LAUNCH_ADJACENT` 起一个新窗口任务，
 * 面板尺寸由 AndroidManifest 里的 `<layout android:defaultWidth/defaultHeight>` 决定，
 * 由系统合成到真实空间里、钉在主窗口左侧跟随它。
 *
 * 内容通过进程内注册表传过去，因为两个 Activity 没有共享的 Compose 树。
 */
private val panels = mutableMapOf<Class<out QuestAccessoryActivity>, @Composable () -> Unit>()
private val closeCallbacks = mutableMapOf<Class<out QuestAccessoryActivity>, () -> Unit>()

@Composable
fun QuestAccessoryWindow(
    type: Class<out QuestAccessoryActivity>,
    onWindowClosed: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val current = rememberUpdatedState(content)
    val currentClose = rememberUpdatedState(onWindowClosed)

    DisposableEffect(context, type) {
        panels[type] = { current.value() }
        closeCallbacks[type] = { currentClose.value?.invoke() }
        val intent = android.content.Intent(context, type).addFlags(
            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                android.content.Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
        )
        runCatching { context.startActivity(intent) }
        onDispose {
            panels.remove(type)
            closeCallbacks.remove(type)
        }
    }
}

/**
 * 贴附型附属窗口的基类。
 *
 * 规则 2：贴附主窗口外侧的子窗口必须是**透明窗口 + 系统模糊**，
 * 材质由窗口自己的双层 Haze 负责，所以这里把所有系统装饰全部去掉：
 * 半透明窗口、透明背景、清除 `FLAG_DIM_BEHIND`，并申请系统级背景模糊
 * （`window.setBackgroundBlurRadius`，Horizon OS 上直接生效）。
 */
abstract class QuestAccessoryActivity(
    private val enableSystemBlur: Boolean = true
) : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (enableSystemBlur) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setTranslucent(true)
            window.setFormat(PixelFormat.TRANSLUCENT)
            window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                window.setBackgroundBlurRadius(80)
            }
        } else {
            window.setBackgroundDrawable(ColorDrawable(0xFF14181F.toInt()))
        }

        setContent {
            val panel = panels[javaClass]
            if (panel == null) {
                // 主窗口已经销毁、注册表被清空，这个窗口就不该继续存在。
                LaunchedEffect(Unit) { finishAndRemoveTask() }
            } else {
                // 规则 3：主窗口/子窗口材质视觉统一。
                // 这里用主窗口同步过来的材质参数建同一套 SpatialTokens，
                // 而不是退回 Material3 的 darkColorScheme，否则玻璃底色、
                // 文字层级、选中态都会跟主窗口对不上。
                OmniQuestSpatialTheme(
                    themeMode = QuestNavState.themeMode,
                    glassOpacity = QuestNavState.glassOpacity,
                    blurStrength = QuestNavState.blurStrength,
                    lowOverheadMode = QuestNavState.lowOverheadMode,
                    animationsEnabled = QuestNavState.animationsEnabled,
                    glassSpecularHighlight = QuestNavState.glassSpecularHighlight,
                    ambientColor = QuestNavState.ambientColor
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        panel()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        val stillMounted = panels.containsKey(javaClass)
        super.onDestroy()
        if (stillMounted && isFinishing) closeCallbacks[javaClass]?.invoke()
    }
}

/** 外部悬浮导航栏窗口。 */
class QuestNavActivity : QuestAccessoryActivity(enableSystemBlur = true)

/** 供主窗口判断自己是否跑在头显面板里（而不是普通 Android 设备）。 */
val LocalIsQuestPanel = staticCompositionLocalOf { true }

internal fun Activity.isHorizonOs(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isXrDevice()

private fun Activity.isXrDevice(): Boolean =
    packageManager.hasSystemFeature("android.hardware.vr.headtracking") ||
        packageManager.hasSystemFeature("com.oculus.feature.VIRTUAL_REALITY")
