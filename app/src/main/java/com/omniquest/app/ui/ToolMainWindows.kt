package com.omniquest.app.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import java.util.UUID
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.activity.result.contract.ActivityResultContracts
import com.omniquest.app.webcast.QuestWebCast
import com.omniquest.app.webcast.WebCastSource
import com.omniquest.app.webcast.WebCastTarget
import android.media.projection.MediaProjectionConfig
import android.os.Build
import rikka.shizuku.Shizuku
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.installerx.InstallerXScreen
import com.omniquest.app.shizuku.ShizukuScreen
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.questui.configureQuestGlass

internal fun openToolWindow(context: Context, tool: String) {
    if (tool == "controlcenter") {
        context.startActivity(
            Intent(context, com.omniquest.app.homescreen.ControlCenterWindow::class.java)
                .setData(Uri.parse("omniquest://home/control-center"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        )
        return
    }
    if (tool == "qgo" || tool == "omniguard") {
        val screen = if (tool == "qgo") "qgo_hub" else "omniguard_hub"
        com.omniquest.app.nav.QuestNavState.navigate(com.omniquest.app.nav.TopLevelCategory.Overview, screen)
        context.startActivity(
            Intent(context, com.omniquest.app.MainActivity::class.java)
                .putExtra(com.omniquest.app.MainActivity.EXTRA_SCREEN, screen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        return
    }
    val activity = when (tool) {
        "homescreen" -> com.omniquest.app.homescreen.HomeScreenWindow::class.java
        "shizuku" -> ShizukuMainWindow::class.java
        "installerx" -> InstallerXMainWindow::class.java
        "appops" -> dev.izumi.appopsnext.MainActivity::class.java
        "keymapper" -> KeyMapperMainWindow::class.java
        "accessibility" -> AccessibilityManagerMainWindow::class.java
        "appvolume" -> AppVolumeMainWindow::class.java
        "omnifiles" -> OmniFilesMainWindow::class.java
        "phonecast" -> PhoneCastMainWindow::class.java
        "keyboard" -> KeyboardMainWindow::class.java
        "licenses" -> OpenSourceLicensesWindow::class.java
        else -> InstallerXMainWindow::class.java
    }
    val flags = if (tool == "homescreen") {
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
    } else {
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
    }
    context.startActivity(Intent(context, activity).addFlags(flags))
}

internal fun openAppOpsForPackage(context: Context, packageName: String) {
    context.startActivity(
        Intent(context, dev.izumi.appopsnext.MainActivity::class.java)
            .putExtra(dev.izumi.appopsnext.MainActivity.EXTRA_OPEN_PACKAGE, packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
    )
}

abstract class SpatialToolActivity : ComponentActivity() {
    protected val vm: OmniQuestViewModel by viewModels()
    protected open val wrapWithQuestTheme: Boolean = false
    protected open val enableSystemWindowBlur: Boolean = false

    @Composable
    protected abstract fun ToolContent()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            val settings by vm.settings.collectAsState()
            val ambientColor = com.omniquest.app.rememberSyncedAmbientColor(settings)
            if (enableSystemWindowBlur) {
                com.omniquest.app.SystemWindowBlur(window = window, lowOverheadMode = settings.lowOverheadMode)
            }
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
                val content: @Composable () -> Unit = {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalSpatialTokens.current.windowSurface)
                            .systemBarsPadding()
                    ) {
                        ToolContent()
                    }
                }
                if (wrapWithQuestTheme) {
                    dev.questui.QuestTheme(content = content)
                } else {
                    content()
                }
            }
        }
    }
}

class ShizukuMainWindow : SpatialToolActivity() {
    @Composable
    override fun ToolContent() = ShizukuScreen(vm.container)
}

class InstallerXMainWindow : SpatialToolActivity() {
    @Composable
    override fun ToolContent() = InstallerXScreen(vm)
}

class KeyMapperMainWindow : SpatialToolActivity() {
    companion object {
        const val SETUP_CONTROL_CENTER = "setup_control_center"
    }

    override fun onPause() {
        vm.container.keyMapper.stopRecordingKey()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (vm.container.keyMapper.handleActivityKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        if (vm.container.keyMapper.handleActivityGenericMotionEvent(ev)) {
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    @Composable
    override fun ToolContent() = com.omniquest.app.keymapper.KeyMapperScreen(vm, intent.getBooleanExtra(SETUP_CONTROL_CENTER, false))
}

class AppVolumeMainWindow : SpatialToolActivity() {
    @Composable
    override fun ToolContent() = com.omniquest.app.appvolume.AppVolumeScreen(vm)
}

class AccessibilityManagerMainWindow : SpatialToolActivity() {
    @Composable
    override fun ToolContent() = com.omniquest.app.accessibility.AccessibilityManagerScreen(vm)
}

class OmniFilesMainWindow : SpatialToolActivity() {
    override val wrapWithQuestTheme = true
    override val enableSystemWindowBlur = true

    @Composable
    override fun ToolContent() = com.omniquest.app.omnifiles.OmniFilesScreen(initialFolder = intent.getStringExtra("cleaner.folder"))
}

class KeyboardMainWindow : SpatialToolActivity() {
    override val wrapWithQuestTheme = true
    override val enableSystemWindowBlur = true

    @Composable
    override fun ToolContent() = com.omniquest.app.ime.OmniQuestKeyboardToolScreen()
}

class PhoneCastMainWindow : SpatialToolActivity() {
    override val enableSystemWindowBlur = true
    private var projectionTarget = WebCastTarget.DISPLAY
    private var adbWithAudio = false
    private val projectionConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            if (projectionTarget == WebCastTarget.SYSTEM_WINDOW) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("确认共享单个应用")
                    .setMessage("仅在系统刚才允许选择并且你已选中单个应用时继续。")
                    .setPositiveButton("已选单个应用") { _, _ ->
                        launchProjection(result.resultCode, data)
                    }
                    .setNegativeButton("取消") { _, _ -> cancelWebCast() }
                    .setOnCancelListener { cancelWebCast() }
                    .show()
            } else launchProjection(result.resultCode, data)
        } else cancelWebCast()
    }
    private val audioConsent = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && adbWithAudio) {
            QuestWebCast.reportError("要在 ADB 投屏中同步内部声音，请允许录音权限；也可关闭声音同步后继续")
        } else requestWebCastProjection()
    }

    private fun cancelWebCast() {
        QuestWebCast.reportError("未获得投屏授权")
    }

    private fun launchProjection(resultCode: Int, data: Intent) {
        runCatching { QuestWebCast.start(this, resultCode, data, projectionTarget, adbWithAudio) }
            .onFailure { QuestWebCast.reportError("无法启动投屏服务") }
    }

    private fun switchToProjection() {
        if (!QuestWebCast.state.value.running) return
        QuestWebCast.stop(this)
        lifecycleScope.launch {
            val stopped = withTimeoutOrNull(4000) { QuestWebCast.state.first { !it.running && !it.starting } }
            if (stopped == null) return@launch
            QuestWebCast.updateConfig(this@PhoneCastMainWindow) { it.copy(source = WebCastSource.PROJECTION) }
            startWebCast()
        }
    }

    private fun startWebCast() {
        if (!QuestWebCast.markStarting()) return
        val config = QuestWebCast.config.value
        projectionTarget = config.target
        adbWithAudio = false
        if (projectionTarget == WebCastTarget.SYSTEM_WINDOW) {
            if (Build.VERSION.SDK_INT < 34) QuestWebCast.reportError("当前系统不支持应用窗口选择")
            else requestWebCastProjection()
            return
        }
        if (config.source == WebCastSource.ADB) {
            if (!config.captureAudio) {
                runCatching { QuestWebCast.startAdb(this) }
                    .onFailure { QuestWebCast.reportError("无法启动 ADB 录屏") }
                return
            }
            adbWithAudio = true
        }
        if (config.captureAudio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            runCatching { audioConsent.launch(Manifest.permission.RECORD_AUDIO) }
                .onFailure { QuestWebCast.reportError("无法打开录音授权") }
        } else requestWebCastProjection()
    }

    private fun requestWebCastProjection() {
        runCatching {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val intent = if (Build.VERSION.SDK_INT >= 34) {
                val config = if (projectionTarget == WebCastTarget.DISPLAY) MediaProjectionConfig.createConfigForDefaultDisplay()
                    else MediaProjectionConfig.createConfigForUserChoice()
                manager.createScreenCaptureIntent(config)
            } else manager.createScreenCaptureIntent()
            projectionConsent.launch(intent)
        }.onFailure { QuestWebCast.reportError("无法打开系统投屏授权") }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("web_cast_projection_target", projectionTarget.name)
        outState.putBoolean("web_cast_adb_audio", adbWithAudio)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        projectionTarget = savedInstanceState?.getString("web_cast_projection_target")
            ?.let { WebCastTarget.valueOf(it) } ?: WebCastTarget.DISPLAY
        adbWithAudio = savedInstanceState?.getBoolean("web_cast_adb_audio") ?: false
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ToolContent() {
        com.omniquest.app.phonecast.PhoneCastScreen(
            onStartWebCast = ::startWebCast,
            onSwitchToProjection = ::switchToProjection
        )
    }
}
