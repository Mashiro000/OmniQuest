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
    val activity = when (tool) {
        "homescreen" -> com.omniquest.app.homescreen.HomeScreenWindow::class.java
        "shizuku" -> ShizukuMainWindow::class.java
        "installerx" -> InstallerXMainWindow::class.java
        "appops" -> dev.izumi.appopsnext.MainActivity::class.java
        "keymapper" -> KeyMapperMainWindow::class.java
        "appvolume" -> AppVolumeMainWindow::class.java
        "qgo" -> OptimizerMainWindow::class.java
        "phonecast" -> PhoneCastMainWindow::class.java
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

abstract class ToolMainWindow : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()
    protected abstract val shizuku: Boolean

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            val settings by vm.settings.collectAsState()
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity
            ) {
                // Full-bleed edge-to-edge VisionOS split-pane glass panel (no duplicate top nav bar)
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(LocalSpatialTokens.current.windowSurface)
                        .systemBarsPadding()
                ) {
                    if (shizuku) {
                        ShizukuScreen(vm.container)
                    } else {
                        InstallerXScreen(vm)
                    }
                }
            }
        }
    }
}

class ShizukuMainWindow : ToolMainWindow() {
    override val shizuku = true
}

class InstallerXMainWindow : ToolMainWindow() {
    override val shizuku = false
}

class KeyMapperMainWindow : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (vm.container.keyMapper.handleActivityKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            val settings by vm.settings.collectAsState()
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(LocalSpatialTokens.current.windowSurface)
                        .systemBarsPadding()
                ) {
                    com.omniquest.app.keymapper.KeyMapperScreen(vm)
                }
            }
        }
    }
}

class AppVolumeMainWindow : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            val settings by vm.settings.collectAsState()
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(LocalSpatialTokens.current.windowSurface)
                        .systemBarsPadding()
                ) {
                    com.omniquest.app.appvolume.AppVolumeScreen(vm)
                }
            }
        }
    }
}

class OptimizerMainWindow : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        setContent {
            val settings by vm.settings.collectAsState()
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(LocalSpatialTokens.current.windowSurface)
                        .systemBarsPadding()
                ) {
                    com.omniquest.app.qgo.QgoScreen(vm)
                }
            }
        }
    }
}

class PhoneCastMainWindow : ComponentActivity() {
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
            if (!Shizuku.pingBinder()) {
                QuestWebCast.reportError("请先在 Shizuku 工具中启动服务")
                return
            }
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

    private val vm: OmniQuestViewModel by viewModels()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("web_cast_projection_target", projectionTarget.name)
        outState.putBoolean("web_cast_adb_audio", adbWithAudio)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionTarget = savedInstanceState?.getString("web_cast_projection_target")
            ?.let { WebCastTarget.valueOf(it) } ?: WebCastTarget.DISPLAY
        adbWithAudio = savedInstanceState?.getBoolean("web_cast_adb_audio") ?: false
        configureQuestGlass()
        setContent {
            val settings by vm.settings.collectAsState()
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(LocalSpatialTokens.current.windowSurface)
                        .systemBarsPadding()
                ) {
                    com.omniquest.app.phonecast.PhoneCastScreen(onStartWebCast = ::startWebCast)
                }
            }
        }
    }
}
