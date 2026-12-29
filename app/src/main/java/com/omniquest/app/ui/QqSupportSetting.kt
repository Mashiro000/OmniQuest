package com.omniquest.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialSettingRow
import kotlinx.coroutines.launch

private const val GROUP_NUMBER = "2156083222"
private const val QQ_PACKAGE = "com.tencent.mobileqq"
private const val GROUP_URI =
    "mqqapi://card/show_pslcard?src_type=internal&version=1&card_type=group&uin=$GROUP_NUMBER"

@Composable
internal fun QqSupportSetting(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val phone = vm.container.phoneCast
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }

    SpatialSettingRow(
        title = "QQ 群",
        subtitle = GROUP_NUMBER,
        showDivider = true,
        trailing = {
            SpatialActionButton(
                text = if (opening) "正在打开…" else "复制并打开",
                compact = true,
                enabled = !opening,
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("OmniQuest QQ 群", GROUP_NUMBER))
                    opening = true
                    scope.launch {
                        try {
                            val copied = "已复制群号 $GROUP_NUMBER"
                            val phoneOpened = phone.runtime.value.connected && phone.execPhoneShell(
                                "input keyevent KEYCODE_WAKEUP && am start -W " +
                                    "-a android.intent.action.VIEW -d '$GROUP_URI' -p $QQ_PACKAGE",
                                timeoutMs = 5_000L
                            ).getOrNull()?.lineSequence()?.any { it.trim() == "Status: ok" } == true

                            if (phoneOpened) {
                                vm.showNotice("$copied · 已在手机上打开 QQ 群")
                            } else {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GROUP_URI))
                                    .setPackage(QQ_PACKAGE)
                                val localOpened = try {
                                    context.startActivity(intent)
                                    true
                                } catch (_: ActivityNotFoundException) {
                                    false
                                }
                                vm.showNotice(if (localOpened) "$copied · 已在头显上打开 QQ 群" else copied)
                            }
                        } finally {
                            opening = false
                        }
                    }
                }
            )
        }
    )
}
