package com.omniquest.app.ui.cleaner

import com.omniquest.app.ui.OrganicMeshPalettes
import com.omniquest.app.ui.PageGlassIcon
import com.omniquest.app.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class CleanerToolTile(
    val route: CleanerRoute,
    val title: String,
    val description: String,
    val actionLabel: String,
    val icon: ImageVector,
    val iconStart: Color,
    val iconEnd: Color,
    val isNew: Boolean = false
)

/**
 * CleanMyMac「我的工具」风格的独立清理工具页（已去除与「空间透镜」「垃圾清理」重复的入口）：
 * - 精简为 8 个零重复的高价值专项工具
 * - 针对 Quest VR 头显优化字号、卡片高度与操作按钮尺寸，确保文字清晰无截断
 */
@Composable
internal fun CleanerToolsGridView(
    onOpenTool: (CleanerRoute) -> Unit
) {
    var query by remember { mutableStateOf("") }

    val tools = remember {
        listOf(
            CleanerToolTile(
                route = CleanerRoute.STORAGE_ANALYSIS,
                title = "幽灵空间拆解",
                description = "核对实际已用空间，区分游戏、应用缓存、共享文件和未归因占用。",
                actionLabel = "分析",
                icon = Icons.Rounded.Storage,
                iconStart = Color(0xFF38BDF8),
                iconEnd = Color(0xFF2563EB)
            ),
            CleanerToolTile(
                route = CleanerRoute.SIDELOAD,
                title = "侧载与 Mod 生态清理",
                description = "逐项复核侧载临时包、孤儿 OBB、ModData 残留及分包。重复副本可在重复文件中核对。",
                actionLabel = "复核",
                icon = Icons.Rounded.Apps,
                iconStart = Color(0xFFFBBF24),
                iconEnd = Color(0xFFD97706)
            ),
            CleanerToolTile(
                route = CleanerRoute.APP_CLEANER,
                title = "应用专项清理",
                description = "按应用查看缓存、残留与总占用，支持单应用深度扫描与分析。",
                actionLabel = "打开",
                icon = Icons.Rounded.Apps,
                iconStart = Color(0xFF34D399),
                iconEnd = Color(0xFF059669)
            ),
            CleanerToolTile(
                route = CleanerRoute.DUPLICATE_FILES,
                title = "重复文件清理",
                description = "通过 SHA-256 校验重复安装包、视频与压缩包，每组至少保留一份。",
                actionLabel = "扫描",
                icon = Icons.Rounded.ContentCopy,
                iconStart = Color(0xFFFBBF24),
                iconEnd = Color(0xFFD97706)
            ),
            CleanerToolTile(
                route = CleanerRoute.LARGE_FILES,
                title = "大文件管理",
                description = "按自定义阈值定位大型闲置文件，个人媒体与游戏存档只读保护。",
                actionLabel = "查看",
                icon = Icons.Rounded.Storage,
                iconStart = Color(0xFF2DD4BF),
                iconEnd = Color(0xFF0D9488)
            ),
            CleanerToolTile(
                route = CleanerRoute.GAME_SPACE,
                title = "游戏空间分析",
                description = "拆解 VR 游戏安装体积、OBB、数据与缓存，严格锁定游戏存档与 Mod。",
                actionLabel = "查看",
                icon = Icons.Rounded.SportsEsports,
                iconStart = Color(0xFFA78BFA),
                iconEnd = Color(0xFF7C3AED)
            ),
            CleanerToolTile(
                route = CleanerRoute.MEDIA_ANALYSIS,
                title = "Quest 录屏瘦身",
                description = "筛选不足 5 秒的短片，查看大录屏排行，通过 OmniLink 转存。",
                actionLabel = "查看",
                icon = Icons.Rounded.PermMedia,
                iconStart = Color(0xFFFB7185),
                iconEnd = Color(0xFFE11D48)
            ),
            CleanerToolTile(
                route = CleanerRoute.SMART_RECLAIM,
                title = "智能腾空间",
                description = "输入目标可用空间，优先推荐低风险清理项，绝不降低安全保护标准。",
                actionLabel = "规划",
                icon = Icons.Rounded.AutoFixHigh,
                iconStart = Color(0xFF4ADE80),
                iconEnd = Color(0xFF16A34A),
                isNew = true
            ),
            CleanerToolTile(
                route = CleanerRoute.HISTORY_HUB,
                title = "清理记录与回收站",
                description = "回溯清理历史、管理忽略保护名单，以及恢复或彻底清空回收站。",
                actionLabel = "打开",
                icon = Icons.Rounded.DeleteOutline,
                iconStart = Color(0xFF60A5FA),
                iconEnd = Color(0xFF2563EB)
            ),
            CleanerToolTile(
                route = CleanerRoute.SETTINGS,
                title = "清理高级设置",
                description = "统一管理在线规则库、AI 智能判断、忽略名单、自动扫描与保留策略。",
                actionLabel = "设置",
                icon = Icons.Rounded.Settings,
                iconStart = Color(0xFFFB923C),
                iconEnd = Color(0xFFEA580C)
            )
        )
    }

    val filtered = remember(query, tools) {
        val q = query.trim()
        if (q.isEmpty()) tools
        else tools.filter { it.title.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PageGlassIcon(R.id.ic_glass_cleaner_tools, OrganicMeshPalettes.Startup, 108.dp,
                com.omniquest.app.ui.LiquidGlassPreset.TILE)
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "清理工具",
                    color = Color.White,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = "专注于高效的专项清理与空间维护工具，已与「垃圾清理」「空间透镜」清晰分工。",
                    color = Color.White.copy(alpha = 0.74f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }

            Spacer(Modifier.width(24.dp))

            Row(
                modifier = Modifier
                    .width(240.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.62f),
                    modifier = Modifier.size(18.dp)
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("搜索工具…", color = Color.White.copy(alpha = 0.52f), fontSize = 14.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 恢复 3 列等高卡片网格（与 CleanMyMac 视觉比例一致，同时保持大号清晰按钮）
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(filtered, key = { it.route.name }) { tile ->
                CleanMyMacToolCard(
                    tile = tile,
                    onClick = { onOpenTool(tile.route) }
                )
            }
        }
    }
}

@Composable
private fun CleanMyMacToolCard(
    tile: CleanerToolTile,
    onClick: () -> Unit
) {
    val cardBg = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.06f))
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(196.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .clickable(onClick = onClick)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(tile.iconStart.copy(alpha = 0.85f), tile.iconEnd.copy(alpha = 0.85f))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = tile.icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (tile.isNew) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFC084FC).copy(alpha = 0.24f))
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text("推荐", color = Color(0xFFE9D5FF), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = tile.title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = tile.description,
                    color = Color.White.copy(alpha = 0.66f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(onClick = onClick)
                    .padding(horizontal = 16.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tile.actionLabel,
                    color = Color.White.copy(alpha = 0.94f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
