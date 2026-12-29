package com.omniquest.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.appvolume.rememberAppIconBitmap
import com.omniquest.app.overview.StartupAdvice
import com.omniquest.app.overview.StartupAuditScanner
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.BootLaunchMode
import dev.questui.QuestToggle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 嵌入「应用管理 → 自启动管理」的完整自启动管理面板（匹配 SpatialMasterDetailShell 风格）：
 * 包含：OmniQuest 开机启动模式、第三方应用自启开关、系统与核心自启清单（风险确认）、一键恢复默认。
 */
@Composable
internal fun AppManagerStartupPane(vm: OmniQuestViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by vm.settings.collectAsState()
    val shizukuStatus by vm.container.shizuku.status.collectAsState()
    val adbState by vm.container.commandGateway.connectionState.collectAsState()
    val connected = shizukuStatus.connected || adbState == AdbConnectionState.CONNECTED
    val activeBootMode = settings.effectiveBootLaunchMode()

    var items by remember { mutableStateOf<List<StartupAppItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var writing by remember { mutableStateOf(false) }
    var filterTab by remember { mutableIntStateOf(0) } // 0: 第三方应用 1: 系统与核心
    var systemConfirmed by remember { mutableStateOf(false) }
    var askSystemConfirm by remember { mutableStateOf(false) }

    fun refresh() = scope.launch {
        loading = true
        try {
            val report = StartupAuditScanner(context, vm.container).scan(refreshGuard = false)
            items = report.items
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            vm.showNotice("无法读取自启动列表")
        } finally {
            loading = false
        }
    }

    LaunchedEffect(connected) {
        refresh()
    }

    fun toggleItem(item: StartupAppItem, allow: Boolean) {
        if (writing) return
        if (!connected) {
            vm.showNotice("修改自启动需要 Shizuku 或本机 ADB 连接")
            return
        }
        writing = true
        scope.launch {
            val ok = try {
                StartupAuditScanner(context, vm.container)
                    .setAllowed(item, allow, systemPage = systemConfirmed && item.system)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            writing = false
            if (ok) {
                items = items.map { if (it.packageName == item.packageName) it.copy(bootAllowed = allow) else it }
                vm.showNotice(if (allow) "已允许「${item.label}」开机自启" else "已禁止「${item.label}」开机自启")
            } else {
                vm.showNotice("系统未允许或未能核实「${item.label}」的自启修改")
                refresh()
            }
        }
    }

    if (askSystemConfirm) {
        AlertDialog(
            onDismissRequest = { askSystemConfirm = false },
            title = { Text("进入系统与核心自启？") },
            text = { Text("关闭系统服务自启可能导致桌面、追踪或输入法重启后异常，请谨慎操作。") },
            dismissButton = { TextButton(onClick = { askSystemConfirm = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    askSystemConfirm = false
                    systemConfirmed = true
                    filterTab = 1
                }) { Text("了解风险，继续") }
            },
        )
    }

    val thirdParty = remember(items) { items.filterNot { it.system } }
    val systemItems = remember(items) { items.filter { it.system } }
    val allowedCount = remember(thirdParty) { thirdParty.count { it.bootAllowed } }
    val blockedCount = remember(thirdParty) { thirdParty.count { !it.bootAllowed } }
    val shown = if (filterTab == 0) thirdParty else systemItems

    val cardShape = RoundedCornerShape(14.dp)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶部标题与操作
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("自启动管理", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (connected) {
                        "第三方允许 $allowedCount 项 · 已禁止 $blockedCount 项 · 系统核心 ${systemItems.size} 项"
                    } else {
                        "请先连接 Shizuku 或本机 ADB 以直接开关自启动项"
                    },
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CleanActionBtn(if (loading) "刷新中" else "刷新", enabled = !loading && !writing) { refresh() }
            }
        }

        // OmniQuest 自身开机启动模式（三态）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(Color.White.copy(alpha = 0.07f))
                .border(0.75.dp, Color.White.copy(alpha = 0.11f), cardShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(16.dp))
                Text("OmniQuest 开机启动", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    BootLaunchMode.OFF to "关闭",
                    BootLaunchMode.BACKGROUND_WAKE to "后台唤醒",
                    BootLaunchMode.OPEN_MAIN_WINDOW to "打开主窗口",
                ).forEach { (mode, label) ->
                    val selected = activeBootMode == mode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Color(0xFF0A84FF).copy(alpha = 0.85f) else Color.White.copy(alpha = 0.08f))
                            .clickable { vm.updateSettings { it.copy(bootLaunchMode = mode.code) } }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }

        // 分类筛选
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                0 to "第三方应用 (${thirdParty.size})",
                1 to "系统与核心 (${systemItems.size})",
            ).forEach { (idx, label) ->
                val selected = filterTab == idx
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                        .clickable {
                            if (idx == 1 && !systemConfirmed) askSystemConfirm = true
                            else filterTab = idx
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(label, color = if (selected) Color.White else Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                }
            }
        }

        // 应用自启动直接开关列表
        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("正在扫描开机自启动项…", color = Color.White.copy(alpha = 0.62f), fontSize = 13.sp)
            }

            shown.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("当前分类下没有检测到声明 BOOT_COMPLETED 的应用", color = Color.White.copy(alpha = 0.56f), fontSize = 13.sp)
            }

            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(shown, key = { it.packageName }) { item ->
                    StartupToggleRow(
                        item = item,
                        enabled = connected && !writing && item.appEnabled && (!item.isProtected || item.system),
                        onToggle = { allow -> toggleItem(item, allow) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StartupToggleRow(
    item: StartupAppItem,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val iconBitmap = rememberAppIconBitmap(item.packageName)
    val rowShape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color.White.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = item.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = if (item.system) Icons.Rounded.Shield else Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = item.label,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val badgeColor = when {
                    item.advice == StartupAdvice.DISABLE -> Color(0xFFFFB74D)
                    item.isProtected -> Color(0xFF60A5FA)
                    else -> Color.White.copy(alpha = 0.55f)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(badgeColor.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = if (item.isProtected) "保护" else item.advice.label,
                        color = badgeColor,
                        fontSize = 10.sp,
                    )
                }
            }
            Text(
                text = buildString {
                    append(item.packageName)
                    if (item.protectReason.isNotBlank()) {
                        append(" · ")
                        append(item.protectReason)
                    }
                },
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        QuestToggle(
            checked = item.bootAllowed,
            enabled = enabled,
            onCheckedChange = onToggle,
        )
    }
}
