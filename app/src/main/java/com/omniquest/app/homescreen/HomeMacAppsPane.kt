package com.omniquest.app.homescreen

import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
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
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.MainActivity
import com.omniquest.app.phonecast.MacCompanionClient

@Composable
internal fun HomeMacConnectionPane(
    modifier: Modifier = Modifier,
    spatialWindow: EmbeddedHomeScreenWindow? = null,
) {
    val context = LocalContext.current
    val desktopState by MacCompanionClient.state.collectAsState()

    fun openOmniLinkSettings() {
        if (spatialWindow != null) {
            android.widget.Toast.makeText(context, "请在 2D OmniQuest → OmniLink 中连接 Mac", android.widget.Toast.LENGTH_SHORT).show()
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
                imageVector = Icons.Rounded.LaptopMac,
                contentDescription = null,
                tint = Color(0xCCFFFFFF),
                modifier = Modifier.size(44.dp)
            )
            val lastSaved = desktopState.savedHosts.firstOrNull()
            Text(
                text = when {
                    desktopState.connecting -> desktopState.statusText.ifBlank { "正在连接 ${lastSaved?.hostName.orEmpty()}…" }
                    lastSaved != null -> "未连接到 ${lastSaved.hostName}"
                    else -> "连接 Mac，在主屏幕直接打开启动台应用"
                },
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (lastSaved != null && !desktopState.connecting) {
                    MacHomePillButton(
                        icon = Icons.Rounded.Computer,
                        label = "免码重连 ${lastSaved.hostName}",
                        primary = true
                    ) {
                        MacCompanionClient.connectWithSavedToken(context, lastSaved)
                    }
                }
                MacHomePillButton(
                    icon = Icons.Rounded.Settings,
                    label = "打开 OmniLink 电脑互联",
                    primary = lastSaved == null
                ) {
                    openOmniLinkSettings()
                }
            }
        }
    }
}

@Composable
private fun MacHomePillButton(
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

internal fun decodeMacAppIconBase64(b64: String): ImageBitmap? {
    if (b64.isBlank()) return null
    return runCatching {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}
