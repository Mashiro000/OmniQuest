package com.omniquest.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialHazeState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import com.omniquest.core.designsystem.OmniVisionMenuSurface
import com.omniquest.core.designsystem.VisionPopoverCloseTween
import com.omniquest.core.designsystem.VisionPopoverOpenSpring
import com.omniquest.core.designsystem.visionPopoverOpacity
import com.omniquest.core.designsystem.visionPopoverScale
import kotlinx.coroutines.launch

private const val FIRST_LAUNCH_PREFS = "omniquest_ui_flags"
private const val KEY_QQ_DIALOG_SHOWN = "first_launch_qq_dialog_shown"
private const val QQ_GROUP_NUMBER = "2156083222"
private const val QQ_PACKAGE_NAME = "com.tencent.mobileqq"
private const val QQ_GROUP_URI =
    "mqqapi://card/show_pslcard?src_type=internal&version=1&card_type=group&uin=$QQ_GROUP_NUMBER"

/**
 * 首次启动 QQ 交流群招募测试浮层（完全复用 OmniFiles 无色雾面玻璃菜单规范）：
 * - 实时 Haze 模糊 + SoftLight / ColorDodge 玻璃高光与厚度 + 外侧柔和阴影
 * - 空间纵深上浮/下沉 + 光学去模糊过渡
 * - 标准 OmniVisionMenuDivider + OmniVisionMenuRow 交互菜单项
 */
@Composable
internal fun FirstLaunchQqGroupDialogHost(vm: OmniQuestViewModel, afterDismiss: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(FIRST_LAUNCH_PREFS, Context.MODE_PRIVATE)
    }
    var visible by remember {
        mutableStateOf(!prefs.getBoolean(KEY_QQ_DIALOG_SHOWN, false))
    }
    var mounted by remember { mutableStateOf(visible) }

    val progress = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible) {
            if (!mounted) progress.snapTo(0f)
            mounted = true
            progress.animateTo(1f, VisionPopoverOpenSpring)
        } else if (mounted) {
            progress.animateTo(0f, VisionPopoverCloseTween)
            mounted = false
        }
    }

    if (!mounted) {
        afterDismiss()
        return
    }

    val scope = rememberCoroutineScope()
    val tokens = LocalSpatialTokens.current
    val hazeState = LocalSpatialHazeState.current
    val phone = vm.container.phoneCast
    var opening by remember { mutableStateOf(false) }

    fun markShownAndDismiss() {
        prefs.edit().putBoolean(KEY_QQ_DIALOG_SHOWN, true).apply()
        visible = false
    }

    val textPrimary = if (tokens.isDark) Color.White.copy(alpha = 0.96f) else Color(0xFF0F172A)
    val textSecondary = if (tokens.isDark) Color.White.copy(alpha = 0.72f) else Color(0xFF334155)

    val curProgress = progress.value
    val curScale = visionPopoverScale(curProgress)
    val curAlpha = visionPopoverOpacity(curProgress)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.08f * curAlpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { markShownAndDismiss() }
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        OmniVisionMenuSurface(
            hazeState = hazeState,
            cornerRadius = 26.dp,
            drawOwnBackdrop = false,
            modifier = Modifier
                .width(376.dp)
                .graphicsLayer {
                    scaleX = curScale
                    scaleY = curScale
                    alpha = curAlpha
                    transformOrigin = TransformOrigin.Center
                }
                .background(tokens.panelBaseColor.copy(alpha = 1f), RoundedCornerShape(26.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Groups,
                    contentDescription = null,
                    tint = textPrimary,
                    modifier = Modifier.size(22.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "欢迎使用 OmniQuest",
                        color = textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "QQ 交流群：$QQ_GROUP_NUMBER",
                        color = textSecondary,
                        fontSize = 12.5.sp
                    )
                }
            }
            Text(
                text = "目前 OmniQuest 由我一个人维护开发，手头设备有限，很难把所有机型和场景都测全。如果你愿意帮忙参与测试、反馈 Bug 或提建议，欢迎加群交流。",
                color = textSecondary,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = if (opening) "正在打开 QQ 群…" else "复制群号并打开",
                leadingIcon = Icons.Rounded.ContentCopy,
                enabled = !opening,
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("OmniQuest QQ 群", QQ_GROUP_NUMBER))
                    opening = true
                    scope.launch {
                        try {
                            val copied = "已复制群号 $QQ_GROUP_NUMBER"
                            val phoneOpened = phone.runtime.value.connected && phone.execPhoneShell(
                                "input keyevent KEYCODE_WAKEUP && am start -W " +
                                    "-a android.intent.action.VIEW -d '$QQ_GROUP_URI' -p $QQ_PACKAGE_NAME",
                                timeoutMs = 5_000L
                            ).getOrNull()?.lineSequence()?.any { it.trim() == "Status: ok" } == true

                            if (phoneOpened) {
                                vm.showNotice("$copied · 已在手机上打开 QQ 群")
                            } else {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(QQ_GROUP_URI))
                                    .setPackage(QQ_PACKAGE_NAME)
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
                            markShownAndDismiss()
                        }
                    }
                }
            )
            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = "下次再说",
                leadingIcon = Icons.Rounded.Close,
                onClick = { markShownAndDismiss() }
            )
        }
    }
}
