package com.omniquest.app.omnifiles

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.omniquest.app.OmniContainer
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniAnchoredVisionMenu
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import com.omniquest.core.designsystem.OmniVisionMenuDivider
import com.omniquest.core.designsystem.OmniVisionMenuRow
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.questui.configureQuestGlass
import kotlinx.coroutines.delay
import java.io.File

/**
 * 独立 visionOS 风格「打开方式 / 分享面板」悬浮窗：
 * - 参考 Apple visionOS Share Sheet 与 vision os design for quest/sample/ActivityViews.kt 样式
 * - 顶部固定「× + 文件缩略图 + 文件名 + ⋯」标题栏 + Haze 渐进式模糊
 * - 横向「设备与快捷发送」圆图标行（已连接手机 / 我的 Quest / InstallerX / 图片查看器 / 系统打开 / 系统分享）
 * - 横向「推荐应用」行（实时查询系统中可打开此 MIME 类型的应用与图标）
 * - 圆角分组操作列表（用其他应用打开 / 系统分享 / 显示简介 / 复制路径 / 发送到手机或保存到 Quest）
 */
class OmniFileShareWindowActivity : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val path = intent.getStringExtra(EXTRA_FILE_PATH)
        if (path.isNullOrBlank()) {
            finish()
            return
        }
        renderShareSheet(path)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val path = intent.getStringExtra(EXTRA_FILE_PATH)
        if (!path.isNullOrBlank()) {
            renderShareSheet(path)
        }
    }

    private fun renderShareSheet(filePath: String) {
        setContent {
            val settings by vm.settings.collectAsState()
            val container = remember { OmniContainer.get(this) }
            val controller = remember { OmniFilesController(this, container.shizuku) }
            val runtime by container.phoneCast.runtime.collectAsState()
            val connectedDevice = runtime.activeDevice?.takeIf { runtime.connected }
            val toast by controller.toastMessage.collectAsState()

            val entry = remember(filePath) {
                val file = File(filePath)
                if (filePath.onPhone()) {
                    OmniFileEntry(
                        path = filePath,
                        name = file.name.ifBlank { filePath },
                        isDirectory = intent.getBooleanExtra(EXTRA_IS_DIR, false),
                        sizeBytes = intent.getLongExtra(EXTRA_SIZE_BYTES, 0L),
                        lastModifiedMs = intent.getLongExtra(EXTRA_MODIFIED_MS, 0L),
                        childCount = intent.getIntExtra(EXTRA_CHILD_COUNT, 0),
                        extension = file.extension.lowercase(),
                        kindLabel = intent.getStringExtra(EXTRA_KIND_LABEL).orEmpty().ifBlank { "文件" }
                    )
                } else {
                    val isDir = file.isDirectory
                    val ext = if (isDir) "" else file.extension.lowercase()
                    val kind = when {
                        isDir -> "文件夹"
                        ext in OmniFileEntry.IMAGE_EXTENSIONS -> "图像"
                        ext in OmniFileEntry.VIDEO_EXTENSIONS -> "视频"
                        ext in OmniFileEntry.ARCHIVE_EXTENSIONS -> "压缩归档"
                        ext in OmniFileEntry.APK_EXTENSIONS -> "安装包"
                        ext in setOf("mp3", "wav", "flac", "ogg", "m4a", "aac") -> "音频"
                        ext == "pdf" -> "PDF 文稿"
                        ext in setOf("kt", "kts", "java", "json", "xml", "md", "txt", "log", "sh", "py") -> "文本 / 代码"
                        ext.isNotBlank() -> "${ext.uppercase()} 文件"
                        else -> "文稿"
                    }
                    OmniFileEntry(
                        path = file.absolutePath,
                        name = file.name.ifBlank { file.absolutePath },
                        isDirectory = isDir,
                        sizeBytes = if (isDir) 0L else file.length(),
                        lastModifiedMs = file.lastModified(),
                        childCount = if (isDir) runCatching { file.listFiles()?.size ?: 0 }.getOrDefault(0) else 0,
                        extension = ext,
                        kindLabel = kind
                    )
                }
            }

            val mimeType = remember(entry.extension, entry.isDirectory) {
                resolveMimeType(entry)
            }
            val openWithApps = remember(entry.path, mimeType) {
                if (entry.path.onPhone() || entry.isDirectory) emptyList()
                else queryOpenWithApps(this@OmniFileShareWindowActivity, entry.path, mimeType)
            }

            LaunchedEffect(toast) {
                if (toast != null) {
                    delay(2400L)
                    controller.clearToast()
                }
            }

            val ambientColor = com.omniquest.app.rememberSyncedAmbientColor(settings)
            OmniQuestSpatialTheme(
                themeMode = settings.themeMode,
                glassOpacity = settings.glassOpacity,
                blurStrength = settings.blurStrength,
                lowOverheadMode = settings.lowOverheadMode,
                animationsEnabled = settings.animationsEnabled,
                glassSpecularHighlight = false,
                sidebarOpacity = settings.sidebarOpacity,
                ambientColor = ambientColor
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(LocalSpatialTokens.current.windowSurface)
                        .systemBarsPadding()
                ) {
                    OmniShareSheetContent(
                        entry = entry,
                        connectedDevice = connectedDevice,
                        openWithApps = openWithApps,
                        toastMessage = toast,
                        onClose = { finishAndRemoveTask() },
                        onOpenWithApp = { target ->
                            launchOpenWithApp(entry.path, mimeType, target) { msg ->
                                controller.showToast(msg)
                            }
                        },
                        onSystemOpen = {
                            if (entry.path.onPhone()) {
                                controller.showToast("请先保存到 Quest 再用系统应用打开")
                            } else {
                                launchSystemOpen(entry.path, mimeType) { msg ->
                                    controller.showToast(msg)
                                }
                            }
                        },
                        onSystemShare = {
                            if (entry.path.onPhone()) {
                                controller.showToast("请先保存到 Quest 再分享")
                            } else {
                                launchSystemShare(entry.path, mimeType) { msg ->
                                    controller.showToast(msg)
                                }
                            }
                        },
                        onSendToPhone = {
                            connectedDevice?.let { dev ->
                                val targetDir = "$PHONE_PREFIX${dev.id}/sdcard/Download"
                                controller.copyEntriesToDirectory(listOf(entry.path), targetDir)
                                controller.showToast("正在发送到 ${dev.model} 的下载目录")
                            }
                        },
                        onSaveToQuest = {
                            controller.copyEntriesToDirectory(listOf(entry.path), controller.downloadsPath)
                            controller.showToast("正在保存到我的 Quest 下载目录")
                        },
                        onInstallApk = {
                            if (entry.path.onPhone()) {
                                com.omniquest.app.phonecast.startImport(this@OmniFileShareWindowActivity, apk = entry.path.remotePath())
                            } else {
                                container.installerX.launchInstallerWithPaths(listOf(entry.path))
                            }
                            finishAndRemoveTask()
                        },
                        onOpenImageViewer = {
                            OmniImageViewerWindowActivity.open(this@OmniFileShareWindowActivity, entry)
                            finishAndRemoveTask()
                        },
                        onGetInfo = {
                            OmniFileInfoWindowActivity.open(this@OmniFileShareWindowActivity, entry)
                        },
                        onCopyPath = {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("OmniFiles", entry.path))
                            controller.showToast("已复制文件路径")
                        }
                    )
                }
            }
        }
    }

    private fun buildFileUri(path: String): Uri? = runCatching {
        FileProvider.getUriForFile(this, "${packageName}.fileprovider", File(path))
    }.getOrNull()

    private fun launchOpenWithApp(
        path: String,
        mimeType: String,
        target: ResolvedAppTarget,
        onError: (String) -> Unit
    ) {
        val uri = buildFileUri(path) ?: run {
            onError("无法为该路径生成共享 URI")
            return
        }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            component = ComponentName(target.packageName, target.activityName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(viewIntent) }
            .onFailure { onError("无法打开 ${target.label}") }
    }

    private fun launchSystemOpen(path: String, mimeType: String, onError: (String) -> Unit) {
        val uri = buildFileUri(path) ?: run {
            onError("无法为该路径生成共享 URI")
            return
        }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(viewIntent, "打开方式").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(chooser) }
            .onFailure { onError("未找到可打开此文件的应用") }
    }

    private fun launchSystemShare(path: String, mimeType: String, onError: (String) -> Unit) {
        val uri = buildFileUri(path) ?: run {
            onError("无法为该路径生成共享 URI")
            return
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "分享文件").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(chooser) }
            .onFailure { onError("无法打开系统分享面板") }
    }

    companion object {
        private const val EXTRA_FILE_PATH = "extra_file_path"
        private const val EXTRA_IS_DIR = "extra_is_dir"
        private const val EXTRA_SIZE_BYTES = "extra_size_bytes"
        private const val EXTRA_MODIFIED_MS = "extra_modified_ms"
        private const val EXTRA_CHILD_COUNT = "extra_child_count"
        private const val EXTRA_KIND_LABEL = "extra_kind_label"

        fun open(context: Context, entry: OmniFileEntry) {
            val intent = Intent(context, OmniFileShareWindowActivity::class.java).apply {
                putExtra(EXTRA_FILE_PATH, entry.path)
                putExtra(EXTRA_IS_DIR, entry.isDirectory)
                putExtra(EXTRA_SIZE_BYTES, entry.sizeBytes)
                putExtra(EXTRA_MODIFIED_MS, entry.lastModifiedMs)
                putExtra(EXTRA_CHILD_COUNT, entry.childCount)
                putExtra(EXTRA_KIND_LABEL, entry.kindLabel)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }
            context.startActivity(intent)
        }
    }
}

private data class ResolvedAppTarget(
    val packageName: String,
    val activityName: String,
    val label: String,
    val icon: ImageBitmap?
)

private fun resolveMimeType(entry: OmniFileEntry): String {
    if (entry.isDirectory) return "resource/folder"
    val ext = entry.extension.lowercase()
    if (ext in OmniFileEntry.APK_EXTENSIONS) return "application/vnd.android.package-archive"
    val fromMap = if (ext.isNotBlank()) MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) else null
    if (!fromMap.isNullOrBlank()) return fromMap
    return when {
        entry.isImage -> "image/*"
        entry.isVideo -> "video/*"
        entry.isArchive -> "application/zip"
        ext in setOf("mp3", "wav", "flac", "ogg", "m4a", "aac") -> "audio/*"
        ext in setOf("txt", "md", "log", "json", "xml", "kt", "java", "py", "sh") -> "text/plain"
        else -> "*/*"
    }
}

private fun queryOpenWithApps(context: Context, path: String, mimeType: String): List<ResolvedAppTarget> {
    val pm = context.packageManager
    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(path))
    }.getOrNull() ?: return emptyList()
    val probe = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching {
        pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName to it.activityInfo.name }
            .take(10)
            .map { info ->
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.activityInfo.packageName)
                val icon = runCatching { drawableToBitmap(info.loadIcon(pm))?.asImageBitmap() }.getOrNull()
                ResolvedAppTarget(
                    packageName = info.activityInfo.packageName,
                    activityName = info.activityInfo.name,
                    label = label,
                    icon = icon
                )
            }
    }.getOrDefault(emptyList())
}

private fun drawableToBitmap(drawable: Drawable, sizePx: Int = 128): Bitmap? = runCatching {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    bmp
}.getOrNull()

@Composable
private fun OmniShareSheetContent(
    entry: OmniFileEntry,
    connectedDevice: com.omniquest.app.phonecast.PhoneDeviceRecord?,
    openWithApps: List<ResolvedAppTarget>,
    toastMessage: String?,
    onClose: () -> Unit,
    onOpenWithApp: (ResolvedAppTarget) -> Unit,
    onSystemOpen: () -> Unit,
    onSystemShare: () -> Unit,
    onSendToPhone: () -> Unit,
    onSaveToQuest: () -> Unit,
    onInstallApk: () -> Unit,
    onOpenImageViewer: () -> Unit,
    onGetInfo: () -> Unit,
    onCopyPath: () -> Unit
) {
    val windowHaze = remember { HazeState() }
    val sheetHaze = remember { HazeState() }
    val topBlurHeight = 82.dp
    var showMoreMenu by remember { mutableStateOf(false) }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var moreButtonBounds by remember { mutableStateOf<Rect?>(null) }

    val subtitle = if (entry.isDirectory) {
        "${entry.kindLabel} · ${entry.childCount} 项"
    } else {
        "${entry.kindLabel} · ${formatOmniFileSize(entry.sizeBytes)}"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootCoords = it }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(windowHaze)
        ) {
        // Offscreen 合成层：滚动内容 + 顶部渐进式模糊（与 OmniFileInfoWindowActivity 保持一致）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(sheetHaze)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 86.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 第一排：设备与快捷发送圆图标（参考 Apple visionOS Share Sheet 联系人/AirDrop 行）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (!entry.path.onPhone() && connectedDevice != null) {
                        ShareQuickCircleTile(
                            label = connectedDevice.model,
                            icon = Icons.Rounded.Smartphone,
                            iconContainerColor = Color(0xFF0A84FF),
                            showOnlineBadge = true,
                            onClick = onSendToPhone
                        )
                    }
                    if (entry.path.onPhone()) {
                        ShareQuickCircleTile(
                            label = "我的 Quest",
                            icon = Icons.Rounded.Devices,
                            iconContainerColor = Color(0xFF0A84FF),
                            onClick = onSaveToQuest
                        )
                    }
                    if (entry.isApkPackage) {
                        ShareQuickCircleTile(
                            label = "InstallerX",
                            icon = Icons.Rounded.InstallMobile,
                            iconContainerColor = Color(0xFF30D158),
                            onClick = onInstallApk
                        )
                    }
                    if (entry.isImage && !entry.path.onPhone()) {
                        ShareQuickCircleTile(
                            label = "图片查看器",
                            icon = Icons.Rounded.Image,
                            iconContainerColor = Color(0xFF5E5CE6),
                            onClick = onOpenImageViewer
                        )
                    }
                    ShareQuickCircleTile(
                        label = "其他应用",
                        icon = Icons.Rounded.OpenInNew,
                        iconContainerColor = Color.White.copy(alpha = 0.22f),
                        onClick = onSystemOpen
                    )
                    ShareQuickCircleTile(
                        label = "系统分享",
                        icon = Icons.Rounded.IosShare,
                        iconContainerColor = Color.White.copy(alpha = 0.22f),
                        onClick = onSystemShare
                    )
                }

                // 第二排：推荐「打开方式」应用列表（真实读取系统可处理该文件的应用图标与名称）
                if (openWithApps.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        openWithApps.forEach { app ->
                            ShareAppIconTile(
                                label = app.label,
                                icon = app.icon,
                                onClick = { onOpenWithApp(app) }
                            )
                        }
                    }
                }

                // 第一组圆角操作表（对应 ActivityViews.kt 的 QuestInsetTable）
                ShareInsetGroup(modifier = Modifier.padding(horizontal = 22.dp)) {
                    ShareOperationRow(
                        label = "用其他应用打开…",
                        icon = Icons.Rounded.Apps,
                        showDivider = true,
                        onClick = onSystemOpen
                    )
                    ShareOperationRow(
                        label = "系统分享…",
                        icon = Icons.Rounded.IosShare,
                        showDivider = false,
                        onClick = onSystemShare
                    )
                }

                // 第二组圆角操作表（文件操作与跨设备传送）
                ShareInsetGroup(modifier = Modifier.padding(horizontal = 22.dp)) {
                    if (!entry.path.onPhone() && connectedDevice != null) {
                        ShareOperationRow(
                            label = "发送到 ${connectedDevice.model}",
                            icon = Icons.Rounded.Smartphone,
                            showDivider = true,
                            onClick = onSendToPhone
                        )
                    } else if (entry.path.onPhone()) {
                        ShareOperationRow(
                            label = "保存到「我的 Quest / 下载」",
                            icon = Icons.Rounded.Download,
                            showDivider = true,
                            onClick = onSaveToQuest
                        )
                    }
                    if (entry.isApkPackage) {
                        ShareOperationRow(
                            label = "用 InstallerX 安装",
                            icon = Icons.Rounded.InstallMobile,
                            showDivider = true,
                            onClick = onInstallApk
                        )
                    }
                    ShareOperationRow(
                        label = "复制文件路径",
                        icon = Icons.Rounded.ContentCopy,
                        showDivider = true,
                        onClick = onCopyPath
                    )
                    ShareOperationRow(
                        label = "显示简介",
                        icon = Icons.Rounded.Info,
                        showDivider = false,
                        onClick = onGetInfo
                    )
                }
            }

            // 顶部渐进式模糊（DstOut 擦除 + Haze 渐进模糊无缝替换）
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topBlurHeight)
                    .drawBehind {
                        drawRect(color = Color.Black, blendMode = BlendMode.DstOut)
                    }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topBlurHeight)
                    .hazeEffect(
                        state = sheetHaze,
                        style = HazeStyle(
                            backgroundColor = Color.Transparent,
                            tint = HazeTint(Color.Transparent),
                            blurRadius = 16.dp,
                            noiseFactor = 0f
                        )
                    ) {
                        progressive = HazeProgressive.verticalGradient(
                            startIntensity = 1f,
                            endIntensity = 0f
                        )
                    }
            )
        }

        // 顶部固定标题栏：× 关闭按钮 + 文件缩略图 + 文件名与副标题 + ⋯ 更多按钮（复刻 ActivityViews.kt Modal Header）
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OmniGlassCircleButton(
                onClick = onClose,
                hazeState = sheetHaze,
                contentDescription = "关闭"
            ) { tint ->
                Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }

            OmniFileIcon(entry = entry, size = 44.dp)

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.64f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OmniGlassCircleButton(
                onClick = { showMoreMenu = !showMoreMenu },
                hazeState = sheetHaze,
                selected = showMoreMenu,
                contentDescription = "更多",
                modifier = Modifier.onGloballyPositioned { coords ->
                    rootCoords?.let { root ->
                        if (root.isAttached && coords.isAttached) {
                            moreButtonBounds = root.localBoundingBoxOf(coords, clipBounds = false)
                        }
                    }
                }
            ) { tint ->
                Icon(Icons.Rounded.MoreHoriz, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
        }
        }

        // 右上角「…」弹出菜单：复用项目统一的 OmniAnchoredVisionMenu（实时 Haze 模糊 + 弹性动画）
        OmniAnchoredVisionMenu(
            expanded = showMoreMenu,
            anchorBounds = moreButtonBounds,
            hazeState = windowHaze,
            onDismissRequest = { showMoreMenu = false },
            width = 216.dp,
            horizontalAlignFraction = 0.85f
        ) {
            OmniVisionMenuRow(
                label = "复制文件路径",
                leadingIcon = Icons.Rounded.ContentCopy,
                onClick = {
                    showMoreMenu = false
                    onCopyPath()
                }
            )
            OmniVisionMenuRow(
                label = "显示简介",
                leadingIcon = Icons.Rounded.Info,
                onClick = {
                    showMoreMenu = false
                    onGetInfo()
                }
            )
            OmniVisionMenuDivider()
            OmniVisionMenuRow(
                label = "关闭窗口",
                leadingIcon = Icons.Rounded.Close,
                onClick = {
                    showMoreMenu = false
                    onClose()
                }
            )
        }

        // 底部轻提示
        AnimatedVisibility(
            visible = toastMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xD820232A))
                    .padding(horizontal = 18.dp, vertical = 9.dp)
            ) {
                Text(
                    text = toastMessage.orEmpty(),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun ShareQuickCircleTile(
    label: String,
    icon: ImageVector,
    iconContainerColor: Color,
    showOnlineBadge: Boolean = false,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val highlight = if (hovered || focused) 0.14f else 0f

    Column(
        modifier = Modifier
            .width(84.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = highlight))
            .clickable(interactionSource = interaction, indication = ripple(), role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(54.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(iconContainerColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
            }
            if (showOnlineBadge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF30D158))
                )
            }
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.94f),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ShareAppIconTile(
    label: String,
    icon: ImageBitmap?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val highlight = if (hovered || focused) 0.14f else 0f

    Column(
        modifier = Modifier
            .width(84.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = highlight))
            .clickable(interactionSource = interaction, indication = ripple(), role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(14.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Apps, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.94f),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ShareInsetGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.08f)),
        content = content
    )
}

@Composable
private fun ShareOperationRow(
    label: String,
    icon: ImageVector,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val bg = if (hovered || focused) Color.White.copy(alpha = 0.10f) else Color.Transparent

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(bg)
            .clickable(interactionSource = interaction, indication = ripple(), role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.96f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(22.dp)
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp),
                color = Color.White.copy(alpha = 0.12f)
            )
        }
    }
}
