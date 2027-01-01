package com.omniquest.app.phonecast

import android.content.Context
import android.content.pm.PackageManager
import android.os.StatFs
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.omniquest.app.OmniContainer
import com.omniquest.app.ui.*
import dev.questui.QuestActivityIndicator
import dev.questui.QuestCheckbox
import dev.questui.QuestProgressBar
import dev.questui.QuestPromptAction
import dev.questui.QuestSeparator
import dev.questui.QuestTheme
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.*
import java.util.UUID

private const val MB = 1048576L
private fun mb(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < MB -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes.toDouble() / MB)
}
private data class Payload(val path: String, val size: Long)
private data class Plan(
    val apks: List<Payload>,
    val folders: List<Payload>,
    val warnings: List<String>,
    val free: Long,
    val canAdbBackup: Boolean = false,
    val canRootPrivateData: Boolean = false
) {
    val apkSize = apks.sumOf { it.size }
}

private suspend fun inspect(ctx: Context, container: OmniContainer, pkg: String?, apk: String?): Plan {
    val files = container.phoneCast.files
    val free = StatFs(ctx.cacheDir.path).availableBytes
    if (apk!=null) {
        val size = files.shell("stat -c %s ${quote(storagePath(apk))}").trim().toLong()
        return Plan(listOf(Payload(apk,size)),emptyList(),emptyList(),free)
    }
    val paths = dataPaths(requireNotNull(pkg)) + "/sdcard/Android/media/$pkg"
    val meta = files.json("apk-paths?pkg=$pkg")?.let { JSONObject(it) }
    val apks = try {
        val parts = meta?.getJSONArray("files")
        if (parts != null) List(parts.length()) { i ->
            val obj = parts.getJSONObject(i)
            Payload(obj.getString("path"), obj.getLong("size"))
        } else packagePaths(files.shell("pm path $pkg")).map {
            Payload(it, files.shell("stat -c %s ${quote(it)}").trim().toLong())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
    val warnings = mutableListOf<String>()
    val local = try { ctx.packageManager.getPackageInfo(pkg,PackageManager.GET_SIGNING_CERTIFICATES) }
        catch (_: PackageManager.NameNotFoundException) { null }
    val app = container.phoneCast.runtime.value.remoteApps.find { it.packageName==pkg }
    if (local!=null) {
        warnings += "发送应用会更新 Quest 上的同名包"
        val version = meta?.getLong("version") ?: app?.versionCode ?: 0
        if (version in 1 until local.longVersionCode) warnings += "版本低于本机，可能无法降级"
        val remoteSign = meta?.optString("sign").orEmpty()
        if (remoteSign.isEmpty()) warnings += "安装时将核对签名"
        else if (local.signingInfo?.apkContentsSigners?.none { it.toCharsString()==remoteSign }==true)
            warnings += "签名冲突，可能无法覆盖安装"
    }
    val systemApp = meta?.optBoolean("system") ?: (app?.isSystem == true ||
        files.shell("pm list packages -s $pkg").lineSequence().any { it.trim() == "package:$pkg" })
    if (systemApp) warnings += "系统应用可能依赖厂商组件"
    val folders = paths.mapNotNull { path ->
        val size = try {
            files.measure(path,true)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            warnings += "无法读取 $path"
            null
        } ?: return@mapNotNull null
        if (size <= 0) return@mapNotNull null
        Payload(path,size)
    }
    val complete = apks.all { it.size > 0 && it.path.endsWith(".apk") }
    val pkgDump = runCatching {
        files.shell("dumpsys package ${quote(pkg)} | grep -E 'pkgFlags=|targetSdk=' | head -n 6")
    }.getOrDefault("")
    val allowBackup = pkgDump.contains("ALLOW_BACKUP")
    val isDebuggable = pkgDump.contains("DEBUGGABLE")
    val targetSdk = Regex("""targetSdk=(\d+)""").find(pkgDump)?.groupValues?.get(1)?.toIntOrNull() ?: 34
    val canAdbBackup = allowBackup && (targetSdk < 31 || isDebuggable)

    val phoneRoot = runCatching {
        files.shell("su -c id 2>/dev/null").contains("uid=0")
    }.getOrDefault(false)
    val questRoot = if (phoneRoot && container.shizuku.status.value.connected) {
        runCatching {
            container.shizuku.runShell("su -c id 2>/dev/null").getOrDefault("").contains("uid=0")
        }.getOrDefault(false)
    } else false

    return Plan(
        apks = if (complete) apks else emptyList(),
        folders = folders,
        warnings = warnings,
        free = free,
        canAdbBackup = canAdbBackup,
        canRootPrivateData = phoneRoot && questRoot
    )
}

private suspend fun transferAdbBackup(
    ctx: Context,
    container: OmniContainer,
    pkg: String,
    status: (String) -> Unit
) {
    val phone = container.phoneCast
    val sh = container.shizuku
    val tmp = File(ctx.cacheDir, "adb-backup-${UUID.randomUUID()}.ab")
    try {
        status("请在手机上点击「备份我的数据」确认…")
        phone.adbClient.openStream("exec:bu backup -noapk ${quote(pkg)}", timeoutMs = 15_000L).use { stream ->
            tmp.outputStream().buffered(131072).use { out ->
                val buf = ByteArray(131072)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = stream.inputStream.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            }
        }
        check(tmp.length() > 64L) { "手机端未生成有效备份（可能已取消或应用禁止 ADB 备份）" }
        status("正在恢复应用配置到 Quest（如有弹窗请点确认）…")
        sh.streamProcess("bu restore") { _, out ->
            tmp.inputStream().buffered(131072).use { input ->
                val buf = ByteArray(131072)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            }
        }
    } finally {
        tmp.delete()
    }
}

private suspend fun transferRootPrivateData(
    container: OmniContainer,
    pkg: String,
    status: (String) -> Unit
) {
    val phone = container.phoneCast
    val sh = container.shizuku
    val qPkg = quote(pkg)
    status("正在通过 Root 迁移 /data/data/$pkg …")
    val uidRaw = sh.runShell("dumpsys package $qPkg | grep -m1 'userId='").getOrThrow()
    val uid = Regex("""userId=(\d+)""").find(uidRaw)?.groupValues?.get(1)?.toIntOrNull()
        ?: error("无法获取 Quest 上 $pkg 的 UID，请先安装应用")
    sh.runShell("su -c 'am force-stop $pkg'").getOrThrow()
    phone.adbClient.openStream(
        "exec:su -c 'tar -cf - --exclude=cache --exclude=code_cache --exclude=no_backup -C /data/data/$pkg .'",
        timeoutMs = 15_000L
    ).use { stream ->
        sh.streamProcess("su -c 'tar -xomf - -C /data/data/$pkg'") { _, out ->
            val buf = ByteArray(131072)
            val buffered = out.buffered(131072)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = stream.inputStream.read(buf)
                if (n < 0) break
                buffered.write(buf, 0, n)
            }
            buffered.flush()
        }
    }
    sh.runShell("su -c 'chown -R $uid:$uid /data/data/$pkg && restorecon -RF /data/data/$pkg'").getOrThrow()
}

private suspend fun deploy(folder: Payload, container: OmniContainer, progress: (Long)->Unit) {
    val phone = container.phoneCast
    val sh = container.shizuku
    val dest = folder.path
    val parentDir = File(dest).parent ?: error("无效目标目录：$dest")
    val staging = "$parentDir/.omni-${UUID.randomUUID()}"
    val q = quote(staging)
    val qParent = quote(parentDir)
    val target = quote(dest)
    var received = 0L
    val tick: (Long)->Unit = {
        received += it
        progress(it)
    }
    suspend fun fallback(src: String, dst: String) {
        for (entry in phone.files.list(src)) {
            if (entry.name in setOf("cache","code_cache")) continue
            val child = "$dst/${entry.name}"
            if (entry.isDirectory) {
                sh.runShell("mkdir -p ${quote(child)}").getOrThrow()
                fallback(entry.path,child)
            } else sh.streamProcess("cat > ${quote(child)}") { _,out ->
                phone.adbClient.pullFileToStream(entry.path,out,tick).getOrThrow()
            }
        }
    }
    try {
        sh.runShell("mkdir -p $qParent && mkdir -p $q").getOrThrow()
        val streamed = phone.files.tar(dest) { input ->
            sh.streamProcess("toybox tar -xomf - -C $q") { _, output ->
                val buffered = output.buffered(262144)
                relayTar(input,buffered,tick)
                buffered.flush()
            }
        }
        if (!streamed) fallback(dest,staging)
        check(received > 0L || folder.size == 0L) { "未能从手机读取到数据文件（请确认手机端权限）" }
        currentCoroutineContext().ensureActive()
        // Rename within the same volume when possible, falling back to cp -rf if FUSE rejects mv.
        val merge = """
            set -e
            mkdir -p $qParent
            merge() {
                [ ! -L "${'$'}2" ] || exit 1
                if [ -d "${'$'}1" ] && [ -d "${'$'}2" ]; then
                    for child in "${'$'}1"/* "${'$'}1"/.[!.]* "${'$'}1"/..?*; do
                        [ -e "${'$'}child" ] || continue
                        merge "${'$'}child" "${'$'}2/${'$'}{child##*/}"
                    done
                else
                    [ ! -d "${'$'}2" ] || exit 1
                    mv -f "${'$'}1" "${'$'}2" 2>/dev/null || cp -rf "${'$'}1" "${'$'}2"
                fi
            }
            merge $q $target
        """.trimIndent()
        sh.runShell(merge).getOrThrow()
    } finally {
        withContext(NonCancellable) { sh.runShell("rm -rf $q") }
    }
}

private suspend fun installApp(ctx: Context, container: OmniContainer, plan: Plan, pkg: String?,
                               status: (String)->Unit, tick: (Long)->Unit) {
    val temp = File(ctx.cacheDir,"phone-${UUID.randomUUID()}")
    check(temp.mkdirs())
    try {
        if (pkg != null) container.phoneCast.files.json("apk-paths?pkg=$pkg")
        val paths = plan.apks.mapIndexed { index, part ->
            status("正在接收 ${File(part.path).name}")
            val out = File(temp,"$index-${File(part.path).name}")
            container.phoneCast.files.pull(part.path,out,part.size,tick)
            out.path
        }
        installReceived(ctx,container,paths,pkg,status)
    } finally { temp.deleteRecursively() }
}

private suspend fun installReceived(ctx: Context, container: OmniContainer, paths: List<String>,
                                     pkg: String?, status: (String) -> Unit) {
    val installer = container.installerX
    status("正在校验安装包…")
    val config = installer.store.resolveConfigForCaller(ctx.packageName).copy(
        allowInstallWithoutUserAction = true, enableCustomizeUser = false, enableManualDexopt = false)
    val analysis = installer.analyser.analyzePaths(paths,ctx.packageName,config).getOrThrow()
    try {
        val target = analysis.packages.singleOrNull() ?: error("安装包不完整")
        require(pkg == null || target.packageName == pkg) { "安装包与所选应用不匹配" }
        installer.executor.installPackage(target, config, ctx.packageName, onProgress = {
            status("后台安装 ${(it.fraction * 100).toInt()}% · ${it.detail}")
        }).getOrThrow()
    } finally {
        installer.analyser.cleanupWorkDir(analysis.tempWorkDir)
    }
}

@Composable
internal fun ImportPanel(
    container: OmniContainer,
    pkg: String?,
    apk: String?,
    lowOverheadMode: Boolean = false,
    close: () -> Unit
) {
    val ctx = LocalContext.current
    val device = remember { container.phoneCast.adbClient.transportIdentity }
    val runtime by container.phoneCast.runtime.collectAsState()
    val connected = runtime.connected && device === container.phoneCast.adbClient.transportIdentity
    val scope = rememberCoroutineScope()
    val ready by container.shizuku.status.collectAsState()

    var plan by remember { mutableStateOf<Plan?>(null) }
    var choice by remember { mutableStateOf(ImportChoice(data = pkg != null)) }
    var includeAdbBackup by remember { mutableStateOf(false) }
    var includeRootData by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var installed by remember { mutableStateOf(false) }
    var task by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("正在检查安装包与存储空间…") }
    var progress by remember { mutableStateOf("") }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(connected) {
        if (!connected && !done) {
            task?.cancel()
            status="手机连接已变化，请重新打开导入窗口"
        }
    }
    LaunchedEffect(Unit) {
        if (!connected) return@LaunchedEffect
        try {
            val p = withContext(Dispatchers.IO) { inspect(ctx,container,pkg,apk) }
            plan=p
            choice = ImportChoice(p.apks.isNotEmpty(), p.folders.isNotEmpty())
            includeAdbBackup = false
            includeRootData = p.canRootPrivateData
            status=""
        } catch (e: Exception) { status=e.message ?: "检查失败" }
    }
    val appLabel = remember(pkg, apk, runtime.remoteApps) {
        runtime.remoteApps.find { it.packageName == pkg }?.label?.takeIf { it.isNotBlank() }
            ?: pkg ?: File(apk.orEmpty()).name.ifBlank { "未知应用" }
    }
    val appSub = remember(pkg, apk) {
        if (pkg != null) pkg else File(apk.orEmpty()).name
    }
    // Only frosted glass (when Horizon OS window blur is active) or solid opaque (when lowOverheadMode disables blur) — never raw transparent.
    val windowBg = if (lowOverheadMode) Color(0xFF26262A) else Color(0xFF959595).copy(alpha = 0.25f)

    QuestTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(windowBg)
                .systemBarsPadding()
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 居中圆徽章 + 标题 + 应用信息（与 QuestUI CodeAlert / PhonePairWindowActivity 完全一致）
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            done -> Color(0x2E30D158)
                            !connected -> Color(0x2EFF9F0A)
                            else -> Color(0x2E5AC8FA)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                    contentDescription = null,
                    tint = when {
                        done -> Color(0xFF30D158)
                        !connected -> Color(0xFFFFB340)
                        else -> Color(0xFF5AC8FA)
                    },
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "导入到 Quest",
                color = Color(0xF5FFFFFF),
                fontSize = 20.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (appLabel != appSub) "$appLabel · $appSub" else appSub,
                color = Color(0xB3FFFFFF),
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (plan == null && status.isNotEmpty() && task == null && !done) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x26000000))
                            .padding(horizontal = 16.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (connected) {
                            QuestActivityIndicator(size = 20.dp, animated = true)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = Color(0xFFFFB340),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = status,
                            color = Color(0xF5FFFFFF),
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )
                    }
                }

                if (task != null || done) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x26000000))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (done) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF30D158),
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                QuestActivityIndicator(size = 18.dp, animated = true)
                            }
                            Text(
                                text = status.ifEmpty { if (done) "导入完成" else "正在传输…" },
                                color = Color(0xF5FFFFFF),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (progress.isNotEmpty()) {
                            QuestProgressBar(
                                progress = if (done) 1f else fraction,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = progress,
                                color = Color(0xB3FFFFFF),
                                fontSize = 12.5.sp
                            )
                        }
                    }
                } else {
                    if (status.isNotEmpty() && plan != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x26FF9F0A))
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = Color(0xFFFFB340),
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = status,
                                color = Color(0xFFFFD6A5),
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }

                    plan?.let { p ->
                        val dataSize = p.folders.sumOf { it.size }
                        val need = requiredBytes(if (choice.app) p.apkSize else 0, if (choice.data) dataSize else 0)

                        if (pkg != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0x26000000))
                            ) {
                                ImportSelectRow(
                                    icon = Icons.Rounded.Android,
                                    iconTint = Color(0xFF30D158),
                                    title = "应用安装包（APK${if (p.apks.size > 1) " · ${p.apks.size} 个分包" else ""}）",
                                    subtitle = if (p.apks.isEmpty()) "未找到完整安装包" else "大小 ${mb(p.apkSize)} · 自动调用 InstallerX 安装",
                                    checked = choice.app,
                                    enabled = p.apks.isNotEmpty(),
                                    showDivider = true,
                                    onClick = { choice = choice.copy(app = !choice.app) }
                                )
                                val folderSummary = if (p.folders.isEmpty()) {
                                    "未发现外部 OBB / Android/data / media 数据"
                                } else {
                                    p.folders.joinToString(" · ") {
                                        "Android/${File(it.path).parentFile?.name} (${mb(it.size)})"
                                    }
                                }
                                ImportSelectRow(
                                    icon = Icons.Rounded.FolderCopy,
                                    iconTint = Color(0xFF5AC8FA),
                                    title = "外部应用数据（OBB / Android/data）",
                                    subtitle = folderSummary,
                                    checked = choice.data,
                                    enabled = p.folders.isNotEmpty(),
                                    showDivider = p.canAdbBackup || p.canRootPrivateData,
                                    onClick = { choice = choice.copy(data = !choice.data) }
                                )
                                if (p.canAdbBackup) {
                                    ImportSelectRow(
                                        icon = Icons.Rounded.Shield,
                                        iconTint = Color(0xFFFFB340),
                                        title = "应用配置与存档（ADB 备份）",
                                        subtitle = "该应用支持 ADB 备份，传输时需在手机上点一次确认",
                                        checked = includeAdbBackup,
                                        enabled = true,
                                        showDivider = p.canRootPrivateData,
                                        onClick = { includeAdbBackup = !includeAdbBackup }
                                    )
                                }
                                if (p.canRootPrivateData) {
                                    ImportSelectRow(
                                        icon = Icons.Rounded.Shield,
                                        iconTint = Color(0xFFBF5AF2),
                                        title = "应用私有数据（Root /data/data）",
                                        subtitle = "双端已检测到 Root，可完整迁移登录态与私有存档",
                                        checked = includeRootData,
                                        enabled = true,
                                        showDivider = false,
                                        onClick = { includeRootData = !includeRootData }
                                    )
                                }
                            }
                        }

                        if (!ready.connected) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x26FF9F0A))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = Color(0xFFFFB340),
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "需要内置 Shizuku 权限",
                                        color = Color(0xF5FFFFFF),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "用于静默安装分包及写入 Quest 数据目录",
                                        color = Color(0xB3FFFFFF),
                                        fontSize = 12.sp
                                    )
                                }
                                VisionGlassActionButton("立即启动", style = VisionButtonStyle.Primary) {
                                    scope.launch {
                                        runCatching { container.shizuku.startManagerService() }
                                            .onFailure { status = it.message.orEmpty() }
                                    }
                                }
                            }
                        }

                        if (p.warnings.isNotEmpty() || need > p.free) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x26FF9F0A))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                p.warnings.forEach { w ->
                                    Text(
                                        text = "• $w",
                                        color = Color(0xFFFFD08A),
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp
                                    )
                                }
                                if (need > p.free) {
                                    Text(
                                        text = "• Quest 可用空间不足，还需 ${mb(need - p.free)}（当前剩余 ${mb(p.free)}）",
                                        color = Color(0xFFFF4245),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        if (pkg != null && !includeRootData) {
                            Text(
                                text = "提示：应用账号、登录状态等隐私信息受系统限制无法导入。",
                                color = Color(0x99FFFFFF),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            QuestSeparator()
            Spacer(Modifier.height(8.dp))

            if (task != null || done) {
                QuestPromptAction(
                    label = if (done) "完成" else "取消传输",
                    color = if (done) Color(0xF5FFFFFF) else Color(0xFFFF4245),
                    emphasized = true,
                    defaultAction = done,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { if (task != null) task?.cancel() else close() }
                )
            } else {
                val p = plan
                val dataSize = p?.folders?.sumOf { it.size } ?: 0L
                val total = p?.let { choice.bytes(it.apkSize, dataSize) } ?: 0L
                val hasAnyTask = total > 0 || (pkg != null && (includeAdbBackup || includeRootData))
                val need = p?.let { requiredBytes(if (choice.app) it.apkSize else 0, if (choice.data) dataSize else 0) } ?: 0L
                val canStart = p != null && ready.connected && connected && need <= p.free && hasAnyTask
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QuestPromptAction(
                        label = "取消",
                        color = Color(0xCCFFFFFF),
                        emphasized = false,
                        defaultAction = false,
                        modifier = Modifier.weight(1f),
                        onClick = close
                    )
                    QuestPromptAction(
                        label = if (total > 0) "发送到 Quest · ${mb(total)}" else "发送到 Quest",
                        color = if (canStart) Color(0xF5FFFFFF) else Color(0x55FFFFFF),
                        emphasized = true,
                        defaultAction = true,
                        enabled = canStart,
                        modifier = Modifier.weight(1.4f),
                        onClick = {
                            val targetPlan = p ?: return@QuestPromptAction
                            val selected = choice
                            val doAdbBackup = pkg != null && includeAdbBackup && targetPlan.canAdbBackup
                            val doRootData = pkg != null && includeRootData && targetPlan.canRootPrivateData
                            installed = false
                            fraction = 0f
                            progress = if (total > 0) "0 B / ${mb(total)}" else "准备中…"
                            status = "准备传输…"
                            task = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                                try {
                                    protectedTransfer(ctx) {
                                        val space = StatFs(ctx.cacheDir.path)
                                        check(space.availableBytes >= need) { "Quest 存储空间不足" }
                                        var bytes = 0L
                                        var sample = 0L
                                        var time = android.os.SystemClock.elapsedRealtime()
                                        fun tick(n: Long) {
                                            bytes += n
                                            val now = android.os.SystemClock.elapsedRealtime()
                                            if (total > 0 && (now - time >= 250 || bytes >= total || (selected.app && bytes == targetPlan.apkSize))) {
                                                space.restat(ctx.cacheDir.path)
                                                check(space.availableBytes >= 200 * MB) { "可用空间低于 200 MB" }
                                                fraction = (bytes.toFloat() / maxOf(1L, total)).coerceIn(0f, 1f)
                                                progress = "已接收 ${mb(bytes)} / ${mb(total)} · ${mb((bytes - sample) * 1000 / maxOf(1L, now - time))}/s"
                                                time = now
                                                sample = bytes
                                            }
                                        }
                                        if (selected.app) {
                                            installApp(ctx, container, targetPlan, pkg, { status = it }, ::tick)
                                            installed = true
                                        }
                                        if (selected.data) {
                                            for (folder in targetPlan.folders) {
                                                status = (if (installed) "应用已安装 · " else "") + "正在写入 Android/${File(folder.path).parentFile?.name}"
                                                deploy(folder, container, ::tick)
                                            }
                                        }
                                        if (doAdbBackup && pkg != null) {
                                            transferAdbBackup(ctx, container, pkg) { status = it }
                                        }
                                        if (doRootData && pkg != null) {
                                            transferRootPrivateData(container, pkg) { status = it }
                                        }
                                    }
                                    progress = if (total > 0) "已接收 ${mb(total)}" else "完成"
                                    status = when {
                                        installed && (selected.data || doAdbBackup || doRootData) -> "应用已安装，数据已导入"
                                        installed -> "应用已安装"
                                        else -> "数据已导入"
                                    }
                                    done = true
                                } catch (e: Exception) {
                                    val reason = if (e is CancellationException) "已取消" else e.message ?: "传输失败"
                                    if (installed && (selected.data || doAdbBackup || doRootData)) {
                                        choice = ImportChoice(app = false, data = selected.data)
                                        status = "应用已安装，数据未全部导入 · $reason"
                                    } else status = reason
                                    progress = ""
                                } finally {
                                    task = null
                                }
                            }
                            task?.start()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportSelectRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconTint.copy(alpha = if (enabled) 0.20f else 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint.copy(alpha = if (enabled) 1f else 0.40f),
                    modifier = Modifier.size(19.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    color = Color(0xF5FFFFFF).copy(alpha = if (enabled) 1f else 0.40f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = Color(0xB3FFFFFF).copy(alpha = if (enabled) 1f else 0.40f),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )
            }
            QuestCheckbox(
                checked = checked && enabled,
                onCheckedChange = { onClick() },
                enabled = enabled
            )
        }
        if (showDivider) {
            QuestSeparator(modifier = Modifier.padding(start = 62.dp))
        }
    }
}
