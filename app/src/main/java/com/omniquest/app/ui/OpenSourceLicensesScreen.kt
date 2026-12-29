package com.omniquest.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniquest.app.OmniQuestViewModel
import com.omniquest.core.designsystem.LocalSpatialTokens
import com.omniquest.core.designsystem.OmniQuestSpatialTheme
import dev.questui.QuestInsetTable
import dev.questui.QuestTextField
import dev.questui.QuestTextFieldShape
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass

private val LicenseTextPrimary = Color(0xF5FFFFFF)
private val LicenseTextSecondary = Color(0xA6FFFFFF)
private val LicenseTextTertiary = Color(0x73FFFFFF)
private val LicenseSidebarBg = Color(0x38000000)
private val LicenseButtonTint = Color.White.copy(alpha = 0.13f)
private val LicenseIconBlue = Color(0xFF0091FF)
private val LicenseSeparator = Color(0x15FFFFFF)

private enum class LicenseCategory(val id: String, val label: String, val icon: ImageVector) {
    All("all", "全部开源项目", Icons.Rounded.Apps),
    CorePorted("ported", "核心移植项目", Icons.Rounded.Extension),
    SystemPrivilege("system", "系统与特权", Icons.Rounded.Security),
    UiRendering("ui", "界面与渲染", Icons.Rounded.Palette),
    NetworkFiles("network", "网络与文件", Icons.Rounded.Lan),
    ImeDictionaries("ime", "输入法与词库", Icons.Rounded.Keyboard)
}

private data class OpenSourceEntry(
    val id: String,
    val name: String,
    val author: String,
    val licenseType: String,
    val summary: String,
    val url: String,
    val category: LicenseCategory,
    val assetPath: String? = null,
    val inlineLicenseText: String? = null
)

class OpenSourceLicensesWindow : SpatialToolActivity() {
    override val wrapWithQuestTheme = true

    @Composable
    override fun ToolContent() {
        val initialCategoryId = remember { intent.getStringExtra(EXTRA_INITIAL_CATEGORY) }
        OpenSourceLicensesSidebarTableScreen(
            initialCategoryId = initialCategoryId,
            onClose = { finish() }
        )
    }

    companion object {
        const val EXTRA_INITIAL_CATEGORY = "extra_initial_category"
    }
}

/**
 * 严格遵循 vision os design for quest 组件库 `Sidebar and Table` 布局（ExamplePanel.kt `Panel.SIDEBAR_TABLE`）：
 * 左侧半透明 Sidebar（带标题、项目计数徽章、分组折叠区）+ 右侧居中 Header 与 QuestInsetTable 表格视图。
 */
@Composable
fun OpenSourceLicensesSidebarTableScreen(
    initialCategoryId: String? = null,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val allEntries = remember(context) { buildOpenSourceCatalog(context) }

    var selectedCategoryId by rememberSaveable {
        mutableStateOf(
            LicenseCategory.entries.firstOrNull { it.id == initialCategoryId }?.id
                ?: LicenseCategory.All.id
        )
    }
    var selectedEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var imeSectionOpen by rememberSaveable { mutableStateOf(true) }
    var copiedNotice by remember { mutableStateOf(false) }

    val selectedEntry = remember(allEntries, selectedEntryId) {
        allEntries.firstOrNull { it.id == selectedEntryId }
    }
    val selectedCategory = remember(selectedCategoryId) {
        LicenseCategory.entries.firstOrNull { it.id == selectedCategoryId } ?: LicenseCategory.All
    }

    BackHandler(enabled = selectedEntry != null) {
        selectedEntryId = null
        copiedNotice = false
    }

    val imeEntries = remember(allEntries) {
        allEntries.filter { it.category == LicenseCategory.ImeDictionaries }
    }

    val filteredEntries = remember(allEntries, selectedCategory, searchQuery) {
        allEntries.filter { entry ->
            val matchCat = selectedCategory == LicenseCategory.All || entry.category == selectedCategory
            val q = searchQuery.trim()
            val matchQ = q.isBlank() ||
                entry.name.contains(q, ignoreCase = true) ||
                entry.author.contains(q, ignoreCase = true) ||
                entry.licenseType.contains(q, ignoreCase = true) ||
                entry.summary.contains(q, ignoreCase = true)
            matchCat && matchQ
        }
    }

    val groupedEntries = remember(filteredEntries) {
        filteredEntries.groupBy { it.category }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sidebarWidth = (maxWidth / 4).coerceIn(220.dp, 310.dp)
        val tableInset = ((maxWidth - sidebarWidth) * 0.06f).coerceIn(18.dp, 64.dp)

        Row(Modifier.fillMaxSize()) {
            // Left Sidebar (VisionOS Sidebar and Table)
            Column(
                Modifier
                    .width(sidebarWidth)
                    .fillMaxHeight()
                    .background(LicenseSidebarBg)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "开源许可证",
                        Modifier.weight(1f),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = LicenseTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = CircleShape,
                        color = LicenseButtonTint
                    ) {
                        Box(
                            Modifier
                                .height(32.dp)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("${allEntries.size}", fontSize = 13.sp, color = LicenseTextPrimary)
                        }
                    }
                }

                listOf(
                    LicenseCategory.All,
                    LicenseCategory.CorePorted,
                    LicenseCategory.SystemPrivilege,
                    LicenseCategory.UiRendering,
                    LicenseCategory.NetworkFiles
                ).forEach { cat ->
                    val count = if (cat == LicenseCategory.All) allEntries.size
                    else allEntries.count { it.category == cat }
                    LicenseSidebarLabel(
                        label = cat.label,
                        icon = cat.icon,
                        selected = selectedEntry == null && selectedCategory == cat,
                        count = count.toString(),
                        onClick = {
                            selectedCategoryId = cat.id
                            selectedEntryId = null
                            copiedNotice = false
                        }
                    )
                }

                // Collapsible Section Title (exact ExamplePanel SidebarExample pattern)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .clickable { imeSectionOpen = !imeSectionOpen }
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "输入法与词库",
                        Modifier.weight(1f),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LicenseTextPrimary
                    )
                    Text(
                        if (imeSectionOpen) "⌄" else "›",
                        fontSize = 22.sp,
                        color = LicenseTextSecondary
                    )
                }

                if (imeSectionOpen) {
                    LicenseSidebarLabel(
                        label = "全部词库与引擎",
                        icon = Icons.Rounded.Keyboard,
                        selected = selectedEntry == null && selectedCategory == LicenseCategory.ImeDictionaries,
                        count = imeEntries.size.toString(),
                        onClick = {
                            selectedCategoryId = LicenseCategory.ImeDictionaries.id
                            selectedEntryId = null
                            copiedNotice = false
                        }
                    )
                    imeEntries.forEach { entry ->
                        LicenseSidebarLabel(
                            label = entry.name,
                            icon = Icons.Rounded.Description,
                            selected = selectedEntry?.id == entry.id,
                            count = null,
                            onClick = {
                                selectedCategoryId = LicenseCategory.ImeDictionaries.id
                                selectedEntryId = entry.id
                                copiedNotice = false
                            }
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }

            // Right Table Pane (VisionOS Header + QuestInsetTable)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                LicensePaneHeader(
                    title = selectedEntry?.name ?: selectedCategory.label,
                    leading = {
                        if (selectedEntry != null) {
                            LicenseCircleButton("返回列表", onClick = {
                                selectedEntryId = null
                                copiedNotice = false
                            }) {
                                Icon(
                                    Icons.Rounded.ArrowBackIosNew,
                                    contentDescription = "返回",
                                    tint = LicenseTextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            LicenseCircleButton("关闭窗口", onClick = onClose) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = LicenseTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    },
                    trailing = {
                        if (selectedEntry != null) {
                            val fullText = remember(selectedEntry) { resolveLicenseText(context, selectedEntry) }
                            LicenseCircleButton(
                                label = "复制协议正文",
                                active = copiedNotice,
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText(selectedEntry.name, fullText))
                                    copiedNotice = true
                                }
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = "复制",
                                    tint = LicenseTextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else {
                            QuestTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = "搜索开源项目或协议",
                                shape = QuestTextFieldShape.Pill,
                                modifier = Modifier.width(240.dp)
                            )
                        }
                    }
                )

                if (selectedEntry != null) {
                    val fullText = remember(selectedEntry) { resolveLicenseText(context, selectedEntry) }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = tableInset)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        Column {
                            TableSectionHeader("项目信息")
                            QuestInsetTable {
                                LicenseInfoTableRow("项目名称", selectedEntry.name, separator = true)
                                LicenseInfoTableRow("作者 / 版权", selectedEntry.author, separator = true)
                                LicenseInfoTableRow("开源协议", selectedEntry.licenseType, separator = true)
                                LicenseInfoTableRow("用途说明", selectedEntry.summary, separator = selectedEntry.url.isNotBlank())
                                if (selectedEntry.url.isNotBlank()) {
                                    LicenseInfoTableRow("项目地址", selectedEntry.url, separator = false)
                                }
                            }
                        }

                        Column {
                            TableSectionHeader(if (copiedNotice) "协议正文（已复制到剪贴板）" else "协议正文")
                            QuestInsetTable {
                                SelectionContainer {
                                    Text(
                                        text = fullText,
                                        color = LicenseTextSecondary,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(20.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = tableInset)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(28.dp)
                    ) {
                        if (groupedEntries.isEmpty()) {
                            QuestInsetTable {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("未找到匹配的开源项目", color = LicenseTextSecondary, fontSize = 15.sp)
                                }
                            }
                        } else {
                            groupedEntries.forEach { (category, entries) ->
                                Column {
                                    TableSectionHeader("${category.label}（${entries.size}）")
                                    QuestInsetTable {
                                        entries.forEachIndexed { idx, entry ->
                                            LicenseTableRow(
                                                entry = entry,
                                                separator = idx != entries.lastIndex,
                                                onClick = {
                                                    selectedEntryId = entry.id
                                                    copiedNotice = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LicensePaneHeader(
    title: String,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {}
) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(92.dp)
            .padding(horizontal = 24.dp)
    ) {
        Text(
            title,
            Modifier
                .align(Alignment.Center)
                .padding(horizontal = 64.dp),
            fontSize = 26.sp,
            lineHeight = 32.sp,
            fontWeight = FontWeight.Bold,
            color = LicenseTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            Modifier.align(Alignment.CenterStart),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) { leading() }
        Row(
            Modifier.align(Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) { trailing() }
    }
}

@Composable
private fun LicenseCircleButton(
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
    content: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .size(44.dp)
            .semantics { contentDescription = label },
        shape = CircleShape,
        color = Color.White.copy(alpha = if (active) 0.24f else 0.13f)
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun LicenseSidebarLabel(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    count: String?,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(CircleShape)
            .background(if (selected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = LicenseIconBlue, modifier = Modifier.size(20.dp))
        Text(
            label,
            Modifier.weight(1f),
            color = LicenseTextPrimary,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        count?.let { Text(it, color = LicenseTextSecondary, fontSize = 14.sp) }
    }
}

@Composable
private fun TableSectionHeader(title: String) {
    Box(
        Modifier
            .height(34.dp)
            .padding(start = 20.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = LicenseTextPrimary)
    }
}

@Composable
private fun LicenseTableRow(
    entry: OpenSourceEntry,
    separator: Boolean,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val fill by animateColorAsState(
        when {
            pressed -> Color(0x28FFFFFF)
            hovered || focused -> Color(0x20FFFFFF)
            else -> Color.Transparent
        },
        label = "LicenseRowFill"
    )
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .background(fill)
                .clickable(source, null, onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    entry.name,
                    color = LicenseTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${entry.author} · ${entry.summary}",
                    color = LicenseTextSecondary,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.White.copy(alpha = 0.12f)
            ) {
                Text(
                    entry.licenseType,
                    color = LicenseTextPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = LicenseTextTertiary,
                modifier = Modifier.size(20.dp)
            )
        }
        if (separator) {
            HorizontalDivider(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp),
                thickness = 1.dp,
                color = LicenseSeparator
            )
        }
    }
}

@Composable
private fun LicenseInfoTableRow(label: String, value: String, separator: Boolean) {
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(label, color = LicenseTextSecondary, fontSize = 14.sp, modifier = Modifier.width(100.dp))
            SelectionContainer(Modifier.weight(1f)) {
                Text(value, color = LicenseTextPrimary, fontSize = 15.sp)
            }
        }
        if (separator) {
            HorizontalDivider(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp),
                thickness = 1.dp,
                color = LicenseSeparator
            )
        }
    }
}

private fun buildOpenSourceCatalog(context: Context): List<OpenSourceEntry> {
    val list = mutableListOf(
        // 1. 核心移植项目
        OpenSourceEntry(
            id = "appopsnext",
            name = "AppOpsNext",
            author = "Copyright (C) 2026 1zumiii",
            licenseType = "GPL-3.0",
            summary = "应用 AppOps 权限控制、修改校验、模板批量套用、权限历史、访问监测与设置守护",
            url = "https://github.com/1zumiii/AppOpsNext",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/AppOpsNext-GPL-3.0.txt"
        ),
        OpenSourceEntry(
            id = "shizuku",
            name = "Shizuku",
            author = "Copyright (C) RikkaApps",
            licenseType = "Apache-2.0",
            summary = "内置 ADB / 无线调试特权服务与 Binder 转发框架",
            url = "https://github.com/RikkaApps/Shizuku",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/Shizuku-Apache-2.0.txt"
        ),
        OpenSourceEntry(
            id = "shizuku-api",
            name = "Shizuku API",
            author = "Copyright (C) RikkaApps",
            licenseType = "MIT",
            summary = "Shizuku 客户端 API 与 Provider 通信接口",
            url = "https://github.com/RikkaApps/Shizuku-API",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/Shizuku-API-MIT.txt"
        ),
        OpenSourceEntry(
            id = "installerx",
            name = "InstallerX-Revived",
            author = "Copyright (C) InstallerX Contributors",
            licenseType = "GPL-3.0",
            summary = "APK / APKS / XAPK / APKM 高级安装包解析与安装引擎",
            url = "https://github.com/wxxsfxyzm/InstallerX-Revived",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/AppOpsNext-GPL-3.0.txt"
        ),
        // 2. 系统与特权
        OpenSourceEntry(
            id = "hiddenapibypass",
            name = "AndroidHiddenApiBypass",
            author = "Copyright (C) LSPosed",
            licenseType = "Apache-2.0",
            summary = "Android 隐藏 API 访问支持库",
            url = "https://github.com/LSPosed/AndroidHiddenApiBypass",
            category = LicenseCategory.SystemPrivilege,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "libsu",
            name = "libsu",
            author = "Copyright (C) John Wu (topjohnwu)",
            licenseType = "Apache-2.0",
            summary = "Android Root Shell 与 RootService IPC 支持库（供 AppOpsNext Root 模式使用）",
            url = "https://github.com/topjohnwu/libsu",
            category = LicenseCategory.SystemPrivilege,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "rikkax-hidden",
            name = "RikkaX ParcelableList / HiddenApi / Refine",
            author = "Copyright (C) RikkaApps",
            licenseType = "MIT / Apache-2.0",
            summary = "Shizuku 服务端隐藏接口绑定与 Parcelable 列表传输支持",
            url = "https://github.com/RikkaApps",
            category = LicenseCategory.SystemPrivilege,
            inlineLicenseText = MIT_TEXT
        ),
        OpenSourceEntry(
            id = "conscrypt",
            name = "Conscrypt",
            author = "Copyright (C) The Android Open Source Project",
            licenseType = "Apache-2.0",
            summary = "ADB TLS 1.3 无线调试与加密通信安全提供者",
            url = "https://github.com/google/conscrypt",
            category = LicenseCategory.SystemPrivilege,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "bouncycastle",
            name = "Bouncy Castle (bcpkix)",
            author = "Copyright (C) The Legion of the Bouncy Castle Inc.",
            licenseType = "MIT",
            summary = "X.509 证书与 ADB 密钥生成支持库",
            url = "https://www.bouncycastle.org/",
            category = LicenseCategory.SystemPrivilege,
            inlineLicenseText = MIT_TEXT
        ),
        // 3. 界面与渲染
        OpenSourceEntry(
            id = "androidx-compose",
            name = "AndroidX & Jetpack Compose",
            author = "Copyright (C) The Android Open Source Project",
            licenseType = "Apache-2.0",
            summary = "Compose UI、Material 3、Room、DataStore、WorkManager、Lifecycle 与 Navigation",
            url = "https://developer.android.com/jetpack/androidx",
            category = LicenseCategory.UiRendering,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "haze",
            name = "Haze",
            author = "Copyright (C) Chris Banes",
            licenseType = "Apache-2.0",
            summary = "Jetpack Compose 实时毛玻璃与空间模糊效果库",
            url = "https://github.com/chrisbanes/haze",
            category = LicenseCategory.UiRendering,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "coil",
            name = "Coil",
            author = "Copyright (C) Coil Contributors",
            licenseType = "Apache-2.0",
            summary = "基于 Kotlin 协程的 Compose 异步图像与图标加载库",
            url = "https://github.com/coil-kt/coil",
            category = LicenseCategory.UiRendering,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "phosphor-icons",
            name = "Phosphor Icons",
            author = "Copyright (C) Phosphor Icons",
            licenseType = "MIT",
            summary = "AppOpsNext 界面使用的矢量图标集",
            url = "https://phosphoricons.com/",
            category = LicenseCategory.UiRendering,
            assetPath = "licenses/Phosphor-Icons-MIT.txt"
        ),
        // 4. 网络与文件
        OpenSourceEntry(
            id = "kotlin",
            name = "Kotlin & Kotlinx (Coroutines / Serialization)",
            author = "Copyright (C) JetBrains s.r.o.",
            licenseType = "Apache-2.0",
            summary = "Kotlin 标准库、协程异步框架与 JSON 序列化库",
            url = "https://kotlinlang.org/",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "okhttp",
            name = "OkHttp",
            author = "Copyright (C) Square, Inc.",
            licenseType = "Apache-2.0",
            summary = "HTTP/HTTPS 网络客户端与下载引擎",
            url = "https://square.github.io/okhttp/",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "gson",
            name = "Gson",
            author = "Copyright (C) Google Inc.",
            licenseType = "Apache-2.0",
            summary = "JSON 解析与序列化工具库",
            url = "https://github.com/google/gson",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "nanohttpd",
            name = "NanoHTTPD & WebSocket",
            author = "Copyright (C) NanoHttpd Contributors",
            licenseType = "BSD-3-Clause",
            summary = "局域网互联与无线文件传输内置轻量 HTTP/WebSocket 服务器",
            url = "https://github.com/NanoHttpd/nanohttpd",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = BSD_3_CLAUSE_TEXT
        ),
        OpenSourceEntry(
            id = "smbj",
            name = "SMBJ",
            author = "Copyright (C) Hierynomus",
            licenseType = "Apache-2.0",
            summary = "SMB2 / SMB3 局域网共享存储客户端",
            url = "https://github.com/hierynomus/smbj",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "commons-compress",
            name = "Apache Commons Compress & Commons Net",
            author = "Copyright (C) The Apache Software Foundation",
            licenseType = "Apache-2.0",
            summary = "ZIP / 7Z / TAR 归档解压与 FTP 网络存储支持",
            url = "https://commons.apache.org/",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "tukaani-xz",
            name = "XZ for Java (Tukaani)",
            author = "Lasse Collin & Igor Pavlov",
            licenseType = "0BSD / Public Domain",
            summary = "LZMA / XZ 压缩流解压支持",
            url = "https://tukaani.org/xz/java.html",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = "XZ for Java has been put into the public domain (0BSD). You can do whatever you want with it."
        ),
        OpenSourceEntry(
            id = "junrar",
            name = "Junrar",
            author = "Copyright (C) Edmund Wagner & Junrar Contributors",
            licenseType = "UnRAR Freeware",
            summary = "RAR 归档格式读取与解压支持",
            url = "https://github.com/junrar/junrar",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = "Junrar is licensed under the UnRAR license. Free to use for decompressing RAR archives; cannot be used to re-create the RAR compression algorithm."
        ),
        OpenSourceEntry(
            id = "zxing",
            name = "ZXing Core",
            author = "Copyright (C) ZXing Authors",
            licenseType = "Apache-2.0",
            summary = "设备配对与局域网互联二维码生成引擎",
            url = "https://github.com/zxing/zxing",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        // 4.5 OmniLink 协议互联五大移植项目与基础库
        OpenSourceEntry(
            id = "diplay-carplay",
            name = "DiPlay (Apple CarPlay 接收端)",
            author = "Copyright (C) shihabal3amri & DiPlay Contributors",
            licenseType = "GPL-3.0",
            summary = "OmniLink 协议互联 :core:carplay 完整协议栈、音视频引擎、ViewArea 自适应与副屏 HUD 移植来源（非苹果官方认证产品）",
            url = "https://github.com/shihabal3amri/DiPlay",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/DiPlay-GPL-3.0.txt"
        ),
        OpenSourceEntry(
            id = "carplay-for-android",
            name = "CarPlay for Android",
            author = "Copyright (C) Marshmellow31 & Contributors",
            licenseType = "GPL-3.0",
            summary = "动态空间窗口物理尺寸（widthPhysicalMm / heightPhysicalMm）与图标密度校准模型参考",
            url = "https://github.com/Marshmellow31/CarPlay-for-Android",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/DiPlay-GPL-3.0.txt"
        ),
        OpenSourceEntry(
            id = "carlink-androidauto",
            name = "CarLink / DiAuto (Android Auto)",
            author = "Copyright (C) F-e-n-y-x & DiAuto Contributors",
            licenseType = "AGPL-3.0",
            summary = "OmniLink 协议互联 :core:androidauto (AAP) 接收端与动态 DPI 适配参考（按 GPLv3 §13 组合声明）",
            url = "https://github.com/F-e-n-y-x/CarLink",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/CarLink-AGPL-3.0.txt"
        ),
        OpenSourceEntry(
            id = "openhc-hicar",
            name = "OpenHC (华为 HiCar 接收端)",
            author = "Copyright (C) GGBondLab & OpenHC Contributors",
            licenseType = "GPL-3.0",
            summary = "OmniLink 协议互联 :core:hicar 完整协议核心与 Android 适配层移植来源（非华为官方认证产品）",
            url = "https://github.com/GGBondLab/OpenHC",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/OpenHC-GPL-3.0.txt"
        ),
        OpenSourceEntry(
            id = "miauto-carlink",
            name = "MiAuto (ICCOA CarLink)",
            author = "Copyright (C) PiggyBackBayonet & MiAuto Contributors",
            licenseType = "AGPL-3.0",
            summary = "OmniLink 协议互联 :core:carlink 窗口方向透传策略与 ICCOA 适配来源（按 GPLv3 §13 组合声明）",
            url = "https://github.com/PiggyBackBayonet/MiAuto",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/MiAuto-AGPL-3.0.txt"
        ),
        OpenSourceEntry(
            id = "carone-carlife",
            name = "carone (百度 CarLife 接收端)",
            author = "Copyright (C) taksssss & carone Contributors",
            licenseType = "GPL-3.0",
            summary = "OmniLink 协议互联 :core:carlife 多通道 TCP、Protobuf 与 H.264/音频引擎移植来源",
            url = "https://github.com/taksssss/carone",
            category = LicenseCategory.CorePorted,
            assetPath = "licenses/carone-GPL-3.0.txt"
        ),
        OpenSourceEntry(
            id = "jmdns",
            name = "JmDNS",
            author = "Copyright (C) JmDNS Contributors",
            licenseType = "Apache-2.0",
            summary = "协议互联局域网 mDNS / Bonjour 服务发现与广播库",
            url = "https://github.com/jmdns/jmdns",
            category = LicenseCategory.NetworkFiles,
            inlineLicenseText = APACHE_2_0_TEXT
        ),
        OpenSourceEntry(
            id = "speexdsp",
            name = "SpeexDSP",
            author = "Copyright (C) Xiph.Org Foundation & Jean-Marc Valin",
            licenseType = "BSD-3-Clause",
            summary = "CarPlay 语音与通话回声消除（AEC）原生 arm64-v8a 库",
            url = "https://gitlab.xiph.org/xiph/speexdsp",
            category = LicenseCategory.UiRendering,
            inlineLicenseText = BSD_3_CLAUSE_TEXT
        )
    )

    // 5. 动态加载内置 Rime 输入法引擎与词库的全部开源许可（assets/quest_licenses/*）
    val questLicenseFiles = runCatching { context.assets.list("quest_licenses").orEmpty().sorted() }.getOrDefault(emptyList())
    questLicenseFiles.forEach { fileName ->
        val rawName = fileName.substringAfter('-').substringBeforeLast('.')
        val displayName = if (rawName == "sources") "Rime 来源与声明" else rawName
        list.add(
            OpenSourceEntry(
                id = "quest_ime_$fileName",
                name = displayName,
                author = "Rime / Rime Ice / Third-Party Contributors",
                licenseType = "Notice / Open Source",
                summary = "内置 OmniQuest 键盘 Rime 引擎与中文词库组件",
                url = "https://github.com/rime",
                category = LicenseCategory.ImeDictionaries,
                assetPath = "quest_licenses/$fileName"
            )
        )
    }

    return list
}

private fun resolveLicenseText(context: Context, entry: OpenSourceEntry): String {
    entry.assetPath?.let { path ->
        runCatching {
            context.assets.open(path).bufferedReader().use { it.readText() }
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return entry.inlineLicenseText ?: "${entry.name}\n${entry.author}\nLicense: ${entry.licenseType}\n${entry.url}"
}

private const val APACHE_2_0_TEXT = """Apache License
Version 2.0, January 2004
http://www.apache.org/licenses/

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License."""

private const val MIT_TEXT = """MIT License

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE."""

private const val BSD_3_CLAUSE_TEXT = """BSD 3-Clause License

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.
2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.
3. Neither the name of the copyright holder nor the names of its
   contributors may be used to endorse or promote products derived from
   this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED."""
