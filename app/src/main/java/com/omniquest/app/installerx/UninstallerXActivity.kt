package com.omniquest.app.installerx

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.omniquest.app.OmniQuestApplication
import com.omniquest.app.shizuku.ShizukuStandalonePromptRoot
import dev.questui.QuestActivityIndicator
import dev.questui.configureQuestGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UninstallerXActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val controller = (application as OmniQuestApplication).container.installerX
        val pkg = (intent.data?.takeIf { it.scheme == "package" }?.schemeSpecificPart
            ?: intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME).takeIf { intent.action == "android.intent.action.SHOW_APP_INFO" }).orEmpty()
        setContent {
            ShizukuStandalonePromptRoot {
                val prefs by controller.store.preferences.collectAsState()
                val scope = rememberCoroutineScope()
                var target by remember { mutableStateOf<UninstallTargetInfo?>(null) }
                var loading by remember { mutableStateOf(true) }
                var busy by remember { mutableStateOf(false) }
                var done by remember { mutableStateOf(false) }
                var failure by remember { mutableStateOf<String?>(null) }
                var keepData by remember { mutableStateOf(prefs.uninstallKeepData) }
                var allUsers by remember { mutableStateOf(prefs.uninstallAllUsers) }
                val authorizer = prefs.defaultAuthorizer
                val standard = authorizer == InstallerXAuthorizer.NONE
                val systemUninstall = androidx.activity.compose.rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    busy = false
                    done = result.resultCode == RESULT_OK
                    failure = if (done) null else "系统卸载已取消或失败"
                    target?.let {
                        controller.store.addHistory(InstallerXHistoryItem(
                            operation = HistoryOperationType.UNINSTALL,
                            packageName = it.packageName,
                            appLabel = it.label,
                            fromVersion = it.versionName,
                            authorizer = InstallerXAuthorizer.NONE,
                            formatLabel = "UNINSTALL",
                            success = done,
                            errorSummary = failure
                        ))
                    }
                }
                LaunchedEffect(pkg) {
                    target = withContext(Dispatchers.IO) { controller.executor.loadUninstallTarget(pkg) }
                    target?.let { Log.i("InstallerX", "已读取卸载目标 · ${it.packageName} v${it.versionName}") }
                    loading = false
                }
                IxText("应用卸载")
                val app = target
                when {
                    loading -> QuestActivityIndicator(size = 26.dp, animated = true)
                    app == null -> IxText("找不到应用 $pkg")
                    done -> IxText("已卸载 ${app.label}")
                    else -> {
                        app.iconBitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(56.dp)) }
                        IxText(app.label)
                        IxText(app.packageName)
                        IxText("${app.versionName} (${app.versionCode}) · ${Formatter.formatFileSize(this@UninstallerXActivity, app.apkSizeBytes)}")
                        IxText(if (app.isSystemApp) "系统应用" else "用户应用")
                        IxToggle("保留数据", keepData && !standard, !busy && !standard) { keepData = it }
                        IxToggle("为所有用户卸载", allUsers && !standard, !busy && !standard) { allUsers = it }
                        failure?.let { IxError(it) }
                        if (busy) QuestActivityIndicator(size = 26.dp, animated = true)
                        Row {
                            IxButton("取消", { finish() }, !busy)
                            IxButton("卸载", {
                                busy = true
                                failure = null
                                if (standard) {
                                    runCatching {
                                        systemUninstall.launch(controller.executor.systemUninstallIntent(app.packageName))
                                    }.onFailure { failure = it.message; busy = false }
                                } else {
                                    scope.launch {
                                        controller.executor.uninstallPackage(app.packageName, app.label, app.versionName,
                                            keepData, allUsers, authorizer).onSuccess { done = true }
                                            .onFailure { failure = it.message ?: it.toString() }
                                        busy = false
                                    }
                                }
                            }, !busy)
                        }
                    }
                }
                if (done || (!loading && app == null)) IxButton("完成", { finish() })
            }
        }
    }
}
