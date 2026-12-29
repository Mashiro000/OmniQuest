package com.omniquest.app.phonecast.protocol

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.omniquest.app.OmniContainer
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass

/**
 * Apple CarPlay 独立空间副屏窗口：
 * - 实时接收 iPhone 第二路副屏缩略地图流（stream type 111）；
 * - 叠加纯矢量导航转向指示 HUD（箭头 + 剩余距离 + 路名 + ETA，完全零非商用素材依赖）；
 * - 底部叠加当前播放音乐封面卡片（来自 iAP2 NowPlaying）。
 */
class CarPlayClusterHudWindowActivity : ComponentActivity() {
    companion object {
        fun launch(context: Context) {
            val intent = Intent(context, CarPlayClusterHudWindowActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val hub = OmniContainer.get(this).protocolHub

        setContent {
            QuestTheme {
                val runtime by hub.runtime.collectAsState()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xCC090D16))
                ) {
                    // 副屏实时缩略地图流（CarPlay stream type 111）
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            SurfaceView(ctx).apply {
                                holder.addCallback(object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                        hub.attachClusterSurface(holder.surface, width.coerceAtLeast(1), height.coerceAtLeast(1))
                                    }

                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                        hub.attachClusterSurface(holder.surface, width.coerceAtLeast(1), height.coerceAtLeast(1))
                                    }

                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                        hub.detachClusterSurface()
                                    }
                                })
                            }
                        }
                    )

                    // 顶部悬浮导航转向指示 HUD（纯矢量图标 + 距离 + 路名）
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xD80A101D), Color(0x660A101D), Color.Transparent)
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val g = runtime.guidance
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF0EA5E9).copy(alpha = 0.25f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = maneuverIcon(g.maneuverCode),
                                contentDescription = null,
                                tint = Color(0xFF7DD3FC),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (g.active) g.distanceText.ifBlank { "导航进行中" } else "CarPlay 空间副屏 HUD",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (g.active) {
                                    listOf(g.roadName, g.maneuverLabel, g.etaText)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · ")
                                } else if (runtime.clusterConnected) {
                                    "副屏缩略地图流已连接 · 开启导航后自动显示转向指示"
                                } else {
                                    "等待 CarPlay 副屏地图流（开始导航或切换地图后自动渲染）"
                                },
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable { finish() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }

                    // 底部悬浮音乐卡片
                    if (runtime.music.active) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(14.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xD6111827))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = runtime.music.title,
                                    color = Color.White,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (runtime.music.artist.isNotBlank()) {
                                    Text(
                                        text = runtime.music.artist,
                                        color = Color.White.copy(alpha = 0.68f),
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = if (runtime.music.playing) "播放中" else "已暂停",
                                color = Color(0xFF7DD3FC),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        OmniContainer.get(this).protocolHub.detachClusterSurface()
        super.onDestroy()
    }
}

private fun maneuverIcon(code: Int): ImageVector = when (code) {
    1, 6, 7 -> Icons.Rounded.TurnLeft
    2, 8, 9 -> Icons.Rounded.TurnRight
    4, 5 -> Icons.Rounded.UTurnLeft
    11, 12 -> Icons.Rounded.RoundaboutRight
    10 -> Icons.Rounded.Flag
    else -> Icons.Rounded.Navigation
}
