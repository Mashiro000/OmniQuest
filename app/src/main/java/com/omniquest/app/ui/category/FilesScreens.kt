package com.omniquest.app.ui.category

import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Icon
import com.omniquest.core.designsystem.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.omniquest.core.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.app.ui.formatSize
import com.omniquest.core.database.NetworkBookmarkEntity
import com.omniquest.core.designsystem.DangerousConfirmDialog
import com.omniquest.core.designsystem.GlassEmptyState
import com.omniquest.core.designsystem.GlassErrorState
import com.omniquest.core.designsystem.GlassLoadingState
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.PermissionRequiredCard
import com.omniquest.core.designsystem.SmoothRoundedCornerShape
import com.omniquest.core.designsystem.SpatialActionButton
import com.omniquest.core.designsystem.SpatialGlassSurface
import com.omniquest.core.designsystem.SpatialMetricTile
import com.omniquest.core.designsystem.SpatialSegmentedPill
import com.omniquest.core.designsystem.SpatialSliderRow
import com.omniquest.core.designsystem.SpatialToggleRow
import com.omniquest.core.designsystem.StatusChip
import com.omniquest.core.designsystem.UnsupportedCapabilityBanner
import com.omniquest.core.model.AdbConnectionState
import com.omniquest.core.model.FileItem
import com.omniquest.core.model.NetworkStorageBookmark
import com.omniquest.core.model.NetworkStorageProtocol
import com.omniquest.core.system.FileAndBackupService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文件分类的 6 个二级页面。
 *
 * 全部数据来自真实的 `FileAndBackupService` / `StateFlow` / 系统 API：
 * - 目录浏览走 `listDirectory()`（本地 `listFiles()` 失败且 ADB 已连接时回退 `ls -la`，条目带 `viaAdb` 标记）；
 * - 存储分析走 `findLargeFiles()` / `findDuplicateFiles()` 的真实文件系统遍历；
 * - 网络存储走真实 SMB / FTP / WebDAV 客户端（`testNetworkBookmark()`）；
 * - 图库/截图走 `refreshMediaLibrary()` 扫描出的真实文件。
 *
 * 读不到数据时一律给出原因（权限 / ADB / 平台限制），不编造任何数字。
 */

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "3gp", "avi")
private val INSTALLER_EXTENSIONS = com.omniquest.app.installerx.InstallerXFileExtensions

private fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

private fun isImageFile(name: String): Boolean = extensionOf(name) in IMAGE_EXTENSIONS

private fun isVideoFile(name: String): Boolean = extensionOf(name) in VIDEO_EXTENSIONS

private fun isInstallerFile(name: String): Boolean = extensionOf(name) in INSTALLER_EXTENSIONS

private fun formatTimestamp(ms: Long): String =
    if (ms <= 0L) "—" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

private fun fileIconFor(item: FileItem): ImageVector = when {
    item.isDirectory -> Icons.Rounded.Folder
    isImageFile(item.name) -> Icons.Rounded.Image
    isVideoFile(item.name) -> Icons.Rounded.VideoFile
    isInstallerFile(item.name) -> Icons.Rounded.Android
    else -> Icons.Rounded.InsertDriveFile
}

private fun defaultPort(protocol: NetworkStorageProtocol): Int = when (protocol) {
    NetworkStorageProtocol.SMB -> 445
    NetworkStorageProtocol.WEBDAV -> 80
    NetworkStorageProtocol.FTP -> 21
}

/** 真实执行一次存储扫描：大文件 + 重复文件组。 */
private suspend fun scanStorage(
    service: FileAndBackupService,
    rootPath: String,
    minBytes: Long
): Pair<List<FileItem>, List<List<FileItem>>> {
    val large = service.findLargeFiles(rootPath, minBytes)
    val duplicates = service.findDuplicateFiles(rootPath)
    return large to duplicates
}

/** 读取「所有文件访问权限」的真实勾选状态（权限清单为空时回退到系统判断）。 */
@Composable
private fun rememberStorageGranted(vm: OmniQuestViewModel): Boolean {
    val perms by vm.permissions.collectAsState()
    return remember(perms) {
        perms.firstOrNull { it.key == "manage_storage" }?.granted
            ?: vm.container.capabilityService.hasAllFilesAccess()
    }
}

@Composable
private fun StoragePermissionCard(vm: OmniQuestViewModel, description: String) {
    PermissionRequiredCard(
        title = "需要「所有文件访问权限」",
        description = description,
        actionLabel = "前往授权",
        onGrantClick = {
            vm.openPermission("manage_storage")
            vm.refreshPermissionsAndCapabilities()
        }
    )
}

/** 统一的文件行：图标 + 名称 + 说明 + 右侧动作。 */
@Composable
private fun FileItemCard(
    item: FileItem,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit
) {
    val tokens = LocalSpatialTokens.current
    SpatialGlassSurface(
        cornerRadius = 14.dp,
        padding = PaddingValues(12.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = fileIconFor(item),
                    contentDescription = null,
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                trailing()
            }
        }
    }
}

/** 图库缩略图（coil 加载真实文件）。 */
@Composable
private fun GalleryThumb(
    item: FileItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tokens = LocalSpatialTokens.current
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(SmoothRoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = File(item.path),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Text(
            text = formatSize(item.sizeBytes),
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textPrimary,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
        )
    }
}

// ---------------------------------------------------------------------------
// 1. 外部存储
// ---------------------------------------------------------------------------

@Composable
fun ExternalStorageScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val path by vm.currentPath.collectAsState()
    val fileItems by vm.fileItems.collectAsState()
    val telemetry by vm.telemetry.collectAsState()
    val adb by vm.adbState.collectAsState()
    val storageGranted = rememberStorageGranted(vm)
    val adbConnected = adb == AdbConnectionState.CONNECTED
    var showHidden by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<FileItem?>(null) }
    var volumes by remember { mutableStateOf(listOf<Pair<String, String>>()) }

    LaunchedEffect(Unit) {
        val list = mutableListOf<Pair<String, String>>()
        list += "内部存储" to Environment.getExternalStorageDirectory().absolutePath
        withContext(Dispatchers.IO) {
            runCatching {
                File("/storage").listFiles()
                    ?.filter { it.isDirectory }
                    ?.sortedBy { it.name }
                    ?.forEach { dir ->
                        if (list.none { it.second == dir.absolutePath }) {
                            list += dir.name to dir.absolutePath
                        }
                    }
            }
        }
        volumes = list
    }

    val fileCount = fileItems.count { !it.isDirectory }
    val dirCount = fileItems.count { it.isDirectory }
    val dirBytes = fileItems.filter { !it.isDirectory }.sumOf { it.sizeBytes }
    val inAndroidData = path.contains("/Android/data")

    CategoryList {
        if (!storageGranted) {
            item {
                StoragePermissionCard(
                    vm = vm,
                    description = "未获得 MANAGE_EXTERNAL_STORAGE：/sdcard 根目录可读，但 Android/data、Android/obb 与部分系统目录会被系统拒绝。"
                )
            }
        }

        item {
            SectionCard(title = "存储卷与目录", subtitle = "分区来自 /storage 的真实挂载结果，不是静态列表") {
                Text(
                    text = path,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                InfoRow("目录 / 文件", "$dirCount 个文件夹 · $fileCount 个文件")
                InfoRow("当前目录文件大小", formatSize(dirBytes))
                InfoRow("设备已用 / 总容量", "${formatSize(telemetry.storageUsedBytes)} / ${formatSize(telemetry.storageTotalBytes)}")
                InfoRow("ADB 回退", if (adbConnected) "已连接（无权限目录可用 ls -la 读取）" else "未连接", valueColor = if (adbConnected) tokens.accentGreen else tokens.textSecondary)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpatialActionButton("上级", icon = Icons.Rounded.ArrowUpward, compact = true, onClick = {
                        File(path).parent?.let { vm.loadDirectory(it, showHidden) }
                    })
                    SpatialActionButton("刷新", icon = Icons.Rounded.Refresh, compact = true, onClick = {
                        vm.loadDirectory(path, showHidden)
                    })
                    SpatialActionButton(
                        text = if (showHidden) "隐藏隐藏文件" else "显示隐藏文件",
                        compact = true,
                        onClick = {
                            showHidden = !showHidden
                            vm.loadDirectory(path, showHidden)
                        }
                    )
                }
            }
        }

        item {
            SectionCard(title = "已挂载存储卷", subtitle = "点击进入对应根目录") {
                volumes.forEach { (label, absolutePath) ->
                    IconValueRow(
                        icon = if (absolutePath == Environment.getExternalStorageDirectory().absolutePath) Icons.Rounded.Storage else Icons.Rounded.SdStorage,
                        title = label,
                        subtitle = absolutePath,
                        trailing = {
                            SpatialActionButton("进入", compact = true, onClick = {
                                vm.loadDirectory(absolutePath, showHidden)
                            })
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialActionButton("Android/obb", compact = true, onClick = { vm.loadDirectory("/sdcard/Android/obb", showHidden) })
                    SpatialActionButton("Android/data", compact = true, onClick = { vm.loadDirectory("/sdcard/Android/data", showHidden) })
                    SpatialActionButton("Download", compact = true, onClick = {
                        vm.loadDirectory(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath, showHidden)
                    })
                }
            }
        }

        item {
            SectionCard(title = "新建文件夹") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newFolder,
                        onValueChange = { newFolder = it },
                        label = { Text("文件夹名称") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    SpatialActionButton(
                        text = "创建",
                        icon = Icons.Rounded.CreateNewFolder,
                        compact = true,
                        enabled = newFolder.isNotBlank(),
                        onClick = {
                            vm.createFolder(newFolder.trim())
                            newFolder = ""
                        }
                    )
                }
                Text(
                    text = "将在 $path 下执行 mkdirs()，随后自动刷新当前目录",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textTertiary
                )
            }
        }

        if (inAndroidData && !adbConnected) {
            item {
                UnsupportedCapabilityBanner(
                    title = "Android/data 需要 ADB",
                    reason = "Android 11+ 禁止普通应用读取其他应用的私有外部目录；连接本地无线 ADB 后本页会用 ls -la 回退读取真实内容（条目会标注 ADB）。"
                )
            }
        }

        if (fileItems.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "目录为空或无法读取",
                    subtitle = if (storageGranted) "该目录没有可见文件，或需要 ADB 才能读取。" else "请先授予所有文件访问权限后再刷新。",
                    icon = Icons.Rounded.FolderOpen,
                    actionLabel = "重新读取",
                    onAction = { vm.refreshPermissionsAndCapabilities(); vm.loadDirectory(path, showHidden) }
                )
            }
        }

        items(fileItems, key = { it.path }) { item ->
            FileItemCard(
                item = item,
                subtitle = buildString {
                    append(if (item.isDirectory) "文件夹" else formatSize(item.sizeBytes))
                    append(" · ")
                    append(formatTimestamp(item.lastModifiedMs))
                    if (item.viaAdb) append(" · 经 ADB 读取")
                },
                onClick = when {
                    item.isDirectory -> ({ vm.loadDirectory(item.path, showHidden) })
                    isInstallerFile(item.name) -> ({ vm.container.installerX.launchInstallerWithPaths(listOf(item.path)) })
                    else -> null
                },
                trailing = {
                    if (item.viaAdb) StatusChip("ADB", tokens.accentCyan)
                    if (isInstallerFile(item.name)) {
                        SpatialActionButton("安装", compact = true, onClick = { vm.container.installerX.launchInstallerWithPaths(listOf(item.path)) })
                    }
                    SpatialActionButton("删除", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = item })
                }
            )
        }
    }

    pendingDelete?.let { target ->
        DangerousConfirmDialog(
            title = "删除文件",
            message = "将删除 ${target.name}（${if (target.isDirectory) "整个文件夹" else formatSize(target.sizeBytes)}）。删除后无法撤销，也不会进入回收站。",
            confirmLabel = "确认删除",
            onConfirm = {
                vm.deleteFileItem(target)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

// ---------------------------------------------------------------------------
// 2. 网络存储
// ---------------------------------------------------------------------------

@Composable
fun NetworkStorageScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val bookmarks by vm.networkBookmarks.collectAsState()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(NetworkStorageProtocol.SMB) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(defaultPort(NetworkStorageProtocol.SMB).toString()) }
    var sharePath by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val testOutputs = remember { mutableStateMapOf<String, String>() }

    val portValue = port.toIntOrNull() ?: 0
    val canSave = name.isNotBlank() && host.isNotBlank() && portValue in 1..65535

    CategoryList {
        item {
            SectionCard(title = "添加网络存储", subtitle = "凭据保存在本机 Room 数据库，仅用于直连对应协议服务端") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialSegmentedPill(
                        options = NetworkStorageProtocol.entries.map { it.name },
                        selectedIndex = NetworkStorageProtocol.entries.indexOf(protocol),
                        onSelect = { index ->
                            protocol = NetworkStorageProtocol.entries[index]
                            port = defaultPort(protocol).toString()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称，如 NAS-影视") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("主机 / IP") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { input -> port = input.filter(Char::isDigit).take(5) },
                        label = { Text("端口") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = sharePath,
                    onValueChange = { sharePath = it },
                    label = {
                        Text(
                            when (protocol) {
                                NetworkStorageProtocol.SMB -> "共享名 / 子路径，如 media/movies"
                                NetworkStorageProtocol.WEBDAV -> "路径，如 dav/files"
                                NetworkStorageProtocol.FTP -> "目录，如 /pub"
                            }
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("用户名") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密码") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpatialActionButton(
                        text = "保存书签",
                        icon = Icons.Rounded.Cloud,
                        enabled = canSave,
                        onClick = {
                            vm.saveNetworkBookmark(
                                NetworkStorageBookmark(
                                    id = UUID.randomUUID().toString(),
                                    name = name.trim(),
                                    protocol = protocol,
                                    host = host.trim(),
                                    port = portValue,
                                    shareOrPath = sharePath.trim(),
                                    username = username.trim(),
                                    password = password
                                )
                            )
                            name = ""
                            host = ""
                            sharePath = ""
                            username = ""
                            password = ""
                        }
                    )
                    Text(
                        text = if (canSave) "保存到本机书签列表" else "请至少填写名称、主机与合法端口",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "不会把网络盘伪装成本地目录",
                reason = "Android 没有系统级 SMB/WebDAV 挂载，把远端挂到 /mnt 需要 root。本页用真实协议客户端直连并列目录、测试连通性，不伪造挂载点。"
            )
        }

        item {
            SectionCard(title = "已保存书签", subtitle = "共 ${bookmarks.size} 个") {
                if (bookmarks.isEmpty()) {
                    Text(
                        text = "还没有书签。填写上方表单并保存后，可在此测试连通性与列出远端目录。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                } else {
                    bookmarks.forEach { bookmark ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (bookmark.protocol == NetworkStorageProtocol.WEBDAV) Icons.Rounded.Lan else Icons.Rounded.NetworkCheck,
                                    contentDescription = null,
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(bookmark.name, style = MaterialTheme.typography.titleSmall, color = tokens.textPrimary)
                                    Text(
                                        text = "${bookmark.protocol.name} · ${bookmark.host}:${bookmark.port}${if (bookmark.shareOrPath.isBlank()) "" else " · ${bookmark.shareOrPath}"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textTertiary
                                    )
                                }
                                StatusChip(bookmark.protocol.name, tokens.accentCyan)
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialActionButton(
                                    text = "测试连接",
                                    compact = true,
                                    onClick = {
                                        testOutputs[bookmark.id] = "正在连接 ${bookmark.protocol.name}…"
                                        scope.launch {
                                            val result = vm.container.fileBackupService.testNetworkBookmark(bookmark)
                                            testOutputs[bookmark.id] = result.fold(
                                                { entries ->
                                                    if (entries.isEmpty()) {
                                                        "连接成功，远端目录为空"
                                                    } else {
                                                        "连接成功，列出 ${entries.size} 项：\n" + entries.take(20).joinToString("\n")
                                                    }
                                                },
                                                { error -> "连接失败：${error.message ?: error::class.java.simpleName}" }
                                            )
                                        }
                                    }
                                )
                                SpatialActionButton(
                                    text = "删除书签",
                                    compact = true,
                                    accent = tokens.accentRed,
                                    onClick = {
                                        scope.launch {
                                            runCatching {
                                                vm.container.database.networkBookmarkDao().delete(
                                                    NetworkBookmarkEntity(
                                                        bookmark.id,
                                                        bookmark.name,
                                                        bookmark.protocol.name,
                                                        bookmark.host,
                                                        bookmark.port,
                                                        bookmark.shareOrPath,
                                                        bookmark.username,
                                                        bookmark.password
                                                    )
                                                )
                                            }.onSuccess {
                                                testOutputs.remove(bookmark.id)
                                                vm.showNotice("已删除书签 ${bookmark.name}")
                                            }.onFailure {
                                                vm.showNotice("删除失败：${it.message ?: it::class.java.simpleName}")
                                            }
                                        }
                                    }
                                )
                            }
                            testOutputs[bookmark.id]?.let { output ->
                                Spacer(Modifier.height(6.dp))
                                SpatialGlassSurface(cornerRadius = 12.dp, padding = PaddingValues(10.dp)) {
                                    Text(
                                        text = output,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (output.startsWith("连接失败")) tokens.accentRed else tokens.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 3. 媒体图库
// ---------------------------------------------------------------------------

@Composable
fun GalleryScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val media by vm.mediaFiles.collectAsState()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<FileItem?>(null) }
    var pendingDelete by remember { mutableStateOf<FileItem?>(null) }
    var albumFiles by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var albumLoading by remember { mutableStateOf(false) }
    var albumError by remember { mutableStateOf<String?>(null) }

    val mediaImages = media.filter { isImageFile(it.name) }
    val mediaVideos = media.filter { isVideoFile(it.name) }

    val albumDirs = remember {
        listOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath,
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM).absolutePath,
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera").absolutePath
        ).distinct()
    }

    val loadAlbums: () -> Unit = {
        albumLoading = true
        albumError = null
        scope.launch {
            runCatching {
                albumDirs.flatMap { dir ->
                    vm.container.fileBackupService.listDirectory(dir).filter { !it.isDirectory }
                }
            }.onSuccess { listed ->
                albumFiles = listed
                    .filter { isImageFile(it.name) }
                    .distinctBy { it.path }
                    .sortedByDescending { it.lastModifiedMs }
            }.onFailure { error ->
                albumError = error.message ?: error::class.java.simpleName
            }
            albumLoading = false
        }
    }

    LaunchedEffect(Unit) { loadAlbums() }

    CategoryList {
        item {
            SectionCard(
                title = "媒体库",
                subtitle = "扫描 Oculus/Screenshots、Oculus/VideoShots、Pictures/OmniQuest 的真实文件"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile("图片", mediaImages.size.toString(), "来自系统截图目录", modifier = Modifier.weight(1f))
                    SpatialMetricTile("视频", mediaVideos.size.toString(), "录屏文件", modifier = Modifier.weight(1f))
                    SpatialMetricTile("合计", formatSize(media.sumOf { it.sizeBytes }), "占用空间", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpatialActionButton("刷新媒体库", icon = Icons.Rounded.Refresh, compact = true, onClick = { vm.refreshMediaLibrary() })
                    SpatialActionButton("重新扫描相册", icon = Icons.Rounded.PhotoLibrary, compact = true, onClick = loadAlbums)
                }
            }
        }

        item {
            SectionCard(title = "媒体库图片", subtitle = if (mediaImages.isEmpty()) "暂无图片" else "最近 ${mediaImages.size} 张，点击查看详情") {
                if (mediaImages.isEmpty()) {
                    Text(
                        text = "媒体库为空：先用系统截图/录屏，或在「截图与录屏」页触发截图后再刷新。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                } else {
                    mediaImages.take(12).chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowItems.forEach { item ->
                                GalleryThumb(item = item, modifier = Modifier.weight(1f), onClick = { selected = item })
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    if (mediaImages.size > 12) {
                        Text(
                            text = "仅展示最近 12 张，共 ${mediaImages.size} 张。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                }
            }
        }

        if (mediaVideos.isNotEmpty()) {
            item {
                SectionCard(title = "媒体库视频", subtitle = "录屏文件，coil 不解析视频帧，显示为文件行") {
                    mediaVideos.forEach { item ->
                        FileItemCard(
                            item = item,
                            subtitle = "${formatSize(item.sizeBytes)} · ${formatTimestamp(item.lastModifiedMs)}",
                            onClick = { selected = item },
                            trailing = {
                                SpatialActionButton("删除", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = item })
                            }
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "相册目录（Pictures / DCIM）",
                subtitle = albumDirs.joinToString(" · ")
            ) {
                if (albumLoading) {
                    GlassLoadingState("正在扫描相册目录…", modifier = Modifier.fillMaxWidth())
                } else if (albumError != null) {
                    GlassErrorState(
                        title = "相册读取失败",
                        detail = albumError ?: "",
                        onRetry = loadAlbums,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (albumFiles.isEmpty()) {
                    Text(
                        text = "Pictures / DCIM 目录下没有图片，或当前没有所有文件访问权限。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                } else {
                    Text(
                        text = "共 ${albumFiles.size} 张图片 · ${formatSize(albumFiles.sumOf { it.sizeBytes })}",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                    albumFiles.take(9).chunked(3).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowItems.forEach { item ->
                                GalleryThumb(item = item, modifier = Modifier.weight(1f), onClick = { selected = item })
                            }
                            repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (albumFiles.size > 9) {
                        Text(
                            text = "仅展示最近 9 张，共 ${albumFiles.size} 张。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                }
            }
        }

        selected?.let { picked ->
            item {
                SectionCard(
                    title = picked.name,
                    subtitle = if (isImageFile(picked.name)) "图片详情" else "文件详情",
                    trailing = { StatusChip(extensionOf(picked.name).uppercase().ifBlank { "FILE" }, tokens.accentBlue) }
                ) {
                    if (isImageFile(picked.name)) {
                        AsyncImage(
                            model = File(picked.path),
                            contentDescription = picked.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                                .clip(SmoothRoundedCornerShape(16.dp))
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    InfoRow("路径", picked.path)
                    InfoRow("大小", formatSize(picked.sizeBytes))
                    InfoRow("修改时间", formatTimestamp(picked.lastModifiedMs))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialActionButton("在文件页打开所在目录", compact = true, onClick = {
                            File(picked.path).parent?.let { vm.loadDirectory(it) }
                        })
                        SpatialActionButton("删除", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = picked })
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        DangerousConfirmDialog(
            title = "删除媒体文件",
            message = "将永久删除 ${target.name}（${formatSize(target.sizeBytes)}），无法恢复。",
            confirmLabel = "确认删除",
            onConfirm = {
                vm.deleteFileItem(target)
                vm.refreshMediaLibrary()
                if (selected?.path == target.path) selected = null
                albumFiles = albumFiles.filterNot { it.path == target.path }
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

// ---------------------------------------------------------------------------
// 4. 截图与录屏
// ---------------------------------------------------------------------------

@Composable
fun CapturesScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val media by vm.mediaFiles.collectAsState()
    val captureConfig by vm.captureConfig.collectAsState()
    val adb by vm.adbState.collectAsState()
    val adbConnected = adb == AdbConnectionState.CONNECTED
    var pendingDelete by remember { mutableStateOf<FileItem?>(null) }

    val captures = media.filter { item ->
        item.path.contains("/Oculus/Screenshots") ||
            item.path.contains("/Oculus/VideoShots") ||
            item.path.contains("/Pictures/OmniQuest")
    }
    val shots = captures.filter { isImageFile(it.name) }
    val recordings = captures.filter { isVideoFile(it.name) }

    CategoryList {
        item {
            SectionCard(title = "截图与录屏", subtitle = "输出到 Pictures/OmniQuest，录制参数走 debug.oculus.capture.*") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile("截图", shots.size.toString(), "PNG", modifier = Modifier.weight(1f))
                    SpatialMetricTile("录屏", recordings.size.toString(), "MP4/WebM", modifier = Modifier.weight(1f))
                    SpatialMetricTile("占用", formatSize(captures.sumOf { it.sizeBytes }), "媒体目录合计", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpatialActionButton("立即截图", icon = Icons.Rounded.Screenshot, onClick = { vm.takeScreenshot() })
                    SpatialActionButton("5 秒后截图", compact = true, onClick = { vm.takeScreenshot(5) })
                    SpatialActionButton("刷新媒体库", icon = Icons.Rounded.Refresh, compact = true, onClick = { vm.refreshMediaLibrary() })
                }
                if (!adbConnected) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "截图通过 ADB screencap 落盘；未连接 ADB 时按钮会如实报错而不是伪造文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textTertiary
                    )
                }
            }
        }

        if (!adbConnected) {
            item {
                PermissionRequiredCard(
                    title = "截图需要本地 ADB",
                    description = "系统 screencap 属于 shell 能力，普通应用无法直接调用；连接本地无线 ADB 后即可真实截图并写入媒体目录。",
                    actionLabel = "连接 ADB",
                    isAdbRequirement = true,
                    onGrantClick = { vm.connectAdb() }
                )
            }
        }

        item {
            SectionCard(title = "录制参数", subtitle = "写入后由系统录制按钮生效；重启会被 Horizon OS 清空") {
                InfoRow("分辨率", "${captureConfig.width} × ${captureConfig.height}")
                InfoRow("视角", captureConfig.eyeMode.label)
                InfoRow("保存目录", captureConfig.saveDirectory.ifBlank { "系统默认媒体目录" })
                Spacer(Modifier.height(4.dp))
                SpatialSliderRow(
                    title = "录制码率",
                    valueLabel = "${captureConfig.bitrateMbps} Mbps",
                    value = captureConfig.bitrateMbps.toFloat(),
                    valueRange = 2f..60f,
                    onValueChange = { vm.applyCaptureConfig(captureConfig.copy(bitrateMbps = it.toInt())) }
                )
                SpatialToggleRow(
                    title = "全帧率录制",
                    subtitle = "关闭后系统按 30fps 录制",
                    checked = captureConfig.fullRateCapture,
                    onCheckedChange = { vm.applyCaptureConfig(captureConfig.copy(fullRateCapture = it)) }
                )
                SpatialToggleRow(
                    title = "录制麦克风",
                    checked = captureConfig.recordMic,
                    onCheckedChange = { vm.applyCaptureConfig(captureConfig.copy(recordMic = it)) }
                )
                SpatialToggleRow(
                    title = "录制系统声音",
                    checked = captureConfig.recordSystemAudio,
                    onCheckedChange = { vm.applyCaptureConfig(captureConfig.copy(recordSystemAudio = it)) }
                )
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "录屏启停由系统控制",
                reason = "Horizon OS 不允许应用直接开始/结束录屏，本页只负责参数写入与媒体库管理；录制请用系统快捷菜单的录制按钮。"
            )
        }

        if (shots.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "还没有截图",
                    subtitle = "点击上方「立即截图」后刷新，文件会落在 Pictures/OmniQuest。",
                    icon = Icons.Rounded.PhotoLibrary,
                    actionLabel = "刷新媒体库",
                    onAction = { vm.refreshMediaLibrary() }
                )
            }
        }

        if (shots.isNotEmpty()) {
            item {
                SectionCard(title = "截图文件", subtitle = "共 ${shots.size} 张 · 点击删除或打开目录") {
                    shots.take(10).chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowItems.forEach { item ->
                                GalleryThumb(item = item, modifier = Modifier.weight(1f), onClick = { pendingDelete = item })
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (recordings.isNotEmpty()) {
            item {
                SectionCard(title = "录屏文件", subtitle = "共 ${recordings.size} 个") {
                    recordings.forEach { item ->
                        FileItemCard(
                            item = item,
                            subtitle = "${formatSize(item.sizeBytes)} · ${formatTimestamp(item.lastModifiedMs)}",
                            trailing = {
                                SpatialActionButton("删除", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = item })
                            }
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        DangerousConfirmDialog(
            title = "删除捕获文件",
            message = "将永久删除 ${target.name}（${formatSize(target.sizeBytes)}）。",
            confirmLabel = "确认删除",
            onConfirm = {
                vm.deleteFileItem(target)
                vm.refreshMediaLibrary()
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

// ---------------------------------------------------------------------------
// 5. 存储分析
// ---------------------------------------------------------------------------

private val ANALYSIS_ROOTS: List<Pair<String, String>> = listOf(
    "内部存储" to Environment.getExternalStorageDirectory().absolutePath,
    "下载" to Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath,
    "图片" to Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).absolutePath,
    "影片" to Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES).absolutePath
)

private val LARGE_FILE_THRESHOLDS: List<Pair<Long, String>> = listOf(
    50L * 1024 * 1024 to "≥ 50 MB",
    200L * 1024 * 1024 to "≥ 200 MB",
    1024L * 1024 * 1024 to "≥ 1 GB"
)

@Composable
fun StorageAnalysisScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val telemetry by vm.telemetry.collectAsState()
    val storageGranted = rememberStorageGranted(vm)
    val scope = rememberCoroutineScope()

    var rootIndex by remember { mutableIntStateOf(0) }
    var thresholdIndex by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var largeFiles by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var duplicateGroups by remember { mutableStateOf<List<List<FileItem>>>(emptyList()) }
    var scannedRoot by remember { mutableStateOf("") }
    var scannedAtMs by remember { mutableStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<FileItem?>(null) }

    val scan: () -> Unit = {
        val root = ANALYSIS_ROOTS[rootIndex].second
        val minBytes = LARGE_FILE_THRESHOLDS[thresholdIndex].first
        scanning = true
        error = null
        scope.launch {
            runCatching { scanStorage(vm.container.fileBackupService, root, minBytes) }
                .onSuccess { (large, duplicates) ->
                    largeFiles = large
                    duplicateGroups = duplicates
                    scannedRoot = root
                    scannedAtMs = System.currentTimeMillis()
                }
                .onFailure { failure ->
                    error = failure.message ?: failure::class.java.simpleName
                }
            scanning = false
        }
    }

    val duplicateWaste = duplicateGroups.sumOf { group ->
        group.drop(1).sumOf { it.sizeBytes }
    }
    val usageRatio = if (telemetry.storageTotalBytes > 0L) {
        (telemetry.storageUsedBytes.toFloat() / telemetry.storageTotalBytes).coerceIn(0f, 1f)
    } else {
        0f
    }

    CategoryList {
        if (!storageGranted) {
            item {
                StoragePermissionCard(
                    vm = vm,
                    description = "遍历文件系统需要所有文件访问权限；未授权时只能看到部分目录，扫描结果会明显偏少。"
                )
            }
        }

        item {
            SectionCard(title = "设备存储占用", subtitle = "来自 RealTelemetryCollector 的实时 StatFs 采样") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile("已用", formatSize(telemetry.storageUsedBytes), "共 ${formatSize(telemetry.storageTotalBytes)}", modifier = Modifier.weight(1f))
                    SpatialMetricTile("可用", formatSize((telemetry.storageTotalBytes - telemetry.storageUsedBytes).coerceAtLeast(0L)), "剩余空间", modifier = Modifier.weight(1f))
                    SpatialMetricTile("占用率", "${(usageRatio * 100).toInt()}%", "数据分区", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { usageRatio }, modifier = Modifier.fillMaxWidth())
            }
        }

        item {
            SectionCard(title = "扫描范围", subtitle = "真实遍历文件系统（大文件深度 6 层，重复文件深度 5 层）") {
                SpatialSegmentedPill(
                    options = ANALYSIS_ROOTS.map { it.first },
                    selectedIndex = rootIndex,
                    onSelect = { rootIndex = it },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                SpatialSegmentedPill(
                    options = LARGE_FILE_THRESHOLDS.map { it.second },
                    selectedIndex = thresholdIndex,
                    onSelect = { thresholdIndex = it },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                InfoRow("当前根目录", ANALYSIS_ROOTS[rootIndex].second)
                InfoRow("大文件阈值", LARGE_FILE_THRESHOLDS[thresholdIndex].second)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpatialActionButton(
                        text = if (scanning) "扫描中…" else "开始扫描",
                        icon = Icons.Rounded.QueryStats,
                        enabled = !scanning,
                        onClick = scan
                    )
                    if (scannedAtMs > 0L) {
                        Text(
                            text = "上次扫描：${formatTimestamp(scannedAtMs)} · $scannedRoot",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (scanning) {
            item { GlassLoadingState("正在遍历 ${ANALYSIS_ROOTS[rootIndex].second} …") }
        }

        error?.let { detail ->
            item {
                GlassErrorState(
                    title = "扫描失败",
                    detail = detail,
                    onRetry = scan
                )
            }
        }

        if (!scanning && scannedAtMs > 0L) {
            item {
                SectionCard(title = "分析结果", subtitle = "扫描完成于 ${formatTimestamp(scannedAtMs)}") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SpatialMetricTile("大文件", largeFiles.size.toString(), LARGE_FILE_THRESHOLDS[thresholdIndex].second, modifier = Modifier.weight(1f))
                        SpatialMetricTile("大文件合计", formatSize(largeFiles.sumOf { it.sizeBytes }), "可优先处理", modifier = Modifier.weight(1f))
                        SpatialMetricTile("重复文件组", duplicateGroups.size.toString(), "按大小 + 哈希分组", modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    InfoRow("重复文件理论可回收", formatSize(duplicateWaste))
                    InfoRow("重复文件判据", "同大小 + 首尾 64KB 采样哈希，仅统计 > 64KB 文件")
                }
            }
        }

        if (largeFiles.isNotEmpty()) {
            item {
                SectionCard(title = "大文件排行", subtitle = "按大小降序，最多展示 20 项；删除前需二次确认") {
                    Text(
                        text = "共 ${largeFiles.size} 个文件超过 ${LARGE_FILE_THRESHOLDS[thresholdIndex].second}，合计 ${formatSize(largeFiles.sumOf { it.sizeBytes })}。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
            }
            items(largeFiles.take(20), key = { "large-${it.path}" }) { item ->
                FileItemCard(
                    item = item,
                    subtitle = "${formatSize(item.sizeBytes)} · ${formatTimestamp(item.lastModifiedMs)} · ${File(item.path).parent ?: "—"}",
                    trailing = {
                        SpatialActionButton("打开目录", compact = true, onClick = {
                            File(item.path).parent?.let { vm.loadDirectory(it) }
                        })
                        SpatialActionButton("删除", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = item })
                    }
                )
            }
        }

        if (duplicateGroups.isNotEmpty()) {
            item {
                SectionCard(
                    title = "重复文件组",
                    subtitle = "共 ${duplicateGroups.size} 组，展示前 6 组；每组保留第一份，其余为冗余"
                ) {
                    duplicateGroups.take(6).forEachIndexed { index, group ->
                        val groupSize = group.firstOrNull()?.sizeBytes ?: 0L
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "第 ${index + 1} 组 · ${group.size} 个副本 · 单份 ${formatSize(groupSize)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.textPrimary
                            )
                        }
                        group.forEachIndexed { itemIndex, file ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (itemIndex == 0) tokens.textSecondary else tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (itemIndex == 0) {
                                    StatusChip("保留", tokens.accentGreen)
                                } else {
                                    SpatialActionButton("删除副本", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = file })
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        if (!scanning && scannedAtMs > 0L && largeFiles.isEmpty() && duplicateGroups.isEmpty()) {
            item {
                GlassEmptyState(
                    title = "没有发现大文件或重复文件",
                    subtitle = "当前阈值下扫描结果为 0；可降低阈值或换一个根目录重新扫描。",
                    icon = Icons.Rounded.DataUsage
                )
            }
        }
    }

    pendingDelete?.let { target ->
        DangerousConfirmDialog(
            title = "删除文件",
            message = "将永久删除 ${target.name}（${formatSize(target.sizeBytes)}）：\n${target.path}",
            confirmLabel = "确认删除",
            onConfirm = {
                vm.deleteFileItem(target)
                val deletedPath = target.path
                largeFiles = largeFiles.filterNot { it.path == deletedPath }
                duplicateGroups = duplicateGroups
                    .map { group -> group.filterNot { it.path == deletedPath } }
                    .filter { it.size >= 2 }
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

// ---------------------------------------------------------------------------
// 6. 空间清理
// ---------------------------------------------------------------------------

@Composable
fun CleanupScreen(vm: OmniQuestViewModel) {
    val tokens = LocalSpatialTokens.current
    val telemetry by vm.telemetry.collectAsState()
    val adb by vm.adbState.collectAsState()
    val storageGranted = rememberStorageGranted(vm)
    val adbConnected = adb == AdbConnectionState.CONNECTED
    val scope = rememberCoroutineScope()

    val rootPath = remember { Environment.getExternalStorageDirectory().absolutePath }
    val downloadsPath = remember {
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
    }

    var scanning by remember { mutableStateOf(false) }
    var largeFiles by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var duplicateGroups by remember { mutableStateOf<List<List<FileItem>>>(emptyList()) }
    var installers by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var scannedAtMs by remember { mutableStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<FileItem?>(null) }
    var pendingInstallerDelete by remember { mutableStateOf<FileItem?>(null) }

    val scan: () -> Unit = {
        scanning = true
        error = null
        scope.launch {
            runCatching {
                val (large, duplicates) = scanStorage(
                    vm.container.fileBackupService,
                    rootPath,
                    100L * 1024 * 1024
                )
                val installerList = vm.container.fileBackupService
                    .listDirectory(downloadsPath, showHidden = true)
                    .filter { !it.isDirectory && isInstallerFile(it.name) }
                Triple(large, duplicates, installerList)
            }.onSuccess { result ->
                largeFiles = result.first
                duplicateGroups = result.second
                installers = result.third
                scannedAtMs = System.currentTimeMillis()
            }.onFailure { failure ->
                error = failure.message ?: failure::class.java.simpleName
            }
            scanning = false
        }
    }

    LaunchedEffect(Unit) { scan() }

    val largeBytes = largeFiles.sumOf { it.sizeBytes }
    val duplicateWaste = duplicateGroups.sumOf { group -> group.drop(1).sumOf { it.sizeBytes } }
    val installerBytes = installers.sumOf { it.sizeBytes }
    val recoverableBytes = largeBytes + duplicateWaste + installerBytes

    CategoryList {
        item {
            SectionCard(title = "可清理空间", subtitle = "由真实文件遍历得出，删除前逐项二次确认") {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile("可回收合计", formatSize(recoverableBytes), "大文件 + 冗余副本 + 安装包", modifier = Modifier.weight(1f))
                    SpatialMetricTile("大文件", formatSize(largeBytes), "${largeFiles.size} 个 >100MB", modifier = Modifier.weight(1f))
                    SpatialMetricTile("冗余副本", formatSize(duplicateWaste), "${duplicateGroups.size} 组", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpatialMetricTile("安装包残留", formatSize(installerBytes), "${installers.size} 个 APK/APKS/XAPK", modifier = Modifier.weight(1f))
                    SpatialMetricTile("设备剩余", formatSize((telemetry.storageTotalBytes - telemetry.storageUsedBytes).coerceAtLeast(0L)), "清理后可用空间会增加", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpatialActionButton(
                        text = if (scanning) "扫描中…" else "重新扫描",
                        icon = Icons.Rounded.CleaningServices,
                        enabled = !scanning,
                        onClick = scan
                    )
                    if (scannedAtMs > 0L) {
                        Text(
                            text = "扫描于 ${formatTimestamp(scannedAtMs)} · $rootPath",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (!storageGranted) {
            item {
                StoragePermissionCard(
                    vm = vm,
                    description = "没有所有文件访问权限时遍历会被系统拒绝，可回收空间会显示为 0，这不是真实结果。"
                )
            }
        }

        if (scanning) {
            item { GlassLoadingState("正在遍历 $rootPath 并统计可清理文件…") }
        }

        error?.let { detail ->
            item {
                GlassErrorState(title = "扫描失败", detail = detail, onRetry = scan)
            }
        }

        item {
            SectionCard(title = "系统缓存清理", subtitle = "pm trim-caches 由系统回收各应用缓存，属于 shell 能力") {
                if (adbConnected) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SpatialActionButton(
                            text = "回收系统缓存",
                            icon = Icons.Rounded.DeleteSweep,
                            accent = tokens.accentAmber,
                            onClick = { vm.runAdbCommand("pm trim-caches 999G", "CLEANUP") }
                        )
                        Text(
                            text = "执行后系统会按需释放缓存文件；清理量由系统决定，不会伪造数字。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    PermissionRequiredCard(
                        title = "缓存清理需要本地 ADB",
                        description = "pm trim-caches 只能由 shell 执行；未连接 ADB 时无法回收系统缓存。",
                        actionLabel = "连接 ADB",
                        isAdbRequirement = true,
                        onGrantClick = { vm.connectAdb() }
                    )
                }
            }
        }

        item {
            SectionCard(title = "大文件（> 100 MB）", subtitle = if (largeFiles.isEmpty()) "未发现或尚未扫描" else "共 ${largeFiles.size} 个 · ${formatSize(largeBytes)}") {
                if (largeFiles.isEmpty()) {
                    Text(
                        text = "当前扫描范围内没有超过 100 MB 的文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                } else {
                    largeFiles.take(8).forEach { item ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatSize(item.sizeBytes)} · ${File(item.path).parent ?: "—"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            SpatialActionButton("删除", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = item })
                        }
                    }
                    if (largeFiles.size > 8) {
                        Text(
                            text = "仅列出前 8 个，完整列表可在「存储分析」页查看。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textTertiary
                        )
                    }
                }
            }
        }

        item {
            SectionCard(title = "重复文件副本", subtitle = if (duplicateGroups.isEmpty()) "未发现或尚未扫描" else "共 ${duplicateGroups.size} 组 · 冗余 ${formatSize(duplicateWaste)}") {
                if (duplicateGroups.isEmpty()) {
                    Text(
                        text = "当前扫描范围内没有判定为重复的文件（判据：同大小 + 首尾采样哈希，> 64KB）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                } else {
                    duplicateGroups.take(4).forEachIndexed { index, group ->
                        Text(
                            text = "第 ${index + 1} 组 · ${group.size} 个副本",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary
                        )
                        group.forEachIndexed { itemIndex, file ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (itemIndex == 0) {
                                    StatusChip("保留", tokens.accentGreen)
                                } else {
                                    SpatialActionButton("删除副本", compact = true, accent = tokens.accentRed, onClick = { pendingDelete = file })
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        item {
            SectionCard(title = "安装包残留", subtitle = "扫描下载目录 ${downloadsPath}") {
                if (installers.isEmpty()) {
                    Text(
                        text = "下载目录里没有 APK / APKS / XAPK 文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                } else {
                    installers.forEach { item ->
                        FileItemCard(
                            item = item,
                            subtitle = "${formatSize(item.sizeBytes)} · ${formatTimestamp(item.lastModifiedMs)}",
                            trailing = {
                                SpatialActionButton("安装", compact = true, onClick = { vm.container.installerX.launchInstallerWithPaths(listOf(item.path)) })
                                SpatialActionButton("删除", compact = true, accent = tokens.accentRed, onClick = { pendingInstallerDelete = item })
                            }
                        )
                    }
                }
            }
        }

        item {
            UnsupportedCapabilityBanner(
                title = "不会“一键清空全部垃圾”",
                reason = "Android 没有可信的通用垃圾判定接口；本页只处理可验证的大文件、重复副本与安装包残留，并调用系统 pm trim-caches 回收应用缓存，避免误删用户数据。"
            )
        }
    }

    pendingDelete?.let { target ->
        DangerousConfirmDialog(
            title = "删除文件",
            message = "将永久删除 ${target.name}（${formatSize(target.sizeBytes)}）：\n${target.path}",
            confirmLabel = "确认删除",
            onConfirm = {
                vm.deleteFileItem(target)
                val deletedPath = target.path
                largeFiles = largeFiles.filterNot { it.path == deletedPath }
                duplicateGroups = duplicateGroups
                    .map { group -> group.filterNot { it.path == deletedPath } }
                    .filter { it.size >= 2 }
                installers = installers.filterNot { it.path == deletedPath }
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }

    pendingInstallerDelete?.let { target ->
        DangerousConfirmDialog(
            title = "删除安装包",
            message = "将永久删除 ${target.name}（${formatSize(target.sizeBytes)}）。",
            confirmLabel = "确认删除",
            onConfirm = {
                vm.deleteFileItem(target)
                installers = installers.filterNot { it.path == target.path }
                pendingInstallerDelete = null
            },
            onDismiss = { pendingInstallerDelete = null }
        )
    }
}
