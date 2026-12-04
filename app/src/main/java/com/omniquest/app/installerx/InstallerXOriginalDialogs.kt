package com.omniquest.app.installerx

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import dev.questui.QuestActivityIndicator
import dev.questui.QuestProgressBar
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private data class OriginalDialogPalette(
    val isMiuix: Boolean,
    val cardBg: Color,
    val surfaceBlock: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondaryBg: Color,
    val onSecondary: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accentGreen: Color,
    val accentAmber: Color,
    val accentRed: Color,
    val cardRadius: Int,
    val blockRadius: Int
)

private fun paletteFor(style: InstallerXWindowStyle): OriginalDialogPalette =
    if (style == InstallerXWindowStyle.ORIGINAL_MIUIX) {
        OriginalDialogPalette(
            isMiuix = true,
            cardBg = Color(0xF51C1C1E),
            surfaceBlock = Color(0xFF2A2A2D),
            primary = Color(0xFF3482FF),
            onPrimary = Color.White,
            secondaryBg = Color(0xFF3A3A3D),
            onSecondary = Color(0xFFF2F2F7),
            textPrimary = Color(0xFFF5F5F7),
            textSecondary = Color(0xFFA0A0A6),
            accentGreen = Color(0xFF30D158),
            accentAmber = Color(0xFFFFB340),
            accentRed = Color(0xFFFF453A),
            cardRadius = 24,
            blockRadius = 16
        )
    } else {
        // InstallerX-Revived Material 3 Expressive dark tonal palette
        OriginalDialogPalette(
            isMiuix = false,
            cardBg = Color(0xF51B1F27),
            surfaceBlock = Color(0xFF252B36),
            primary = Color(0xFFA8C7FA),
            onPrimary = Color(0xFF062E6F),
            secondaryBg = Color(0xFF313846),
            onSecondary = Color(0xFFE3E8F2),
            textPrimary = Color(0xFFE3E8F2),
            textSecondary = Color(0xFFA8B3C5),
            accentGreen = Color(0xFF7FD99A),
            accentAmber = Color(0xFFFFCF70),
            accentRed = Color(0xFFFFB4AB),
            cardRadius = 28,
            blockRadius = 18
        )
    }

@Composable
internal fun OriginalStyleDialogHost(
    style: InstallerXWindowStyle,
    content: @Composable () -> Unit
) {
    val p = remember(style) { paletteFor(style) }
    val colorScheme = remember(p) {
        darkColorScheme(
            primary = p.primary,
            onPrimary = p.onPrimary,
            surface = p.cardBg,
            onSurface = p.textPrimary,
            surfaceVariant = p.surfaceBlock,
            onSurfaceVariant = p.textSecondary,
            error = p.accentRed
        )
    }
    MaterialTheme(colorScheme = colorScheme) {
        Box(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(14.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(p.cardRadius.dp),
                color = p.cardBg,
                tonalElevation = if (p.isMiuix) 0.dp else 6.dp
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun OriginalStyleLoading(style: InstallerXWindowStyle, title: String) {
    val p = remember(style) { paletteFor(style) }
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        QuestActivityIndicator(size = 40.dp, animated = true)
        Spacer(Modifier.height(16.dp))
        Text(title, color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun OriginalStyleError(style: InstallerXWindowStyle, message: String, onClose: () -> Unit) {
    val p = remember(style) { paletteFor(style) }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Rounded.ErrorOutline, null, tint = p.accentRed, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text("无法分析安装包", color = p.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(message, color = p.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onClose,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = p.primary, contentColor = p.onPrimary),
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) {
            Text("关闭", fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OriginalStyleInstallSession(
    style: InstallerXWindowStyle,
    controller: InstallerXController,
    session: InstallerXSession,
    initialConfig: InstallerXConfig,
    onClose: () -> Unit,
    onStartActivity: (Intent) -> Unit
) {
    val p = remember(style) { paletteFor(style) }
    val context = LocalContext.current
    val prefs by controller.store.preferences.collectAsState()
    val configs by controller.store.configs.collectAsState()
    val progress by session.progress.collectAsState()
    val result by session.result.collectAsState()
    val pending by session.pending.collectAsState()

    var config by remember(session) { mutableStateOf(initialConfig) }
    var packages by remember(session) { mutableStateOf(session.analysis.packages) }
    var destructiveRetry by remember { mutableStateOf(false) }
    var showPermissions by remember { mutableStateOf(false) }
    var showSplits by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var showRawError by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }

    LaunchedEffect(result) {
        if (result?.isSuccess == true && prefs.autoCloseAfterSuccessSeconds > 0) {
            countdown = prefs.autoCloseAfterSuccessSeconds
            while (countdown > 0) {
                delay(1000)
                countdown--
            }
            onClose()
        }
    }

    val firstPkg = packages.first()
    val selected = packages.filter { it.selectedForBatch && it.packageName !in session.completed }
    val ready = selected.isNotEmpty() && selected.all { pkg ->
        !controller.blocked(pkg, config) && pkg.splits.any { it.kind == SplitKind.BASE && it.selected }
    }
    val canReplace = controller.canReplace(config)
    val mismatch = selected.any {
        it.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.WARN
    }
    val failure = result?.exceptionOrNull()?.let(controller.executor::diagnoseFailure)

    Column(Modifier.fillMaxSize().padding(22.dp)) {
        // Scrollable main content
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top App Identity Header (InstallerX signature centered icon + label + package)
            val icon = firstPkg.iconBitmap
            Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(if (p.isMiuix) 16.dp else 18.dp))
                    .background(p.surfaceBlock),
                contentAlignment = Alignment.Center
            ) {
                if (icon != null) {
                    Image(icon.asImageBitmap(), null, Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Rounded.Android, null, tint = p.primary, modifier = Modifier.size(36.dp))
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (packages.size == 1) firstPkg.label else "${firstPkg.label} 等 ${packages.size} 个应用",
                    color = p.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (packages.size == 1) firstPkg.packageName else session.analysis.sourceDisplayName,
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // State-specific body
            when {
                progress != null -> {
                    val prog = progress!!
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(p.blockRadius.dp))
                            .background(p.surfaceBlock)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(prog.phase.label, color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("${(prog.fraction * 100).toInt().coerceIn(0, 100)}%", color = p.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        QuestProgressBar(
                            progress = prog.fraction.coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (prog.detail.isNotBlank()) {
                            Text(prog.detail, color = p.textSecondary, fontSize = 12.sp)
                        }
                    }
                    pending?.let { confirm ->
                        Button(
                            onClick = { onStartActivity(confirm); session.pending.value = null },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = p.primary, contentColor = p.onPrimary),
                            modifier = Modifier.fillMaxWidth().height(46.dp)
                        ) {
                            Text("继续系统确认", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                result?.isSuccess == true -> {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(p.blockRadius.dp))
                            .background(p.accentGreen.copy(alpha = 0.14f))
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = p.accentGreen, modifier = Modifier.size(34.dp))
                        Text("安装成功", color = p.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        packages.filter { it.packageName in session.completed }.forEach { pkg ->
                            Text("${pkg.label} · v${pkg.versionName} (${pkg.versionCode})", color = p.textSecondary, fontSize = 13.sp)
                        }
                    }
                }

                else -> {
                    // Error card if failed
                    if (failure != null) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(p.blockRadius.dp))
                                .background(p.accentRed.copy(alpha = 0.15f))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.ErrorOutline, null, tint = p.accentRed, modifier = Modifier.size(20.dp))
                                Text(failure.title, color = p.accentRed, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(failure.summary, color = p.textPrimary, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    if (showRawError) "收起日志" else "查看原始日志",
                                    color = p.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable { showRawError = !showRawError }
                                )
                                Text(
                                    "复制日志",
                                    color = p.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("InstallerX Error", failure.rawError))
                                        Toast.makeText(context, "已复制错误日志", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                            AnimatedVisibility(showRawError) {
                                Text(
                                    failure.rawError,
                                    color = p.textSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            failure.suggestedAction?.let { action ->
                                val allowed = ready && (action != SmartRetryAction.UNINSTALL_AND_REINSTALL ||
                                    (canReplace && config.signatureMismatchPolicy != SignaturePolicy.BLOCK))
                                FilledTonalButton(
                                    onClick = {
                                        if (action == SmartRetryAction.UNINSTALL_AND_REINSTALL) {
                                            destructiveRetry = true
                                        } else {
                                            config = when (action) {
                                                SmartRetryAction.ENABLE_DOWNGRADE -> config.copy(allowDowngrade = true)
                                                SmartRetryAction.ENABLE_BYPASS_LOW_SDK -> config.copy(bypassLowTargetSdk = true)
                                                SmartRetryAction.ENABLE_TEST_ONLY -> config.copy(allowTestOnly = true)
                                                else -> config
                                            }
                                            controller.start(session, packages, config, action)
                                        }
                                    },
                                    enabled = allowed,
                                    shape = CircleShape,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(action.label, fontSize = 13.sp)
                                }
                            }
                        }
                    }

                    // Info summary block (Miuix key-value rows vs M3 info chips)
                    if (p.isMiuix) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(p.blockRadius.dp))
                                .background(p.surfaceBlock)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (prefs.showVersionAndSdkDiff) {
                                OriginalKvRow("版本", firstPkg.versionDiffLabel, p)
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                OriginalKvRow("SDK", "minSdk ${firstPkg.minSdk} · targetSdk ${firstPkg.targetSdk}", p)
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            }
                            OriginalKvRow("格式与大小", "${firstPkg.format.label} · ${formatBytes(firstPkg.totalSizeBytes)}", p)
                            if (firstPkg.declaredAbis.isNotEmpty()) {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                OriginalKvRow("架构 ABI", firstPkg.declaredAbis.joinToString(", "), p)
                            }
                            if (prefs.verifySignature) {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                OriginalKvRow(
                                    "签名校验",
                                    firstPkg.signatureStatus.label,
                                    p,
                                    valueColor = when (firstPkg.signatureStatus) {
                                        SignatureMatchStatus.MATCH, SignatureMatchStatus.NEW_INSTALL -> p.accentGreen
                                        SignatureMatchStatus.MISMATCH -> p.accentRed
                                        else -> p.accentAmber
                                    }
                                )
                            }
                        }
                    } else {
                        // M3 Expressive Chips + version card
                        if (prefs.showVersionAndSdkDiff) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(p.blockRadius.dp))
                                    .background(p.surfaceBlock)
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(firstPkg.versionDiffLabel, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OriginalPillChip(firstPkg.format.label, p.surfaceBlock, p.textPrimary)
                            OriginalPillChip(formatBytes(firstPkg.totalSizeBytes), p.surfaceBlock, p.textPrimary)
                            if (prefs.showVersionAndSdkDiff) {
                                OriginalPillChip("API ${firstPkg.minSdk}–${firstPkg.targetSdk}", p.surfaceBlock, p.textSecondary)
                            }
                            if (firstPkg.declaredAbis.isNotEmpty()) {
                                OriginalPillChip(firstPkg.declaredAbis.joinToString("/"), p.surfaceBlock, p.textSecondary)
                            }
                            if (prefs.verifySignature) {
                                val sigColor = when (firstPkg.signatureStatus) {
                                    SignatureMatchStatus.MATCH, SignatureMatchStatus.NEW_INSTALL -> p.accentGreen
                                    SignatureMatchStatus.MISMATCH -> p.accentRed
                                    else -> p.accentAmber
                                }
                                OriginalPillChip(firstPkg.signatureStatus.label, sigColor.copy(alpha = 0.16f), sigColor)
                            }
                        }
                    }

                    // Blacklist / Warning banners
                    packages.filter { it.isBlacklisted }.forEach { blk ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(p.blockRadius.dp))
                                .background(p.accentRed.copy(alpha = 0.16f))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.Warning, null, tint = p.accentRed, modifier = Modifier.size(20.dp))
                            Text(blk.blacklistReason ?: "该包在黑名单中，已阻止安装", color = p.accentRed, fontSize = 13.sp)
                        }
                    }

                    // Expandable Permissions
                    if (prefs.showPermissionsDiff && firstPkg.requestedPermissions.isNotEmpty()) {
                        OriginalExpandableSection(
                            title = "权限详情 (${firstPkg.requestedPermissions.size}，新增 ${firstPkg.newPermissions.size})",
                            expanded = showPermissions,
                            onToggle = { showPermissions = !showPermissions },
                            palette = p
                        ) {
                            firstPkg.requestedPermissions.take(24).forEach { perm ->
                                val isNew = perm in firstPkg.newPermissions
                                Text(
                                    text = (if (isNew) "+ " else "· ") + perm.substringAfterLast('.'),
                                    color = if (isNew) p.accentAmber else p.textSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    // Expandable Splits / Batch packages
                    if (packages.size > 1 || firstPkg.splits.size > 1) {
                        OriginalExpandableSection(
                            title = if (packages.size > 1) "批量安装包 (${packages.count { it.selectedForBatch }}/${packages.size})"
                            else "分包选择 (${firstPkg.splits.count { it.selected }}/${firstPkg.splits.size})",
                            expanded = showSplits,
                            onToggle = { showSplits = !showSplits },
                            palette = p
                        ) {
                            packages.forEachIndexed { pkgIdx, pkg ->
                                if (packages.size > 1) {
                                    Row(
                                        Modifier.fillMaxWidth().clickable {
                                            packages = packages.toMutableList().apply {
                                                set(pkgIdx, pkg.copy(selectedForBatch = !pkg.selectedForBatch))
                                            }
                                        },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        dev.questui.QuestCheckbox(
                                            checked = pkg.selectedForBatch,
                                            onCheckedChange = { checked ->
                                                packages = packages.toMutableList().apply {
                                                    set(pkgIdx, pkg.copy(selectedForBatch = checked))
                                                }
                                            },
                                            modifier = Modifier.padding(end = 10.dp)
                                        )
                                        Text("${pkg.label} (${pkg.versionName})", color = p.textPrimary, fontSize = 13.sp)
                                    }
                                }
                                pkg.splits.forEachIndexed { sIdx, split ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(start = if (packages.size > 1) 18.dp else 0.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        dev.questui.QuestCheckbox(
                                            checked = split.selected,
                                            enabled = split.kind != SplitKind.BASE,
                                            onCheckedChange = { checked ->
                                                val updatedSplits = pkg.splits.toMutableList().apply { set(sIdx, split.copy(selected = checked)) }
                                                packages = packages.toMutableList().apply { set(pkgIdx, pkg.copy(splits = updatedSplits)) }
                                            },
                                            modifier = Modifier.padding(end = 10.dp)
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(split.displayName, color = p.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${split.kind.label} · ${formatBytes(split.sizeBytes)}", color = p.textSecondary, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Expandable Install Options override
                    OriginalExpandableSection(
                        title = "安装选项与配置 (${config.name})",
                        expanded = showOptions,
                        onToggle = { showOptions = !showOptions },
                        palette = p
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            configs.forEach { c ->
                                val active = c.id == config.id
                                OriginalPillChip(
                                    text = c.name,
                                    bg = if (active) p.primary else Color.White.copy(alpha = 0.08f),
                                    fg = if (active) p.onPrimary else p.textPrimary,
                                    modifier = Modifier.clickable {
                                        config = c
                                        packages = packages.map { pkg ->
                                            pkg.copy(splits = pkg.splits.map { it.copy(selected = c.splitChooseAll || it.isOptimal || it.kind == SplitKind.BASE) })
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OriginalSwitchRow("允许降级 (-d)", config.allowDowngrade, p) { config = config.copy(allowDowngrade = it) }
                        OriginalSwitchRow("允许测试包 (-t)", config.allowTestOnly, p) { config = config.copy(allowTestOnly = it) }
                        OriginalSwitchRow("绕过低 Target SDK", config.bypassLowTargetSdk, p) { config = config.copy(bypassLowTargetSdk = it) }
                        OriginalSwitchRow("自动授予全部权限 (-g)", config.grantAllPermissions, p) { config = config.copy(grantAllPermissions = it) }
                        OriginalSwitchRow("安装后删除源文件", config.autoDelete, p) { config = config.copy(autoDelete = it) }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Bottom Action Bar
        when {
            progress != null -> {
                FilledTonalButton(
                    onClick = onClose,
                    shape = CircleShape,
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = p.secondaryBg, contentColor = p.onSecondary),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("后台继续", fontWeight = FontWeight.SemiBold)
                }
            }

            result?.isSuccess == true -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        onClick = onClose,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = p.secondaryBg, contentColor = p.onSecondary),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text(if (countdown > 0) "完成 (${countdown}s)" else "完成", fontWeight = FontWeight.SemiBold)
                    }
                    if (prefs.showOpenButtonAfterInstall) {
                        val openPkg = packages.firstOrNull { it.packageName in session.completed }
                        if (openPkg != null) {
                            Button(
                                onClick = { controller.openApp(openPkg.packageName); onClose() },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = p.primary, contentColor = p.onPrimary),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("打开应用", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            destructiveRetry -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("卸载旧版本将清除应用数据，确定继续？", color = p.accentRed, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(
                            onClick = { destructiveRetry = false },
                            shape = CircleShape,
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = p.secondaryBg, contentColor = p.onSecondary),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("返回") }
                        Button(
                            onClick = {
                                destructiveRetry = false
                                controller.start(
                                    session, packages, config, SmartRetryAction.UNINSTALL_AND_REINSTALL,
                                    if (failure?.suggestedAction == SmartRetryAction.UNINSTALL_AND_REINSTALL) session.failedPackage else null
                                )
                            },
                            enabled = ready,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = p.accentRed, contentColor = Color.White),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) { Text("卸载并安装", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }

            else -> {
                val isUpdate = selected.isNotEmpty() && selected.all { it.installedSnapshot != null }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        onClick = onClose,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = p.secondaryBg, contentColor = p.onSecondary),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text("取消", fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = {
                            if (mismatch) destructiveRetry = true else controller.start(session, packages, config)
                        },
                        enabled = ready && (!mismatch || canReplace),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = p.primary, contentColor = p.onPrimary),
                        modifier = Modifier.weight(1f).height(48.dp)
                    ) {
                        Text(
                            when {
                                mismatch -> "卸载并安装"
                                isUpdate -> "更新"
                                else -> "安装"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OriginalKvRow(
    label: String,
    value: String,
    p: OriginalDialogPalette,
    valueColor: Color = p.textPrimary
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = p.textSecondary, fontSize = 13.sp)
        Spacer(Modifier.width(12.dp))
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
    }
}

@Composable
private fun OriginalPillChip(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 11.dp, vertical = 5.dp)
    ) {
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun OriginalExpandableSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    palette: OriginalDialogPalette,
    content: @Composable () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(palette.blockRadius.dp))
            .background(palette.surfaceBlock)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, color = palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                null,
                tint = palette.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
        AnimatedVisibility(expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        }
    }
}

@Composable
private fun OriginalSwitchRow(label: String, checked: Boolean, p: OriginalDialogPalette, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = p.textPrimary, fontSize = 13.sp)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = p.onPrimary, checkedTrackColor = p.primary)
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
