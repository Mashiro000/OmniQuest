package com.omniquest.app.installerx

import com.omniquest.core.designsystem.SpatialDropdownMenu
import com.omniquest.core.designsystem.OmniVisionMenuRow
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import dev.questui.QuestActivityIndicator
import dev.questui.QuestInsetTable
import dev.questui.QuestProgressBar
import dev.questui.QuestPromptAction
import dev.questui.QuestPromptRole
import dev.questui.QuestTableRow
import dev.questui.QuestTheme
import dev.questui.QuestToggle
import dev.questui.visionSpecularBorder
import kotlinx.coroutines.delay
import metavrx.uiset.compose.button.ButtonStyle
import metavrx.uiset.compose.button.LabelButton
import metavrx.uiset.compose.card.SecondaryCard
import metavrx.uiset.compose.control.Checkbox as UiSetCheckbox
import metavrx.uiset.compose.control.Switch as UiSetSwitch
import metavrx.uiset.compose.theme.UiSetTheme

// region VisionOS Style (powered by `vision os design for quest` / dev.questui, transparent edge-to-edge)

private val VisionPrimaryText = Color(0xF5FFFFFF)
private val VisionSecondaryText = Color(0xB3FFFFFF)
private val VisionDividerColor = Color(0x24FFFFFF)
private val VisionGreen = Color(0xFFA5E5B7)
private val VisionAmber = Color(0xFFFFDAA7)
private val VisionRed = Color(0xFFFF8A80)

@Composable
internal fun VisionOsStyleDialogHost(content: @Composable ColumnScope.() -> Unit) {
    QuestTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .systemBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content
        )
    }
}

@Composable
internal fun VisionOsStyleLoading(message: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        QuestActivityIndicator(size = 30.dp, animated = true)
        Spacer(Modifier.height(14.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.titleMedium,
            color = VisionPrimaryText,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun VisionOsStyleError(error: String, onClose: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(44.dp), tint = VisionRed)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "无法分析安装包",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = VisionPrimaryText,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = VisionSecondaryText,
                textAlign = TextAlign.Center
            )
        }
        HorizontalDivider(color = VisionDividerColor)
        Spacer(Modifier.height(6.dp))
        QuestPromptAction(
            label = "复制错误信息",
            role = QuestPromptRole.SECONDARY,
            onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("InstallerX", error))
            }
        )
        QuestPromptAction(label = "关闭", role = QuestPromptRole.PRIMARY, onClick = onClose)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VisionOsStyleInstallSession(
    controller: InstallerXController,
    session: InstallerXSession,
    initialConfig: InstallerXConfig,
    onClose: () -> Unit,
    onStartActivity: (Intent) -> Unit
) {
    val context = LocalContext.current
    val store = controller.store
    val prefs by store.preferences.collectAsState()
    val configs by store.configs.collectAsState()
    val progress by session.progress.collectAsState()
    val result by session.result.collectAsState()
    val pending by session.pending.collectAsState()
    var config by remember(session) { mutableStateOf(initialConfig) }
    var packages by remember(session) { mutableStateOf(session.analysis.packages) }
    var destructiveRetry by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var showOptions by remember { mutableStateOf(false) }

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
    LaunchedEffect(pending) {
        pending?.let { confirm ->
            onStartActivity(confirm)
            session.pending.value = null
        }
    }

    val first = packages.first()
    val selected = packages.filter { it.selectedForBatch && it.packageName !in session.completed }
    val isUpdate = selected.isNotEmpty() && selected.all { it.installedSnapshot != null }
    val ready = selected.isNotEmpty() && selected.all { pkg ->
        !controller.blocked(pkg, config) && pkg.splits.any { it.kind == SplitKind.BASE && it.selected }
    }
    val canReplace = controller.canReplace(config)
    val mismatch = selected.any {
        it.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.WARN
    }
    val failure = result?.exceptionOrNull()?.let(controller.executor::diagnoseFailure)

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Centered VisionOS Alert Header
        val icon = first.iconBitmap
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .visionSpecularBorder(14.dp),
            contentAlignment = Alignment.Center
        ) {
            if (icon != null) {
                Image(icon.asImageBitmap(), null, Modifier.fillMaxSize())
            } else {
                Icon(Icons.Rounded.Android, null, Modifier.size(34.dp), tint = VisionPrimaryText)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (packages.size == 1) first.label else "${first.label} 等 ${packages.size} 个应用",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = VisionPrimaryText,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (packages.size == 1) {
                "${first.versionDiffLabel} · ${formatSizeShort(first.totalSizeBytes)}"
            } else {
                session.analysis.sourceDisplayName
            },
            style = MaterialTheme.typography.bodySmall,
            color = VisionSecondaryText,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            VisionPillBadge(first.format.label, VisionPrimaryText)
            val sigColor = when (first.signatureStatus) {
                SignatureMatchStatus.MATCH -> VisionGreen
                SignatureMatchStatus.MISMATCH -> VisionRed
                SignatureMatchStatus.UNKNOWN_APK_SIG -> VisionAmber
                else -> VisionPrimaryText
            }
            VisionPillBadge(first.signatureStatus.label, sigColor)
            if (packages.size == 1 && prefs.showVersionAndSdkDiff) {
                VisionPillBadge("SDK ${first.minSdk}→${first.targetSdk}", VisionSecondaryText)
            }
        }

        Spacer(Modifier.height(12.dp))

        // Scrollable Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            session.analysis.warnings.forEach { warning ->
                QuestInsetTable {
                    Text(
                        text = warning,
                        color = VisionAmber,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            when {
                progress != null -> {
                    val p = progress!!
                    QuestInsetTable {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(p.phase.label, color = VisionPrimaryText, fontWeight = FontWeight.Medium)
                            QuestProgressBar(p.fraction.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                            if (p.currentFile.isNotBlank()) {
                                Text(p.currentFile, color = VisionSecondaryText, style = MaterialTheme.typography.bodySmall)
                            }
                            if (p.totalBytes > 0) {
                                Text(
                                    "${formatSizeShort(p.writtenBytes)} / ${formatSizeShort(p.totalBytes)}",
                                    color = VisionSecondaryText,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (p.detail.isNotBlank()) {
                                Text(p.detail, color = VisionSecondaryText, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                result?.isSuccess == true -> {
                    QuestInsetTable {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, null, Modifier.size(34.dp), tint = VisionGreen)
                            Text("安装完成", color = VisionPrimaryText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            packages.filter { it.packageName in session.completed }.forEach { pkg ->
                                Text(
                                    "${pkg.label} · ${pkg.versionName} (${pkg.versionCode})",
                                    color = VisionSecondaryText,
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
                else -> {
                    if (failure != null) {
                        var showRaw by remember(failure) { mutableStateOf(false) }
                        QuestInsetTable {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(failure.title, color = VisionRed, fontWeight = FontWeight.SemiBold)
                                Text(failure.summary, color = VisionSecondaryText, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = if (showRaw) "收起日志" else "查看日志",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.clickable { showRaw = !showRaw }
                                    )
                                    Text(
                                        text = "复制日志",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.clickable {
                                            context.getSystemService(ClipboardManager::class.java)
                                                .setPrimaryClip(ClipData.newPlainText("InstallerX", failure.rawError))
                                        }
                                    )
                                }
                                if (showRaw) {
                                    Text(
                                        text = failure.rawError,
                                        color = VisionSecondaryText,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }

                    packages.forEachIndexed { index, pkg ->
                        VisionOsPackageCard(
                            pkg = pkg,
                            prefs = prefs,
                            config = config,
                            batch = packages.size > 1
                        ) { changed ->
                            packages = packages.toMutableList().apply { set(index, changed) }
                        }
                    }

                    QuestInsetTable {
                        QuestTableRow(
                            label = "本次安装选项",
                            onClick = { showOptions = !showOptions },
                            trailing = {
                                Icon(
                                    if (showOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = VisionSecondaryText
                                )
                            }
                        )
                        if (showOptions) {
                            HorizontalDivider(color = VisionDividerColor)
                            var cfgExpanded by remember { mutableStateOf(false) }
                            Box {
                                QuestTableRow(
                                    label = "配置方案 · ${config.name}",
                                    onClick = { cfgExpanded = true }
                                )
                                SpatialDropdownMenu(
                                    expanded = cfgExpanded,
                                    onDismissRequest = { cfgExpanded = false }
                                ) {
                                    configs.forEach { chosen ->
                                        OmniVisionMenuRow(
                                            label = chosen.name,
                                            checkmarkSlot = true,
                                            checked = chosen == config,
                                            onClick = {
                                                cfgExpanded = false
                                                config = chosen
                                                packages = packages.map { pkg ->
                                                    pkg.copy(splits = pkg.splits.map {
                                                        it.copy(selected = chosen.splitChooseAll || it.isOptimal || it.kind == SplitKind.BASE)
                                                    })
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            VisionToggleRow("允许降级 (-d)", config.allowDowngrade) { config = config.copy(allowDowngrade = it) }
                            VisionToggleRow("允许测试包 (-t)", config.allowTestOnly) { config = config.copy(allowTestOnly = it) }
                            VisionToggleRow("绕过低 Target SDK", config.bypassLowTargetSdk) { config = config.copy(bypassLowTargetSdk = it) }
                            VisionToggleRow("自动授予权限", config.grantAllPermissions) { config = config.copy(grantAllPermissions = it) }
                            VisionToggleRow("安装后删除源包", config.autoDelete) { config = config.copy(autoDelete = it) }
                        }
                    }

                    if (destructiveRetry) {
                        Text(
                            text = "卸载旧版本会清除该应用的本地数据。",
                            color = VisionRed,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else if (mismatch && !canReplace) {
                        Text(
                            text = "当前授权方式无法自动卸载旧版本，请先手动卸载。",
                            color = VisionAmber,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // VisionOS Bottom Action Stack (`QuestPromptAction`)
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = VisionDividerColor)
        Spacer(Modifier.height(4.dp))
        when {
            progress != null -> {
                pending?.let { action ->
                    QuestPromptAction("继续系统确认", QuestPromptRole.PRIMARY, onClick = {
                        onStartActivity(action)
                        session.pending.value = null
                    })
                }
                QuestPromptAction("后台继续", QuestPromptRole.SECONDARY, onClick = onClose)
            }
            result?.isSuccess == true -> {
                val installedPkg = packages.firstOrNull { it.packageName in session.completed }
                if (prefs.showOpenButtonAfterInstall && installedPkg != null) {
                    QuestPromptAction("打开应用", QuestPromptRole.PRIMARY, onClick = {
                        controller.openApp(installedPkg.packageName)
                        onClose()
                    })
                }
                QuestPromptAction(
                    label = if (countdown > 0) "完成 (${countdown}s)" else "完成",
                    role = if (prefs.showOpenButtonAfterInstall && installedPkg != null) QuestPromptRole.SECONDARY else QuestPromptRole.PRIMARY,
                    onClick = onClose
                )
            }
            destructiveRetry -> {
                QuestPromptAction(
                    label = "确认卸载旧版并安装",
                    role = QuestPromptRole.DESTRUCTIVE,
                    enabled = ready,
                    onClick = {
                        destructiveRetry = false
                        controller.start(
                            session, packages, config, SmartRetryAction.UNINSTALL_AND_REINSTALL,
                            if (failure?.suggestedAction == SmartRetryAction.UNINSTALL_AND_REINSTALL) session.failedPackage else null
                        )
                    }
                )
                QuestPromptAction("返回", QuestPromptRole.SECONDARY, onClick = { destructiveRetry = false })
            }
            else -> {
                if (failure != null && "MISSING_INSTALL_PERMISSION" in failure.rawError) {
                    QuestPromptAction("允许安装未知应用", QuestPromptRole.PRIMARY, onClick = {
                        onStartActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
                        )
                    })
                }
                failure?.suggestedAction?.let { action ->
                    val allowed = ready && (action != SmartRetryAction.UNINSTALL_AND_REINSTALL ||
                        (canReplace && config.signatureMismatchPolicy != SignaturePolicy.BLOCK))
                    QuestPromptAction(
                        label = action.label,
                        role = if (action == SmartRetryAction.UNINSTALL_AND_REINSTALL) QuestPromptRole.DESTRUCTIVE else QuestPromptRole.PRIMARY,
                        enabled = allowed,
                        onClick = {
                            if (action == SmartRetryAction.UNINSTALL_AND_REINSTALL) {
                                destructiveRetry = true
                            } else {
                                config = applySmartRetry(config, action)
                                controller.start(session, packages, config, action)
                            }
                        }
                    )
                }
                val primaryLabel = when {
                    mismatch -> "卸载旧版并安装"
                    isUpdate -> "更新"
                    else -> "安装"
                }
                QuestPromptAction(
                    label = primaryLabel,
                    role = if (mismatch) QuestPromptRole.DESTRUCTIVE else QuestPromptRole.PRIMARY,
                    enabled = ready && (!mismatch || canReplace),
                    onClick = {
                        if (mismatch) destructiveRetry = true else controller.start(session, packages, config)
                    }
                )
                QuestPromptAction("取消", QuestPromptRole.SECONDARY, onClick = onClose)
            }
        }
    }
}

@Composable
private fun VisionOsPackageCard(
    pkg: AnalyzedPackage,
    prefs: InstallerXPreferences,
    config: InstallerXConfig,
    batch: Boolean,
    update: (AnalyzedPackage) -> Unit
) {
    var showPerms by remember(pkg.packageName) { mutableStateOf(false) }
    var showSplits by remember(pkg.packageName) { mutableStateOf(false) }
    QuestInsetTable {
        if (batch) {
            VisionToggleRow("${pkg.label} (${pkg.versionName})", pkg.selectedForBatch) {
                update(pkg.copy(selectedForBatch = it))
            }
        } else {
            Text(
                text = pkg.packageName,
                color = VisionSecondaryText,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
        pkg.blacklistReason?.let {
            Text("已拦截 · $it", color = VisionRed, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        }
        if (pkg.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.BLOCK) {
            Text("签名策略已阻止安装", color = VisionRed, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        }
        if (prefs.showPermissionsDiff) {
            HorizontalDivider(color = VisionDividerColor)
            QuestTableRow(
                label = "权限差异 · ${pkg.newPermissions.size} 项新增",
                onClick = { showPerms = !showPerms },
                trailing = {
                    Icon(
                        if (showPerms) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = VisionSecondaryText
                    )
                }
            )
            if (showPerms) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (pkg.requestedPermissions.isEmpty()) {
                        Text("未声明权限", color = VisionSecondaryText, style = MaterialTheme.typography.bodySmall)
                    } else {
                        pkg.requestedPermissions.forEach { perm ->
                            val isNew = perm in pkg.newPermissions
                            Text(
                                text = if (isNew) "+ $perm" else perm,
                                color = if (isNew) VisionAmber else VisionSecondaryText,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
        if (pkg.splits.size > 1) {
            HorizontalDivider(color = VisionDividerColor)
            QuestTableRow(
                label = "分包 · ${pkg.splits.count { it.selected }}/${pkg.splits.size}",
                onClick = { showSplits = !showSplits },
                trailing = {
                    Icon(
                        if (showSplits) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = VisionSecondaryText
                    )
                }
            )
            if (showSplits && pkg.selectedForBatch) {
                pkg.splits.forEach { split ->
                    VisionToggleRow(
                        label = "${split.kind.label} · ${split.displayName}",
                        checked = split.selected,
                        enabled = split.kind != SplitKind.BASE
                    ) { checked ->
                        update(pkg.copy(splits = pkg.splits.map { if (it.id == split.id) it.copy(selected = checked) else it }))
                    }
                }
            }
        }
    }
}

@Composable
private fun VisionToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = VisionPrimaryText.copy(alpha = if (enabled) 1f else 0.5f),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        QuestToggle(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun VisionPillBadge(label: String, color: Color) {
    Surface(
        shape = CircleShape,
        color = color.copy(alpha = 0.14f),
        contentColor = color
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

// endregion

// region Quest System Style (powered by official Meta Quest `metavrx.uiset.compose`, single edge-to-edge system frame)

@Composable
internal fun QuestSystemStyleDialogHost(content: @Composable () -> Unit) {
    UiSetTheme {
        val scheme = UiSetTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(scheme.surface.container.brush)
                .systemBarsPadding()
        ) {
            content()
        }
    }
}

@Composable
internal fun QuestSystemStyleLoading(message: String) {
    val scheme = UiSetTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(34.dp),
            strokeWidth = 3.dp,
            color = scheme.link,
            trackColor = scheme.divider
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = message,
            style = UiSetTheme.typography.title,
            color = scheme.surface.content.primary
        )
    }
}

@Composable
internal fun QuestSystemStyleError(error: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scheme = UiSetTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(22.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(44.dp), tint = scheme.negative.content)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "无法分析安装包",
                style = UiSetTheme.typography.title,
                color = scheme.surface.content.primary
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = error,
                style = UiSetTheme.typography.body,
                color = scheme.surface.content.secondary,
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabelButton(
                label = "复制",
                onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("InstallerX", error))
                },
                style = ButtonStyle.Secondary,
                modifier = Modifier.weight(1f)
            )
            LabelButton(
                label = "关闭",
                onClick = onClose,
                style = ButtonStyle.Primary,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuestSystemStyleInstallSession(
    controller: InstallerXController,
    session: InstallerXSession,
    initialConfig: InstallerXConfig,
    onClose: () -> Unit,
    onStartActivity: (Intent) -> Unit
) {
    val context = LocalContext.current
    val scheme = UiSetTheme.colorScheme
    val typo = UiSetTheme.typography
    val primaryText = scheme.surface.content.primary
    val secondaryText = scheme.surface.content.secondary
    val store = controller.store
    val prefs by store.preferences.collectAsState()
    val configs by store.configs.collectAsState()
    val progress by session.progress.collectAsState()
    val result by session.result.collectAsState()
    val pending by session.pending.collectAsState()
    var config by remember(session) { mutableStateOf(initialConfig) }
    var packages by remember(session) { mutableStateOf(session.analysis.packages) }
    var destructiveRetry by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var showOptions by remember { mutableStateOf(false) }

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
    LaunchedEffect(pending) {
        pending?.let { confirm ->
            onStartActivity(confirm)
            session.pending.value = null
        }
    }

    val first = packages.first()
    val selected = packages.filter { it.selectedForBatch && it.packageName !in session.completed }
    val isUpdate = selected.isNotEmpty() && selected.all { it.installedSnapshot != null }
    val ready = selected.isNotEmpty() && selected.all { pkg ->
        !controller.blocked(pkg, config) && pkg.splits.any { it.kind == SplitKind.BASE && it.selected }
    }
    val canReplace = controller.canReplace(config)
    val mismatch = selected.any {
        it.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.WARN
    }
    val failure = result?.exceptionOrNull()?.let(controller.executor::diagnoseFailure)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(22.dp)
    ) {
        // Meta Quest UISet Dialog Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.surfaceVariant.container.brush),
                contentAlignment = Alignment.Center
            ) {
                val icon = first.iconBitmap
                if (icon != null) Image(icon.asImageBitmap(), null, Modifier.fillMaxSize())
                else Icon(Icons.Rounded.Android, null, Modifier.size(30.dp), tint = primaryText)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (packages.size == 1) first.label else "${first.label} 等 ${packages.size} 个应用",
                    style = typo.title,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (packages.size == 1) first.packageName else session.analysis.sourceDisplayName,
                    style = typo.bodySmall,
                    color = secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    QuestUiSetChip(first.format.label, secondaryText)
                    val sigColor = when (first.signatureStatus) {
                        SignatureMatchStatus.MATCH -> scheme.positive.content
                        SignatureMatchStatus.MISMATCH -> scheme.negative.content
                        SignatureMatchStatus.UNKNOWN_APK_SIG -> scheme.warning.content
                        else -> secondaryText
                    }
                    QuestUiSetChip(first.signatureStatus.label, sigColor)
                    if (packages.size == 1) {
                        QuestUiSetChip(formatSizeShort(first.totalSizeBytes), secondaryText)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = scheme.divider)
        Spacer(Modifier.height(12.dp))

        // Scrollable Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            session.analysis.warnings.forEach { warning ->
                SecondaryCard(modifier = Modifier.fillMaxWidth()) {
                    Text(warning, color = scheme.warning.content, style = typo.bodySmall)
                }
            }

            when {
                progress != null -> {
                    val p = progress!!
                    SecondaryCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(p.phase.label, style = typo.bodyStrong, color = primaryText)
                            LinearProgressIndicator(
                                progress = { p.fraction.coerceIn(0f, 1f) },
                                color = scheme.link,
                                trackColor = scheme.divider,
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
                            )
                            if (p.currentFile.isNotBlank()) {
                                Text(p.currentFile, style = typo.bodySmall, color = secondaryText)
                            }
                            if (p.totalBytes > 0) {
                                Text(
                                    "${formatSizeShort(p.writtenBytes)} / ${formatSizeShort(p.totalBytes)}",
                                    style = typo.bodySmall,
                                    color = secondaryText
                                )
                            }
                            if (p.detail.isNotBlank()) {
                                Text(p.detail, style = typo.bodySmall, color = secondaryText)
                            }
                        }
                    }
                }
                result?.isSuccess == true -> {
                    SecondaryCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, null, Modifier.size(36.dp), tint = scheme.positive.content)
                            Text("安装完成", style = typo.title, color = primaryText)
                            packages.filter { it.packageName in session.completed }.forEach { pkg ->
                                Text(
                                    "${pkg.label} · ${pkg.versionName} (${pkg.versionCode})",
                                    style = typo.bodySmall,
                                    color = secondaryText
                                )
                            }
                        }
                    }
                }
                else -> {
                    if (failure != null) {
                        var showRaw by remember(failure) { mutableStateOf(false) }
                        SecondaryCard(modifier = Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(failure.title, style = typo.bodyStrong, color = scheme.negative.content)
                                Text(failure.summary, style = typo.bodySmall, color = secondaryText)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LabelButton(
                                        label = if (showRaw) "收起日志" else "原始日志",
                                        onClick = { showRaw = !showRaw },
                                        style = ButtonStyle.Borderless
                                    )
                                    LabelButton(
                                        label = "复制",
                                        onClick = {
                                            context.getSystemService(ClipboardManager::class.java)
                                                .setPrimaryClip(ClipData.newPlainText("InstallerX", failure.rawError))
                                        },
                                        style = ButtonStyle.Borderless
                                    )
                                }
                                if (showRaw) {
                                    Text(
                                        text = failure.rawError,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = secondaryText
                                    )
                                }
                            }
                        }
                    }

                    packages.forEachIndexed { index, pkg ->
                        QuestSystemPackageCard(
                            pkg = pkg,
                            prefs = prefs,
                            config = config,
                            batch = packages.size > 1
                        ) { changed ->
                            packages = packages.toMutableList().apply { set(index, changed) }
                        }
                    }

                    SecondaryCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showOptions = !showOptions }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp), tint = primaryText)
                                Spacer(Modifier.width(8.dp))
                                Text("本次安装选项", style = typo.bodyStrong, color = primaryText, modifier = Modifier.weight(1f))
                                Icon(
                                    if (showOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = secondaryText
                                )
                            }
                            if (showOptions) {
                                HorizontalDivider(color = scheme.divider)
                                var cfgExpanded by remember { mutableStateOf(false) }
                                Box {
                                    LabelButton(
                                        label = "配置方案：${config.name}",
                                        onClick = { cfgExpanded = true },
                                        style = ButtonStyle.Secondary,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    SpatialDropdownMenu(expanded = cfgExpanded, onDismissRequest = { cfgExpanded = false }) {
                                        configs.forEach { chosen ->
                                            OmniVisionMenuRow(
                                                label = chosen.name,
                                            checkmarkSlot = true,
                                            checked = chosen == config,
                                                onClick = {
                                                    cfgExpanded = false
                                                    config = chosen
                                                    packages = packages.map { pkg ->
                                                        pkg.copy(splits = pkg.splits.map {
                                                            it.copy(selected = chosen.splitChooseAll || it.isOptimal || it.kind == SplitKind.BASE)
                                                        })
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                                QuestUiSetSwitchRow("允许降级 (-d)", config.allowDowngrade) { config = config.copy(allowDowngrade = it) }
                                QuestUiSetSwitchRow("允许测试包 (-t)", config.allowTestOnly) { config = config.copy(allowTestOnly = it) }
                                QuestUiSetSwitchRow("绕过低 Target SDK", config.bypassLowTargetSdk) { config = config.copy(bypassLowTargetSdk = it) }
                                QuestUiSetSwitchRow("自动授予权限", config.grantAllPermissions) { config = config.copy(grantAllPermissions = it) }
                                QuestUiSetSwitchRow("安装后删除源包", config.autoDelete) { config = config.copy(autoDelete = it) }
                            }
                        }
                    }

                    if (destructiveRetry) {
                        Text("卸载旧版本会删除该应用的本地数据。", color = scheme.negative.content, style = typo.bodySmall)
                    } else if (mismatch && !canReplace) {
                        Text("当前授权方式无法自动卸载旧版本，请先手动卸载。", color = scheme.warning.content, style = typo.bodySmall)
                    }
                }
            }
        }

        // Meta Quest UISet Dialog Footer Action Bar
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = scheme.divider)
        Spacer(Modifier.height(12.dp))
        when {
            progress != null -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pending?.let { action ->
                        LabelButton(
                            label = "继续系统确认",
                            onClick = {
                                onStartActivity(action)
                                session.pending.value = null
                            },
                            style = ButtonStyle.Primary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    LabelButton(
                        label = "后台继续",
                        onClick = onClose,
                        style = ButtonStyle.Secondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            result?.isSuccess == true -> {
                val installedPkg = packages.firstOrNull { it.packageName in session.completed }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (prefs.showOpenButtonAfterInstall && installedPkg != null) {
                        LabelButton(
                            label = "打开应用",
                            onClick = {
                                controller.openApp(installedPkg.packageName)
                                onClose()
                            },
                            style = ButtonStyle.Primary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    LabelButton(
                        label = if (countdown > 0) "完成 (${countdown}s)" else "完成",
                        onClick = onClose,
                        style = if (prefs.showOpenButtonAfterInstall && installedPkg != null) ButtonStyle.Secondary
                        else ButtonStyle.Primary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            destructiveRetry -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LabelButton(
                        label = "返回",
                        onClick = { destructiveRetry = false },
                        style = ButtonStyle.Secondary,
                        modifier = Modifier.weight(1f)
                    )
                    LabelButton(
                        label = "卸载旧版并安装",
                        onClick = {
                            destructiveRetry = false
                            controller.start(
                                session, packages, config, SmartRetryAction.UNINSTALL_AND_REINSTALL,
                                if (failure?.suggestedAction == SmartRetryAction.UNINSTALL_AND_REINSTALL) session.failedPackage else null
                            )
                        },
                        enabled = ready,
                        style = ButtonStyle.Destructive,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            else -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (failure != null && "MISSING_INSTALL_PERMISSION" in failure.rawError) {
                        LabelButton(
                            label = "允许安装未知应用",
                            onClick = {
                                onStartActivity(
                                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
                                )
                            },
                            style = ButtonStyle.Secondary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    failure?.suggestedAction?.let { action ->
                        val allowed = ready && (action != SmartRetryAction.UNINSTALL_AND_REINSTALL ||
                            (canReplace && config.signatureMismatchPolicy != SignaturePolicy.BLOCK))
                        LabelButton(
                            label = action.label,
                            onClick = {
                                if (action == SmartRetryAction.UNINSTALL_AND_REINSTALL) {
                                    destructiveRetry = true
                                } else {
                                    config = applySmartRetry(config, action)
                                    controller.start(session, packages, config, action)
                                }
                            },
                            enabled = allowed,
                            style = if (action == SmartRetryAction.UNINSTALL_AND_REINSTALL) ButtonStyle.Destructive
                            else ButtonStyle.Secondary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LabelButton(
                            label = "取消",
                            onClick = onClose,
                            style = ButtonStyle.Secondary,
                            modifier = Modifier.weight(1f)
                        )
                        val primaryLabel = when {
                            mismatch -> "卸载旧版并安装"
                            isUpdate -> "更新"
                            else -> "安装"
                        }
                        LabelButton(
                            label = primaryLabel,
                            onClick = {
                                if (mismatch) destructiveRetry = true else controller.start(session, packages, config)
                            },
                            enabled = ready && (!mismatch || canReplace),
                            style = if (mismatch) ButtonStyle.Destructive else ButtonStyle.Primary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestSystemPackageCard(
    pkg: AnalyzedPackage,
    prefs: InstallerXPreferences,
    config: InstallerXConfig,
    batch: Boolean,
    update: (AnalyzedPackage) -> Unit
) {
    val scheme = UiSetTheme.colorScheme
    val typo = UiSetTheme.typography
    val primaryText = scheme.surface.content.primary
    val secondaryText = scheme.surface.content.secondary
    var showPerms by remember(pkg.packageName) { mutableStateOf(false) }
    var showSplits by remember(pkg.packageName) { mutableStateOf(false) }
    SecondaryCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (batch) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    UiSetCheckbox(
                        checked = pkg.selectedForBatch,
                        onCheckedChange = { update(pkg.copy(selectedForBatch = it)) }
                    )
                    Column(Modifier.weight(1f)) {
                        Text(pkg.label, style = typo.bodyStrong, color = primaryText)
                        Text(pkg.packageName, style = typo.bodySmall, color = secondaryText)
                    }
                }
            }
            if (prefs.showVersionAndSdkDiff) {
                Text(pkg.versionDiffLabel, style = typo.bodySmall, color = primaryText)
                Text("minSdk ${pkg.minSdk} · targetSdk ${pkg.targetSdk}", style = typo.bodySmall, color = secondaryText)
            }
            pkg.blacklistReason?.let { Text("已拦截 · $it", color = scheme.negative.content, style = typo.bodySmall) }
            if (pkg.signatureStatus == SignatureMatchStatus.MISMATCH && config.signatureMismatchPolicy == SignaturePolicy.BLOCK) {
                Text("签名策略已阻止安装", color = scheme.negative.content, style = typo.bodySmall)
            }
            if (prefs.showPermissionsDiff) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showPerms = !showPerms }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Security, null, Modifier.size(16.dp), tint = primaryText)
                    Spacer(Modifier.width(6.dp))
                    Text("权限差异 · ${pkg.newPermissions.size} 项新增", style = typo.bodySmall, color = primaryText, modifier = Modifier.weight(1f))
                    Icon(if (showPerms) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(18.dp), tint = secondaryText)
                }
                if (showPerms) {
                    if (pkg.requestedPermissions.isEmpty()) {
                        Text("未声明权限", style = typo.bodySmall, color = secondaryText)
                    } else {
                        pkg.requestedPermissions.forEach { perm ->
                            val isNew = perm in pkg.newPermissions
                            Text(
                                text = if (isNew) "+ $perm" else perm,
                                fontSize = 11.sp,
                                color = if (isNew) scheme.warning.content else secondaryText
                            )
                        }
                    }
                }
            }
            if (pkg.splits.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { showSplits = !showSplits }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("分包 · ${pkg.splits.count { it.selected }}/${pkg.splits.size}", style = typo.bodySmall, color = primaryText, modifier = Modifier.weight(1f))
                    Icon(if (showSplits) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(18.dp), tint = secondaryText)
                }
                if (showSplits && pkg.selectedForBatch) {
                    pkg.splits.forEach { split ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            UiSetCheckbox(
                                checked = split.selected,
                                enabled = split.kind != SplitKind.BASE,
                                onCheckedChange = { checked ->
                                    update(pkg.copy(splits = pkg.splits.map { if (it.id == split.id) it.copy(selected = checked) else it }))
                                }
                            )
                            Text("${split.kind.label} · ${split.displayName}", style = typo.bodySmall, color = primaryText)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestUiSetSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val primaryText = UiSetTheme.colorScheme.surface.content.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = UiSetTheme.typography.bodySmall, color = primaryText, modifier = Modifier.weight(1f))
        UiSetSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun QuestUiSetChip(label: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(label, style = UiSetTheme.typography.caption, color = color)
    }
}

// endregion

private fun applySmartRetry(config: InstallerXConfig, action: SmartRetryAction): InstallerXConfig =
    when (action) {
        SmartRetryAction.ENABLE_DOWNGRADE -> config.copy(allowDowngrade = true)
        SmartRetryAction.ENABLE_BYPASS_LOW_SDK -> config.copy(bypassLowTargetSdk = true)
        SmartRetryAction.ENABLE_TEST_ONLY -> config.copy(allowTestOnly = true)
        SmartRetryAction.SWITCH_TO_NONE -> config.copy(authorizer = InstallerXAuthorizer.NONE)
        else -> config
    }

private fun formatSizeShort(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}
