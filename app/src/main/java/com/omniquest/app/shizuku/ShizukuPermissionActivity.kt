package com.omniquest.app.shizuku

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import dev.questui.QuestPromptAction
import dev.questui.configureQuestGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED
import rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME

/**
 * Standalone Horizon OS Triple-Alert window for app Shizuku permission requests,
 * matching `vision os design for quest/sample` TripleAlertWindow.
 */
class ShizukuPermissionActivity : ComponentActivity() {
    private var replied = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action != "$packageName.intent.action.REQUEST_PERMISSION") {
            finishAndRemoveTask()
            return
        }
        val uid = intent.getIntExtra("uid", -1)
        val pid = intent.getIntExtra("pid", -1)
        val request = intent.getIntExtra("requestCode", -1)
        @Suppress("DEPRECATION")
        val requestedApp = intent.getParcelableExtra<android.content.pm.ApplicationInfo>("applicationInfo")
        val pkg = requestedApp?.packageName
        if (uid < 10_000 || pid <= 0 || request < 0 || pkg == null ||
            packageManager.getPackagesForUid(uid)?.contains(pkg) != true
        ) {
            finishAndRemoveTask()
            return
        }
        configureQuestGlass()
        val appLabel = runCatching { requestedApp.loadLabel(packageManager).toString() }.getOrDefault(pkg)
        lifecycleScope.launch {
            repeat(24) {
                val service = Shizuku.getBinder()?.takeIf { it.pingBinder() }
                    ?.let(IShizukuService.Stub::asInterface)
                if (service != null) {
                    showAuthorizationPrompt(service, uid, pid, request, appLabel, pkg)
                    return@launch
                }
                delay(125)
            }
            finishAndRemoveTask()
        }
    }

    private fun showAuthorizationPrompt(
        service: IShizukuService,
        uid: Int,
        pid: Int,
        request: Int,
        appLabel: String,
        pkg: String
    ) {
        fun reply(allowed: Boolean, once: Boolean) {
            if (replied) return
            replied = true
            runCatching {
                service.dispatchPermissionConfirmationResult(uid, pid, request, Bundle().apply {
                    putBoolean(REQUEST_PERMISSION_REPLY_ALLOWED, allowed)
                    putBoolean(REQUEST_PERMISSION_REPLY_IS_ONETIME, once)
                })
            }
            finishAndRemoveTask()
        }

        val mode = if (Shizuku.getUid() == 0) "Root" else "ADB Shell"

        setContent {
            BackHandler { reply(false, true) }
            ShizukuStandalonePromptRoot {
                ShizukuStandaloneAppBadge(this@ShizukuPermissionActivity, pkg)
                Spacer(Modifier.height(14.dp))
                Text(
                    "允许「$appLabel」？",
                    color = ShizukuPromptLabel,
                    fontSize = 19.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "$pkg 请求访问头显的 $mode 权限。",
                    color = ShizukuPromptDescription,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                ShizukuPromptDivider()
                Spacer(Modifier.height(12.dp))
                QuestPromptAction(
                    label = "始终允许",
                    color = ShizukuPromptLabel,
                    emphasized = true,
                    defaultAction = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { reply(true, false) }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "仅此一次",
                    color = ShizukuPromptLabel,
                    emphasized = true,
                    defaultAction = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { reply(true, true) }
                )
                Spacer(Modifier.height(8.dp))
                QuestPromptAction(
                    label = "拒绝",
                    color = ShizukuPromptRed,
                    emphasized = true,
                    defaultAction = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { reply(false, false) }
                )
            }
        }
    }
}
