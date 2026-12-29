package com.omniquest.app.ui.cleaner

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.cleaner.*
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.ui.CleanActionBtn
import com.omniquest.app.ui.formatCleanerBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AppCacheDialog(
    context: Context, shell: ShizukuController, result: CleanerUnifiedScanResult,
    onRefresh: () -> Unit, onDismiss: () -> Unit,
    allowedPackages: Set<String>? = null,
    safeNow: (suspend (String) -> Boolean)? = null,
    exclusive: suspend (suspend () -> String) -> String
) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<PackageCaches?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var targets by remember { mutableStateOf(emptyList<PackageCache>()) }
    var checked by remember { mutableStateOf(emptySet<String>()) }
    var changed by remember { mutableStateOf(false) }
    LaunchedEffect(result.scannedAtMs, revision) {
        data = null
        try {
            checked = emptySet()
            data = result.packageCaches?.takeIf { revision == 0 } ?: appCacheStats(context, shell, result)
            page = 0
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "无法获取应用列表，点击刷新重试" }
    }
    val close: () -> Unit = {
        if (!busy) {
            if (targets.isNotEmpty()) targets = emptyList()
            else {
                onDismiss()
                if (changed) onRefresh()
            }
        }
    }
    BackHandler(onBack = close)
    val selected = targets
    val stats = data
    CleanerModalOverlay(
        title = "按应用查看缓存",
        subtitle = "系统统计可能包含外部缓存，不计入文件清理推荐。外部容量仅含本轮已读的标准缓存。",
        onDismiss = close,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selected.isEmpty()) {
                    CleanActionBtn("复核已选 (${checked.size})", enabled = checked.isNotEmpty()) {
                        targets = stats?.rows.orEmpty().filter { it.pkg in checked }
                    }
                    CleanActionBtn("上一页", enabled = page > 0) { page-- }
                    CleanActionBtn("下一页", enabled = (page+1)*6 < (stats?.rows?.size ?: 0)) { page++ }
                    CleanActionBtn("刷新统计") { message = ""; revision++ }
                }
                CleanActionBtn("返回", enabled = !busy, onClick = close)
            }
        }
    ) {
        if (message.isNotBlank()) Text(message, color = Color.White)
        if (selected.isNotEmpty()) {
            Text("清除以下 ${selected.size} 个应用的缓存？", color = Color.White)
            Text(selected.joinToString("\n") { "${it.label} · ${it.pkg}" }, color = Color.White)
            Text("系统将清除此应用的缓存，可能同时影响外部缓存及近期文件，不能撤销，之后可能需要重新下载资源。", color = Color.White)
            CleanActionBtn(if (busy) "正在处理…" else "确认仅清缓存", enabled = !busy) {
                busy = true
                scope.launch {
                    try {
                        message = exclusive {
                            selected.map { target ->
                                if ((allowedPackages != null && target.pkg !in allowedPackages) ||
                                    safeNow?.invoke(target.pkg) == false) "${target.label} · 已保护或状态未知，跳过"
                                else clearPackageCaches(context, shell, listOf(target)).single()
                            }.joinToString("\n")
                        }
                        changed = true
                        revision++
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { message = e.message ?: "执行失败，请重新检查权限" }
                    finally { busy = false; targets = emptyList() }
                }
            }
        } else if (stats == null) {
            if (message.isEmpty()) Text("正在核对系统统计…", color = Color.White)
        } else {
            if (!stats.authorized) {
                Text("使用情况访问权限不足。授权后请刷新统计。", color = Color(0xFFFFDA92))
                CleanActionBtn("打开系统授权设置") {
                    try { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    catch (_: Exception) { message = "设备未提供此授权页面" }
                }
            }
            if (!stats.cacheOnly) Text("未检测到系统按应用清缓存能力", color = Color.White)
            if (changed) Text("外部缓存为操作前的扫描结果，返回后重新扫描。", color = Color.White)
            Text("共 ${stats.rows.size} 个应用 · 第 ${page+1} 页", color = Color.White)
            for (row in stats.rows.drop(page * 6).take(6)) {
                val running = when(row.running) { true -> "运行中"; false -> "未检测到进程"; null -> "运行状态未知" }
                Text(row.label + (if (row.game) " · 游戏" else "") + " · $running", color = Color.White)
                Text(row.pkg, color = Color.LightGray, fontSize = 12.sp)
                val ext = row.external.takeIf { it.isNotEmpty() }?.sumOf { it.bytes }
                val sys = row.systemBytes
                val estimate = internalEstimate(sys, ext)
                val suffix = when {
                    row.snapshot -> "（系统快照，可能过期）"
                    !stats.authorized && sys == null -> "（权限不足）"
                    else -> ""
                }
                Text("系统缓存 ${sys?.let { formatCleanerBytes(it) } ?: "未知"}$suffix · 内部估算 ${estimate?.let { formatCleanerBytes(it) } ?: "未知"}" +
                    if (sys != null && ext != null && sys < ext) "（统计不一致）" else "", color = Color.White)
                Text("外部已读 ${ext?.let { formatCleanerBytes(it) } ?: "未知"}", color = Color.White)
                if (ext != null) {
                    val detail = row.external.groupBy {
                        if (it.reasonCode == ReasonCode.WITHIN_RETENTION) "保留期内" else it.verdict.label
                    }.entries.joinToString(" · ") { (label, entries) -> "$label ${formatCleanerBytes(entries.sumOf { it.bytes })}" }
                    Text(detail, color = Color.LightGray, fontSize = 13.sp)
                }
                if (allowedPackages != null && row.pkg !in allowedPackages) {
                    Text("已保护或状态未知，只读", color = Color.LightGray)
                } else if (row.eligible && stats.cacheOnly) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CleanActionBtn(if (row.pkg in checked) "取消选择" else "加入批量", enabled = row.running == false) {
                            checked = if (row.pkg in checked) checked - row.pkg else checked + row.pkg
                        }
                        CleanActionBtn("清除应用缓存", enabled = row.running == false) { message = ""; targets = listOf(row) }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
