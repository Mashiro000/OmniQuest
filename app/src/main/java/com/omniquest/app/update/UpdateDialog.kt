package com.omniquest.app.update

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.omniquest.app.BuildConfig
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialTokens
import dev.questui.QuestPrompt
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestSeparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun UpdateDialog(vm: OmniQuestViewModel) {
    val result by vm.updateChecker.availableUpdate.collectAsState()
    val update = result ?: return
    val context = LocalContext.current
    val tokens = LocalSpatialTokens.current
    val scope = rememberCoroutineScope()
    var queuing by remember(update) { mutableStateOf(false) }
    var downloadFailed by remember(update) { mutableStateOf(false) }

    Dialog(onDismissRequest = vm.updateChecker::dismiss) {
        QuestPrompt(
            title = "发现新版本",
            message = if (downloadFailed) "无法开始下载，请重试或用浏览器打开发布页面。"
            else "OmniQuest ${update.tag} 已发布。当前版本为 ${BuildConfig.VERSION_NAME}。",
            containerColor = tokens.panelBaseColor,
            modifier = Modifier.widthIn(min = 300.dp, max = 420.dp),
            badge = {
                Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = tokens.accentCyan)
            }
        ) {
            QuestSeparator()
            val apk = update.apk
            if (apk != null) {
                QuestPromptAction(
                    label = if (queuing) "正在加入下载…" else "下载 APK",
                    role = QuestPromptRole.PRIMARY,
                    onClick = {
                        if (!queuing) {
                            queuing = true
                            scope.launch {
                                val queued = withContext(Dispatchers.IO) {
                                    runCatching { queueUpdateDownload(context, apk) }.isSuccess
                                }
                                queuing = false
                                downloadFailed = !queued
                                if (queued) {
                                    vm.showNotice("已加入系统下载 · Download/${apk.name}")
                                    vm.updateChecker.dismiss()
                                }
                            }
                        }
                    }
                )
            }
            QuestPromptAction(
                label = "打开浏览器",
                role = if (apk == null) QuestPromptRole.PRIMARY else QuestPromptRole.SECONDARY,
                onClick = {
                    openGitHubPage(context, update.releaseUrl, vm)
                    vm.updateChecker.dismiss()
                }
            )
            QuestPromptAction(
                label = "稍后",
                role = QuestPromptRole.SECONDARY,
                onClick = vm.updateChecker::dismiss
            )
        }
    }
}

internal fun openGitHubPage(context: Context, url: String, vm: OmniQuestViewModel) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        vm.showNotice("无法打开浏览器")
    }
}


private fun queueUpdateDownload(context: Context, apk: ReleaseApk) {
    val manager = checkNotNull(context.getSystemService(DownloadManager::class.java))
    val preferences = context.getSharedPreferences("github_updates", Context.MODE_PRIVATE)
    val id = preferences.getLong(apk.url, -1L)
    if (id > 0) {
        val alreadyQueued = manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            cursor.moveToFirst() &&
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_FAILED
        } == true
        if (alreadyQueued) return
    }
    val request = DownloadManager.Request(Uri.parse(apk.url))
        .setTitle(apk.name)
        .setMimeType("application/vnd.android.package-archive")
        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, apk.name)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
    val downloadId = manager.enqueue(request)
    check(downloadId > 0L)
    preferences.edit().putLong(apk.url, downloadId).apply()
}
