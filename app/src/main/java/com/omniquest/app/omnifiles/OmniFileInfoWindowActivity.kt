package com.omniquest.app.omnifiles

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniContainer
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.questui.QuestSeparator
import dev.questui.configureQuestGlass
import java.io.File

/**
 * 独立不可调整大小的 visionOS 风格「文件简介（Get Info）」空间窗口：
 * - 无边框、无高光，使用 Horizon OS 原生窗口玻璃
 * - 顶部固定「× + 简介」标题栏 + Haze 顶部渐进式模糊
 * - 支持大预览图/图标、打开/安装、详细信息键值表、位置路径复制与彩色标签管理
 */
class OmniFileInfoWindowActivity : ComponentActivity() {
    private val vm: OmniQuestViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureQuestGlass()
        val path = intent.getStringExtra(EXTRA_FILE_PATH)
        if (path.isNullOrBlank()) {
            finish()
            return
        }
        renderPath(path)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val path = intent.getStringExtra(EXTRA_FILE_PATH)
        if (!path.isNullOrBlank()) {
            renderPath(path)
        }
    }

    private fun renderPath(filePath: String) {
        setContent {
            val settings by vm.settings.collectAsState()
            val container = remember { OmniContainer.get(this) }
            val controller = remember { OmniFilesController(this, container.shizuku) }
            val config by controller.config.collectAsState()

            val file = remember(filePath) { File(filePath) }
            val entry = remember(filePath, config.fileTags) {
                if (filePath.onPhone()) return@remember OmniFileEntry(filePath,file.name,intent.getBooleanExtra("dir",false),
                    intent.getLongExtra("size",0),intent.getLongExtra("time",0),intent.getIntExtra("count",0),
                    file.extension.lowercase(),intent.getStringExtra("kind").orEmpty())
                val isDir = file.isDirectory
                val ext = if (isDir) "" else file.extension.lowercase()
                val childCount = if (isDir) {
                    runCatching { file.listFiles()?.size ?: 0 }.getOrDefault(0)
                } else 0
                val kind = when {
                    isDir -> "文件夹"
                    ext in OmniFileEntry.IMAGE_EXTENSIONS -> "图像"
                    ext in OmniFileEntry.VIDEO_EXTENSIONS -> "视频"
                    ext in OmniFileEntry.ARCHIVE_EXTENSIONS -> "压缩归档"
                    ext in OmniFileEntry.APK_EXTENSIONS -> "安装包"
                    ext in setOf("md", "markdown") -> "Markdown"
                    ext in setOf("kt", "kts", "java", "json", "xml", "txt", "log", "sh", "py") -> "文本 / 代码"
                    ext.isNotBlank() -> "${ext.uppercase()} 文件"
                    else -> "文稿"
                }
                val tags = config.fileTags[file.absolutePath]
                    ?.mapNotNull { name -> OmniFileTag.entries.firstOrNull { it.name == name } }
                    ?.toSet()
                    .orEmpty()
                OmniFileEntry(
                    path = file.absolutePath,
                    name = file.name.ifBlank { file.absolutePath },
                    isDirectory = isDir,
                    sizeBytes = if (isDir) 0L else file.length(),
                    lastModifiedMs = file.lastModified(),
                    childCount = childCount,
                    extension = ext,
                    kindLabel = kind,
                    tags = tags
                )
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
                    OmniFileInfoWindowContent(
                        entry = entry,
                        onClose = { finishAndRemoveTask() },
                        onOpen = {
                            if (entry.isApkPackage) {
                                if(entry.path.onPhone()) com.omniquest.app.phonecast.startImport(this@OmniFileInfoWindowActivity,apk=entry.path.remotePath())
                                else container.installerX.launchInstallerWithPaths(listOf(entry.path))
                            } else {
                                copyPath(entry.path)
                            }
                        },
                        onCopyPath = { copyPath(entry.path) },
                        onToggleTag = { tag ->
                            controller.toggleTag(listOf(entry.path), tag)
                        }
                    )
                }
            }
        }
    }

    private fun copyPath(path: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("OmniFiles", path))
    }

    companion object {
        private const val EXTRA_FILE_PATH = "extra_file_path"

        fun open(context: Context, entry: OmniFileEntry) {
            val intent = Intent(context, OmniFileInfoWindowActivity::class.java).apply {
                putExtra(EXTRA_FILE_PATH, entry.path)
                putExtra("dir",entry.isDirectory)
                putExtra("size",entry.sizeBytes)
                putExtra("time",entry.lastModifiedMs)
                putExtra("count",entry.childCount)
                putExtra("kind",entry.kindLabel)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }
            context.startActivity(intent)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OmniFileInfoWindowContent(
    entry: OmniFileEntry,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onCopyPath: () -> Unit,
    onToggleTag: (OmniFileTag) -> Unit
) {
    val infoHaze = remember { HazeState() }
    val topBlurHeight = 76.dp
    var showTagEditor by remember { mutableStateOf(false) }

    val prettyWhere = remember(entry.path) {
        val rel = entry.path
            .removePrefix("/storage/emulated/0")
            .removePrefix("/")
        val parts = rel.split("/").filter { it.isNotBlank() }.dropLast(1)
        if (parts.isEmpty()) "我的 Quest"
        else "我的 Quest  ›  " + parts.joinToString("  ›  ")
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Offscreen 合成层：滚动内容 + 顶部渐进式模糊（无重影、无额外色带）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(infoHaze)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 80.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // 居中大图标 / 缩略图预览
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    OmniFileIcon(entry = entry, size = 132.dp)
                }

                // 标题 + 类型与大小 + 蓝色 Open 胶囊按钮
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = entry.name,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${entry.kindLabel} - ${if (entry.isDirectory) "${entry.childCount} 项" else formatOmniFileSize(entry.sizeBytes)}",
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0A84FF))
                            .clickable(role = Role.Button, onClick = onOpen)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (entry.isApkPackage) "安装" else "打开",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Information（信息）分区
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "信息",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    InfoWindowRow("种类", entry.kindLabel)
                    QuestSeparator()
                    InfoWindowRow("打开方式", if (entry.isApkPackage) "InstallerX" else "系统默认")
                    QuestSeparator()
                    InfoWindowRow("大小", if (entry.isDirectory) "${entry.childCount} 项" else formatOmniFileSize(entry.sizeBytes))
                    QuestSeparator()
                    InfoWindowRow("创建时间", formatOmniDate(entry.lastModifiedMs))
                    QuestSeparator()
                    InfoWindowRow("修改时间", formatOmniDate(entry.lastModifiedMs))
                    QuestSeparator()
                    InfoWindowRow("上次打开", "--")
                    QuestSeparator()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onCopyPath)
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Text("位置", color = Color.White.copy(alpha = 0.62f), fontSize = 14.sp)
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = prettyWhere,
                            color = Color(0xFF33A1FF),
                            fontSize = 14.sp,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Tags（标签）分区
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "标签",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.18f))
                                .clickable(role = Role.Button) { showTagEditor = !showTagEditor }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (showTagEditor) "完成" else "添加标签",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (entry.tags.isNotEmpty() && !showTagEditor) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            entry.tags.forEach { tag ->
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(tag.color))
                                    Text(tag.label, color = Color.White, fontSize = 13.sp)
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = showTagEditor) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OmniFileTag.entries.forEach { tag ->
                                val active = tag in entry.tags
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (active) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f))
                                        .clickable(role = Role.Checkbox) { onToggleTag(tag) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(Modifier.size(9.dp).clip(CircleShape).background(tag.color))
                                    Text(tag.label, color = Color.White, fontSize = 13.sp)
                                    if (active) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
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
                        state = infoHaze,
                        style = HazeStyle(
                            backgroundColor = Color.Transparent,
                            tint = HazeTint(Color.Transparent),
                            blurRadius = 14.dp,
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

        // 顶部固定「× + 简介」标题栏（无高光无边框）
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(40.dp)
                    .clip(CircleShape)
                    .hazeEffect(
                        state = infoHaze,
                        style = HazeStyle(
                            backgroundColor = Color.Transparent,
                            tint = HazeTint(Color.White.copy(alpha = 0.20f)),
                            blurRadius = 18.dp,
                            noiseFactor = 0f
                        )
                    )
                    .clickable(role = Role.Button, onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(18.dp))
            }
            Text(
                text = "简介",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

@Composable
private fun InfoWindowRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White.copy(alpha = 0.62f), fontSize = 14.sp)
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            color = Color.White.copy(alpha = 0.96f),
            fontSize = 14.sp,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
