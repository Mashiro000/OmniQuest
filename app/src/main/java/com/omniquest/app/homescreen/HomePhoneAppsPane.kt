package com.omniquest.app.homescreen

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.MainActivity
import com.omniquest.app.OmniContainer
import kotlin.math.absoluteValue

@Composable
internal fun HomePhoneConnectionPane(
    modifier: Modifier = Modifier,
    spatialWindow: EmbeddedHomeScreenWindow? = null,
) {
    val context = LocalContext.current
    val controller = remember(context) { OmniContainer.get(context).phoneCast }
    val runtime by controller.runtime.collectAsState()
    val config by controller.config.collectAsState()

    fun openOmniLinkSettings() {
        if (spatialWindow != null) {
            android.widget.Toast.makeText(context, "请在 2D OmniQuest 中连接手机", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        context.startActivity(
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                putExtra("screen", "phonecast")
            }
        )
    }

    Box(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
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
            val lastSaved = config.savedDevices.firstOrNull()
            Text(
                text = when {
                    runtime.connecting -> runtime.statusText.ifBlank { "正在自动连接 ${lastSaved?.model.orEmpty()}…" }
                    lastSaved != null -> "未连接到 ${lastSaved.model}"
                    else -> "连接手机，在空间中独立打开手机应用"
                },
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (lastSaved != null && !runtime.connecting) {
                    PhoneHomePillButton(
                        icon = Icons.Rounded.Smartphone,
                        label = "立即回连 ${lastSaved.model}",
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

@Composable
internal fun PhoneImportAction(pkg: String, modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Text("导入到 Quest", color = Color.White, fontSize = 12.sp,
        modifier = modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xDD21598B))
            .clickable { com.omniquest.app.phonecast.startImport(context,pkg) }.padding(8.dp))
}
