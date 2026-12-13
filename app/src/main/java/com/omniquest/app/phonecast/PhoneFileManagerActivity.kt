package com.omniquest.app.phonecast

import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import dev.questui.QuestActivityIndicator
import dev.questui.QuestButton
import dev.questui.QuestButtonSize
import dev.questui.QuestSymbolButton
import dev.questui.QuestSymbolButtonSize
import dev.questui.QuestTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniContainer
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.questui.configureQuestGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Standalone spatial VisionOS window for browsing & transferring files on the connected phone.
 */
class PhoneFileManagerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val container = OmniContainer.get(this)
        val controller = container.phoneCast
        setContent {
            val settings by container.settingsRepository.settingsFlow.collectAsState(
                initial = com.omniquest.core.model.AppSettingsState()
            )
            val ambientColor = com.omniquest.app.rememberSyncedAmbientColor(settings)
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = settings.glassSpecularHighlight,
                sidebarOpacity = settings.sidebarOpacity,
                ambientColor = ambientColor
            ) {
                PhoneFileManagerScreen(
                    controller = controller,
                    onClose = { finish() }
                )
            }
        }
    }
}

@Composable
private fun PhoneFileManagerScreen(
    controller: PhoneCastController,
    onClose: () -> Unit
) {
    val runtime by controller.runtime.collectAsState()
    val scope = rememberCoroutineScope()

    var currentPath by remember { mutableStateOf("/sdcard") }
    var entries by remember { mutableStateOf<List<PhoneCastController.RemoteFileEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<PhoneCastController.RemoteFileEntry?>(null) }
    var showUploadPicker by remember { mutableStateOf(false) }
    var questLocalFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    fun loadDir(path: String) {
        scope.launch {
            loading = true
            errorMsg = null
            val res = withContext(Dispatchers.IO) { controller.listRemoteDirectory(path) }
            res.onSuccess {
                currentPath = path
                entries = it
            }.onFailure {
                errorMsg = it.message ?: "无法读取目录"
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        loadDir("/sdcard")
    }

    val quickShortcuts = listOf(
        "内部存储" to "/sdcard",
        "下载" to "/sdcard/Download",
        "相册" to "/sdcard/DCIM",
        "图片" to "/sdcard/Pictures",
        "文档" to "/sdcard/Documents",
        "微信" to "/sdcard/Android/data/com.tencent.mm/MicroMsg/Download"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalSpatialTokens.current.windowSurface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuestSymbolButton(
                        onClick = {
                            val parent = currentPath.substringBeforeLast('/', "/sdcard").ifBlank { "/" }
                            loadDir(parent)
                        },
                        size = QuestSymbolButtonSize.Regular,
                        enabled = currentPath != "/" && currentPath != "/sdcard",
                        contentDescription = "返回上级"
                    ) { tint ->
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "手机文件管理 · ${runtime.activeDevice?.model ?: "未连接"}",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = currentPath,
                            color = Color(0xB3FFFFFF),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconActionPill(
                        icon = Icons.Rounded.Upload,
                        label = "上传",
                        onClick = {
                            scope.launch {
                                val list = withContext(Dispatchers.IO) {
                                    val dirs = listOf(
                                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                                    )
                                    dirs.flatMap { d ->
                                        d.listFiles()?.filter { it.isFile }?.toList().orEmpty()
                                    }.sortedByDescending { it.lastModified() }.take(30)
                                }
                                questLocalFiles = list
                                showUploadPicker = true
                            }
                        }
                    )
                    GlassIconActionPill(
                        icon = Icons.Rounded.CreateNewFolder,
                        label = "新建",
                        onClick = {
                            newFolderName = ""
                            showNewFolderDialog = true
                        }
                    )
                    GlassIconActionPill(
                        icon = Icons.Rounded.Refresh,
                        label = "刷新",
                        onClick = { loadDir(currentPath) }
                    )
                    QuestSymbolButton(
                        onClick = onClose,
                        size = QuestSymbolButtonSize.Regular,
                        contentDescription = "关闭"
                    ) { tint ->
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Quick shortcuts bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickShortcuts.forEach { (label, path) ->
                    val active = currentPath == path
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (active) Color(0x40FFFFFF) else Color(0x18FFFFFF))
                            .border(
                                1.dp,
                                if (active) Color(0x66FFFFFF) else Color(0x1EFFFFFF),
                                CircleShape
                            )
                            .clickable { loadDir(path) }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }

            if (statusBanner != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x3334D399))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(text = statusBanner!!, color = Color(0xFFD1FAE5), fontSize = 13.sp)
                }
            }

            // File list body
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0x26000000))
                    .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(22.dp))
            ) {
                when {
                    loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            QuestActivityIndicator(size = 32.dp, animated = true)
                        }
                    }
                    errorMsg != null -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(text = errorMsg!!, color = Color(0xFFFF9B9B), fontSize = 14.sp)
                        }
                    }
                    entries.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(text = "此目录为空", color = Color(0x99FFFFFF), fontSize = 14.sp)
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(entries, key = { it.path }) { item ->
                                FileRowItem(
                                    entry = item,
                                    onOpenOrDownload = {
                                        if (item.isDirectory) {
                                            loadDir(item.path)
                                        } else {
                                            scope.launch {
                                                statusBanner = "正在下载 ${item.name}..."
                                                val res = withContext(Dispatchers.IO) {
                                                    controller.pullRemoteFile(item.path, item.name)
                                                }
                                                statusBanner = res.fold(
                                                    onSuccess = { "已下载到 Quest: Download/OmniLink/${item.name}" },
                                                    onFailure = { "下载失败: ${it.message}" }
                                                )
                                            }
                                        }
                                    },
                                    onDelete = { deleteTarget = item }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        OmniLinkPromptDialog(
            title = "新建文件夹",
            message = "在 $currentPath 下创建新目录",
            onDismissRequest = { showNewFolderDialog = false },
            content = {
                QuestTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = "文件夹名称",
                    placeholder = "输入文件夹名称",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            actions = listOf(
                OmniLinkAction("创建", primary = true) {
                    val name = newFolderName.trim()
                    if (name.isNotEmpty()) {
                        showNewFolderDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) { controller.createRemoteDir(currentPath, name) }
                            loadDir(currentPath)
                        }
                    }
                },
                OmniLinkAction("取消") { showNewFolderDialog = false }
            )
        )
    }

    deleteTarget?.let { target ->
        OmniLinkPromptDialog(
            title = "确认删除",
            message = "确定删除手机上的「${target.name}」吗？此操作不可撤销。",
            onDismissRequest = { deleteTarget = null },
            actions = listOf(
                OmniLinkAction("删除", destructive = true) {
                    deleteTarget = null
                    scope.launch {
                        withContext(Dispatchers.IO) { controller.deleteRemotePath(target.path) }
                        statusBanner = "已删除 ${target.name}"
                        loadDir(currentPath)
                    }
                },
                OmniLinkAction("取消") { deleteTarget = null }
            )
        )
    }

    if (showUploadPicker) {
        OmniLinkPromptDialog(
            title = "上传 Quest 文件到手机",
            message = "目标目录：$currentPath（显示 Quest 下载/相册/视频目录最新文件）",
            onDismissRequest = { showUploadPicker = false },
            actions = questLocalFiles.take(8).map { file ->
                OmniLinkAction("${file.name} (${formatFileSize(file.length())})") {
                    showUploadPicker = false
                    scope.launch {
                        statusBanner = "正在上传 ${file.name}..."
                        val res = withContext(Dispatchers.IO) {
                            controller.pushFileToRemoteDir(file, currentPath)
                        }
                        statusBanner = res.fold(
                            onSuccess = { "已上传到手机: $it" },
                            onFailure = { "上传失败: ${it.message}" }
                        )
                        loadDir(currentPath)
                    }
                }
            } + OmniLinkAction("取消") { showUploadPicker = false }
        )
    }
}

@Composable
private fun GlassIconActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    QuestButton(
        label = label,
        onClick = onClick,
        size = QuestButtonSize.Small,
        leadingIcon = { tint ->
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
    )
}

@Composable
private fun FileRowItem(
    entry: PhoneCastController.RemoteFileEntry,
    onOpenOrDownload: () -> Unit,
    onDelete: () -> Unit
) {
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    val icon = when {
        entry.isDirectory -> Icons.Rounded.Folder
        ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> Icons.Rounded.Image
        ext in setOf("mp4", "mkv", "mov", "webm") -> Icons.Rounded.Movie
        ext in setOf("mp3", "flac", "wav", "m4a", "ogg") -> Icons.Rounded.MusicNote
        else -> Icons.AutoMirrored.Rounded.InsertDriveFile
    }
    val iconTint = if (entry.isDirectory) Color(0xFF60A5FA) else Color(0xD9FFFFFF)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x14FFFFFF))
            .clickable(onClick = onOpenOrDownload)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(22.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val meta = if (entry.isDirectory) {
                entry.modifiedText.ifBlank { "文件夹" }
            } else {
                listOf(formatFileSize(entry.sizeBytes), entry.modifiedText).filter { it.isNotBlank() }.joinToString(" · ")
            }
            Text(text = meta, color = Color(0x99FFFFFF), fontSize = 12.sp)
        }
        if (!entry.isDirectory) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0x1FFFFFFF))
                    .clickable(onClick = onOpenOrDownload),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Download, contentDescription = "下载到 Quest", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color(0x1FFF6B6B))
                .clickable(onClick = onDelete),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", tint = Color(0xFFFF8A8A), modifier = Modifier.size(16.dp))
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}
