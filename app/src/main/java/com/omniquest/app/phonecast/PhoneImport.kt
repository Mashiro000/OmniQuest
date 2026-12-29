package com.omniquest.app.phonecast

import android.content.Context
import android.content.pm.PackageManager
import android.os.StatFs
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import com.omniquest.app.OmniContainer
import com.omniquest.app.ui.*
import kotlinx.coroutines.*
import androidx.compose.material3.LinearProgressIndicator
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
private data class Plan(val apks: List<Payload>, val folders: List<Payload>, val warnings: List<String>, val free: Long) {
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
    return Plan(if (complete) apks else emptyList(), folders, warnings, free)
}

private suspend fun deploy(folder: Payload, container: OmniContainer, progress: (Long)->Unit) {
    val phone = container.phoneCast
    val sh = container.shizuku
    val dest = folder.path
    val staging = "${File(dest).parent}/.omni-${UUID.randomUUID()}"
    val q = quote(staging)
    val target = quote(dest)
    var received = 0L
    val tick: (Long)->Unit = {
        received += it
        check(received <= folder.size) { "手机数据已变化，请重新导入" }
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
        sh.runShell("mkdir $q").getOrThrow()
        val streamed = phone.files.tar(dest) { input ->
            sh.streamProcess("toybox tar -xomf - -C $q") { _, output ->
                val buffered = output.buffered(262144)
                relayTar(input,buffered,tick)
                buffered.flush()
            }
        }
        if (!streamed) fallback(dest,staging)
        check(received==folder.size) { "手机数据已变化，请重新导入" }
        currentCoroutineContext().ensureActive()
        // Rename within the same volume so merging needs no second copy of the payload.
        val merge = """
            set -e
            merge() {
                [ ! -L "${'$'}2" ] || exit 1
                if [ -d "${'$'}1" ] && [ -d "${'$'}2" ]; then
                    for child in "${'$'}1"/* "${'$'}1"/.[!.]* "${'$'}1"/..?*; do
                        [ -e "${'$'}child" ] || continue
                        merge "${'$'}child" "${'$'}2/${'$'}{child##*/}"
                    done
                else
                    [ ! -d "${'$'}2" ] || exit 1
                    mv -f "${'$'}1" "${'$'}2"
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
internal fun ImportPanel(container: OmniContainer, pkg: String?, apk: String?, close: ()->Unit) {
    val ctx = LocalContext.current
    val device = remember { container.phoneCast.adbClient.transportIdentity }
    val runtime by container.phoneCast.runtime.collectAsState()
    val connected = runtime.connected && device === container.phoneCast.adbClient.transportIdentity
    val scope = rememberCoroutineScope()
    val ready by container.shizuku.status.collectAsState()

    var plan by remember { mutableStateOf<Plan?>(null) }
    var choice by remember { mutableStateOf(ImportChoice(data = pkg != null)) }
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
            status=""
        } catch (e: Exception) { status=e.message ?: "检查失败" }
    }
    Column(Modifier.fillMaxSize().background(Color(0xE525252B),RoundedCornerShape(30.dp))
        .verticalScroll(rememberScrollState()).padding(28.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("导入到 Quest",color=Color.White,fontSize=24.sp)
        Text(pkg ?: File(apk.orEmpty()).name,color=Color.LightGray)
        if (status.isNotEmpty()) Text(status,color=Color.White)
        if (progress.isNotEmpty()) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text(progress, color=Color.LightGray)
        }
        if (task != null || done) {
            VisionGlassActionButton(if (done) "完成" else "取消传输") { task?.cancel() ?: close() }
            return@Column
        }
        plan?.let { p ->
            val dataSize = p.folders.sumOf { it.size }
            val total = choice.bytes(p.apkSize, dataSize)
            val need = requiredBytes(if (choice.app) p.apkSize else 0, if (choice.data) dataSize else 0)
            if (pkg != null) {
                VisionGlassActionButton((if (choice.app) "✓ " else "○ ") + "应用 · " +
                    if (p.apks.isEmpty()) "未找到完整安装包" else mb(p.apkSize), enabled=p.apks.isNotEmpty()) {
                    choice = choice.copy(app = !choice.app)
                }
                VisionGlassActionButton((if (choice.data) "✓ " else "○ ") + "数据 · " +
                    if (p.folders.isEmpty()) "未发现可读取的数据" else mb(dataSize), enabled=p.folders.isNotEmpty()) {
                    choice = choice.copy(data = !choice.data)
                }
                if (choice.data) Text("合并覆盖 " + p.folders.joinToString("、") { "Android/" + File(it.path).parentFile?.name } +
                    " 下的同名文件。", color=Color(0xFFFFB663))
                Text("不含缓存和应用私有目录中的登录信息、存档等。", color=Color.LightGray)
            }
            if (!ready.connected) {
                VisionGlassActionButton("启动内置 Shizuku") {
                    scope.launch {
                        runCatching { container.shizuku.startManagerService() }
                            .onFailure { status=it.message.orEmpty() }
                    }
                }
            }
            p.warnings.forEach { Text(it,color=Color(0xFFFFB663)) }
            if (need > p.free) Text("空间不足，还需 ${mb(need-p.free)}",color=Color(0xFFFF6961))
            VisionGlassActionButton("发送到 Quest · ${mb(total)}",style=VisionButtonStyle.Primary,
                enabled=ready.connected && connected && need<=p.free && total>0) {
                val selected = choice
                installed = false
                fraction = 0f
                progress = "0 B / ${mb(total)}"
                status = "准备传输…"
                task=scope.launch(Dispatchers.IO, start=CoroutineStart.LAZY) {
                    try {
                        protectedTransfer(ctx) {
                            val space=StatFs(ctx.cacheDir.path)
                            check(space.availableBytes>=need) { "Quest 存储空间不足" }
                            var bytes=0L
                            var sample=0L
                            var time=android.os.SystemClock.elapsedRealtime()
                            fun tick(n: Long) {
                                bytes+=n
                                val now=android.os.SystemClock.elapsedRealtime()
                                if(now-time>=250 || bytes==total || (selected.app && bytes==p.apkSize)) {
                                    space.restat(ctx.cacheDir.path)
                                    check(space.availableBytes>=200*MB) { "可用空间低于 200 MB" }
                                    fraction=(bytes.toFloat()/total).coerceIn(0f,1f)
                                    progress="已接收 ${mb(bytes)} / ${mb(total)} · ${mb((bytes-sample)*1000/maxOf(1L,now-time))}/s"
                                    time=now
                                    sample=bytes
                                }
                            }
                            selected.execute(install = {
                                installApp(ctx,container,p,pkg,{ status=it },::tick)
                                installed=true
                            }, copyData = {
                                for (folder in p.folders) {
                                    status=(if (installed) "应用已安装 · " else "") + "正在写入 ${folder.path}"
                                    deploy(folder,container,::tick)
                                }
                            })
                        }
                        progress="已接收 ${mb(total)}"
                        status=when {
                            installed && selected.data -> "应用已安装，数据已导入"
                            installed -> "应用已安装"
                            else -> "数据已导入"
                        }
                        done=true
                    } catch (e: Exception) {
                        val reason = if (e is CancellationException) "已取消" else e.message ?: "传输失败"
                        if (installed && selected.data) {
                            choice = ImportChoice(app=false)
                            status="应用已安装，数据未全部导入 · $reason"
                        } else status=reason
                        progress=""
                    } finally { task=null }
                }
                task?.start()
            }
        }
        VisionGlassActionButton("关闭") { close() }
    }
}
