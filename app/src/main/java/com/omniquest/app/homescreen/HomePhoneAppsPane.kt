package com.omniquest.app.homescreen

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import dev.questui.QuestActivityIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.MainActivity
import com.omniquest.app.OmniContainer
import com.omniquest.app.phonecast.OmniLinkAction
import com.omniquest.app.phonecast.OmniLinkPromptDialog
import com.omniquest.app.phonecast.PhoneAppInfo
import com.omniquest.app.phonecast.PhoneAspectMode
import kotlin.math.absoluteValue

private val PhoneIconGradients = listOf(
    listOf(Color(0xFF38BDF8), Color(0xFF2563EB)),
    listOf(Color(0xFF34D399), Color(0xFF059669)),
    listOf(Color(0xFFF472B6), Color(0xFFDB2777)),
    listOf(Color(0xFFA78BFA), Color(0xFF7C3AED)),
    listOf(Color(0xFFFBBF24), Color(0xFFD97706)),
    listOf(Color(0xFFFB7185), Color(0xFFE11D48)),
    listOf(Color(0xFF2DD4BF), Color(0xFF0D9488)),
    listOf(Color(0xFF818CF8), Color(0xFF4F46E5))
)

/**
 * VisionOS-native Phone Apps grid rendered inside the HomeScreen when [HomeFilter.PHONE] is active.
 * Clicking any app spawns an independent resizable [com.omniquest.app.phonecast.PhoneAppWindowActivity].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomePhoneAppsPane(
    language: HomeLanguage,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val controller = remember(context) { OmniContainer.get(context).phoneCast }
    val runtime by controller.runtime.collectAsState()
    val config by controller.config.collectAsState()
    var inspectingApp by remember { mutableStateOf<PhoneAppInfo?>(null) }

    fun openOmniLinkSettings() {
        context.startActivity(
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                putExtra("screen", "phonecast")
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 104.dp, end = 48.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Minimal VisionOS top status bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0x33000000))
                .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(22.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (runtime.connected) Color(0xFF34D399) else Color(0xFF94A3B8))
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (runtime.connected) {
                        val dev = runtime.activeDevice?.model ?: "Android 手机"
                        val bat = runtime.batteryPercent?.let { " · 电量 $it%" }.orEmpty()
                        "$dev$bat"
                    } else {
                        language("Phone not connected", "未连接手机")
                    },
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (runtime.connected) {
                        language(
                            "Tap any app to open in an independent resizable window",
                            "点击任意应用以独立可调比例窗口打开 · 长按设置比例"
                        )
                    } else {
                        language(
                            "Connect via OmniLink wireless debugging to browse phone apps here",
                            "通过 OmniLink 无线调试连接后，手机应用将自动同步至此"
                        )
                    },
                    color = Color(0xA6FFFFFF),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (runtime.connected) {
                PhoneHomePillButton(Icons.Rounded.Cast, language("Full Mirror", "整机镜像")) {
                    controller.openFullMirrorWindow(context)
                }
                PhoneHomePillButton(Icons.Rounded.PhotoCamera, language("Camera", "相机")) {
                    controller.openCameraPipWindow(context)
                }
                PhoneHomePillButton(Icons.Rounded.Refresh, language("Refresh", "刷新")) {
                    controller.refreshRemoteApps()
                }
            }
            PhoneHomePillButton(Icons.Rounded.Settings, "OmniLink") {
                openOmniLinkSettings()
            }
        }

        // Optional OTP verification code one-tap banner
        runtime.latestOtpBanner?.let { banner ->
            banner.otpCode?.let { otp ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0x4410B981))
                        .border(1.dp, Color(0x5534D399), RoundedCornerShape(18.dp))
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "收到手机验证码：$otp（${banner.appLabel}）",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    PhoneHomePillButton(Icons.Rounded.Smartphone, "一键复制") {
                        controller.copyToBothClipboards(otp)
                        controller.dismissOtpBanner()
                    }
                }
            }
        }

        // Main body
        if (!runtime.connected) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0x33000000))
                        .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(28.dp))
                        .padding(horizontal = 42.dp, vertical = 34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Smartphone,
                        contentDescription = null,
                        tint = Color(0xCCFFFFFF),
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = if (runtime.connecting) runtime.statusText else "连接手机，在空间中独立打开手机应用",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val lastSaved = config.savedDevices.firstOrNull()
                        if (lastSaved != null && !runtime.connecting) {
                            PhoneHomePillButton(
                                icon = Icons.Rounded.Smartphone,
                                label = "一键回连 ${lastSaved.model}",
                                primary = true
                            ) {
                                controller.connectToPhone(lastSaved.host, lastSaved.port, lastSaved.mDnsServiceName)
                            }
                        }
                        PhoneHomePillButton(
                            icon = Icons.Rounded.Settings,
                            label = "打开 OmniLink 连接管理",
                            primary = lastSaved == null
                        ) {
                            openOmniLinkSettings()
                        }
                    }
                }
            }
        } else if (runtime.loadingApps && runtime.remoteApps.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuestActivityIndicator(size = 32.dp, animated = true)
                    Text("正在拉取手机应用列表...", color = Color(0xCCFFFFFF), fontSize = 14.sp)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 128.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                items(runtime.remoteApps, key = { it.packageName }) { app ->
                    val palette = PhoneIconGradients[app.packageName.hashCode().absoluteValue % PhoneIconGradients.size]
                    val initials = app.label.trim().take(2).ifBlank { "A" }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .combinedClickable(
                                onClick = { controller.openPhoneAppWindow(app, context) },
                                onLongClick = { inspectingApp = app }
                            )
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(76.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(palette))
                                    .border(1.5.dp, Color(0x44FFFFFF), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = initials,
                                    color = Color.White,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (app.pinned) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xDD0F172A))
                                        .border(1.dp, Color(0x55FFFFFF), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Rounded.PushPin,
                                        contentDescription = null,
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = app.label,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    // Long-press quick per-app configuration dialog
    inspectingApp?.let { app ->
        val profile = config.appProfiles[app.packageName]
        val currentAspect = profile?.aspectMode ?: config.defaultAspectMode
        OmniLinkPromptDialog(
            title = app.label,
            message = "包名：${app.packageName}\n当前默认窗口比例：${currentAspect.label}",
            onDismissRequest = { inspectingApp = null },
            actions = listOf(
                OmniLinkAction(
                    label = "以独立窗口打开",
                    primary = true,
                    onClick = {
                        controller.openPhoneAppWindow(app, context)
                        inspectingApp = null
                    }
                ),
                OmniLinkAction(
                    label = if (app.pinned) "取消置顶" else "置顶到前排",
                    onClick = {
                        controller.togglePinApp(app.packageName)
                        inspectingApp = null
                    }
                )
            ) + PhoneAspectMode.entries.map { mode ->
                OmniLinkAction(
                    label = "默认比例：${mode.shortLabel}" + if (mode == currentAspect) " ✓" else "",
                    onClick = {
                        controller.updateAppProfile(app.packageName) { it.copy(aspectMode = mode) }
                        inspectingApp = null
                    }
                )
            } + OmniLinkAction(label = "关闭", onClick = { inspectingApp = null })
        )
    }
}

@Composable
private fun PhoneHomePillButton(
    icon: ImageVector,
    label: String,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (primary) Color(0xFFFFFFFF) else Color(0x22FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (primary) Color(0xFF0F172A) else Color.White,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            color = if (primary) Color(0xFF0F172A) else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

internal fun buildPhoneFallbackIcon(label: String, packageName: String): androidx.compose.ui.graphics.ImageBitmap {
    val size = 160
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(
            56 + (packageName.hashCode().absoluteValue % 120),
            90 + ((packageName.hashCode() / 7).absoluteValue % 100),
            160 + ((packageName.hashCode() / 13).absoluteValue % 80)
        )
    }
    canvas.drawCircle(size / 2f, size / 2f, size / 2f, bgPaint)
    val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 58f
        textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val ch = label.trim().take(1).ifBlank { "A" }
    val y = size / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(ch, size / 2f, y, textPaint)
    return bmp.asImageBitmap()
}
