package com.omniquest.app.omnifiles

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.shizuku.ShizukuStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * OmniFiles（文件管理）控制器：
 * - 负责目录导航、历史栈（后退/前进）、排序、搜索、标签、收藏、回收站、压缩/解压与批量文件操作。
 */
internal data class OmniPageSnapshot(
    val location: OmniFileLocation = OmniFileLocation.OnMyQuest,
    val entries: List<OmniFileEntry> = emptyList(),
    val direction: Int = 1
)

internal class OmniFilesController(
    private val context: Context,
    private val shizuku: ShizukuController
) {
    private val phone = com.omniquest.app.OmniContainer.get(context).phoneCast
    private val remote get() = phone.files
    data class Confirmation(val title: String, val message: String, val action: ()->Unit)
    val confirmation = MutableStateFlow<Confirmation?>(null)

    @Synchronized
    fun deviceChanged(id: String?) {
        fun stale(loc: OmniFileLocation) = loc is OmniFileLocation.PhoneDevice && loc.deviceId != id
        backStack.removeAll(::stale)
        forwardStack.removeAll(::stale)
        syncNavFlags()
        if (_clipboard.value?.validFor(id)==false) clearClipboard()
        confirmation.value=null
        if (stale(_location.value)) {
            navigateTo(OmniFileLocation.OnMyQuest,false)
            showToast("手机已断开，已返回我的 Quest")
        }
    }

    private fun checked(path: String): String {
        val rt=phone.runtime.value
        check(path.onPhone() && rt.connected && rt.activeDevice?.id==path.phoneId()) { "原手机已断开" }
        return path.remotePath()
    }

    private suspend fun phoneEntries(path: String,cfg: OmniFilesConfig): List<OmniFileEntry> =
        remote.list(checked(path)).filter { cfg.showHidden || !it.name.startsWith(".") }.map {
            val ext = if (it.isDirectory) "" else File(it.name).extension.lowercase()
            OmniFileEntry("$path/${it.name}",it.name,it.isDirectory,it.sizeBytes,it.modifiedText.toLongOrNull() ?: 0,
                it.childCount,ext,resolveKindLabel(it.isDirectory,ext))
        }

    private fun confirmPhone(paths: List<String>, rename: Boolean, action: ()->Unit) {
        if (paths.any { !it.onPhone() || it.remotePath()=="/sdcard" }) return
        val critical = paths.filter { it.criticalPhoneFolder() }
        val verb = if (rename) "重命名" else "永久删除"
        confirmation.value = Confirmation(if(rename) "重命名手机目录" else "从手机永久删除，无法恢复",
            paths.joinToString("、") { File(it).name }) {
            if (critical.isEmpty()) action()
            else confirmation.value = Confirmation("再次确认$verb",
                critical.joinToString("、") { File(it).name } + " 是系统关键目录，可能造成应用异常或数据丢失。") { action() }
        }
    }

    private suspend fun transferPhoneNode(src: String, dst: String, move: Boolean, delta: (Long) -> Unit) {
        val originals = if (move) mutableListOf<Pair<String,PathStat>>() else null
        if (move && src.onPhone() && dst.onPhone() && !pathExists(dst)) {
            val bytes = remote.measure(checked(src),false) ?: statPath(src).sizeBytes
            remote.mutate("move",checked(src),checked(dst))
            delta(bytes)
            return
        }
        copyPhoneNode(src,dst,originals,delta)
        // A cut must never delete files that appeared or changed while copying the tree.
        originals?.forEach { (path,before) ->
            currentCoroutineContext().ensureActive()
            check(!path.criticalPhoneFolder())
            if (before.isDirectory) {
                when {
                    path.onPhone() -> remote.shell("rmdir ${shQuote(checked(path))}")
                    isRestrictedPath(path) -> shizuku.runShell("rmdir ${shQuote(path)}").getOrThrow()
                    else -> check(File(path).delete()) { "目录已变化，已保留源目录" }
                }
            } else {
                check(before == statPath(path)) { "源文件已变化，已保留原件" }
                when {
                    path.onPhone() -> remote.shell("rm -f ${shQuote(checked(path))}")
                    isRestrictedPath(path) -> shizuku.runShell("rm -f ${shQuote(path)}").getOrThrow()
                    else -> check(File(path).delete()) { "已复制，但未能移除源文件" }
                }
            }
        }
    }

    private suspend fun copyPhoneNode(
        src: String, dst: String, originals: MutableList<Pair<String,PathStat>>?, delta: (Long) -> Unit
    ) {
        currentCoroutineContext().ensureActive()
        val source=statPath(src)
        val target=statPath(dst)
        check(source.exists && (!target.exists || source.isDirectory==target.isDirectory)) { "文件类型冲突，请保留两者" }
        if (originals==null && src.onPhone() && dst.onPhone() && !target.exists) {
            remote.mutate("copy",checked(src),checked(dst))
            delta(if(source.isDirectory) remote.measure(checked(dst),false) ?: 0L else source.sizeBytes)
            return
        }
        if (source.isDirectory) {
            if (!target.exists) check(makeDir(dst)) { "无法创建目标文件夹" }
            val cfg=_config.value.copy(showHidden=true)
            val children = when {
                src.onPhone() -> phoneEntries(src,cfg)
                isRestrictedPath(src) -> checkNotNull(listDirectoryViaShizuku(src,cfg))
                else -> checkNotNull(File(src).listFiles()).map { fileToEntry(it,cfg) }
            }
            for (child in children) {
                require(child.name!=".." && child.name!="." && '/' !in child.name)
                copyPhoneNode(child.path,"$dst/${child.name}",originals,delta)
            }
        } else if (src.onPhone() && dst.onPhone()) {
            val tmp = "$dst.${java.util.UUID.randomUUID()}.part"
            remote.mutate("copy",checked(src),checked(tmp))
            try {
                remote.shell("mv -f ${shQuote(checked(tmp))} ${shQuote(checked(dst))}")
                delta(source.sizeBytes)
            } finally { withContext(kotlinx.coroutines.NonCancellable) { remote.mutate("delete",checked(tmp)) } }
        } else if (src.onPhone()) {
            if (isRestrictedPath(dst)) {
                val tmp=shQuote("$dst.${java.util.UUID.randomUUID()}.part")
                try {
                    shizuku.streamProcess("cat > $tmp") { _,out -> remote.receive(checked(src),out,source.sizeBytes,delta) }
                    shizuku.runShell("mv -f $tmp ${shQuote(dst)}").getOrThrow()
                } finally { withContext(kotlinx.coroutines.NonCancellable) { shizuku.runShell("rm -f $tmp") } }
            } else remote.pull(checked(src),File(dst),source.sizeBytes,delta)
        } else if (isRestrictedPath(src)) {
            shizuku.streamProcess("cat ${shQuote(src)}") { input,_ -> remote.send(input,source.sizeBytes,checked(dst),delta) }
        } else remote.push(File(src),checked(dst),delta)
        currentCoroutineContext().ensureActive()
        originals?.add(src to source)
    }

    private val prefs = context.getSharedPreferences("omniquest_omnifiles", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _,e -> showToast(e.message ?: "操作失败") })

    val shizukuStatus: StateFlow<ShizukuStatus> = shizuku.status

    @Volatile
    private var installedAppLabelsCache: Map<String, String>? = null

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<OmniFilesConfig> = _config.asStateFlow()

    private val _location = MutableStateFlow<OmniFileLocation>(OmniFileLocation.OnMyQuest)
    val location: StateFlow<OmniFileLocation> = _location.asStateFlow()

    private val _entries = MutableStateFlow<List<OmniFileEntry>>(emptyList())
    val entries: StateFlow<List<OmniFileEntry>> = _entries.asStateFlow()

    /** 原子页面快照：目录内容加载完毕后与 location 同步提交，确保页面缩放模糊过渡 100% 稳定触发 */
    private val _pageSnapshot = MutableStateFlow(OmniPageSnapshot())
    val pageSnapshot: StateFlow<OmniPageSnapshot> = _pageSnapshot.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _clipboard = MutableStateFlow<OmniFileClipboard?>(null)
    val clipboard: StateFlow<OmniFileClipboard?> = _clipboard.asStateFlow()

    private val _externalStorages = MutableStateFlow<List<OmniFileLocation.External>>(emptyList())
    val externalStorages: StateFlow<List<OmniFileLocation.External>> = _externalStorages.asStateFlow()

    private val _storageSummary = MutableStateFlow(OmniStorageSummary())
    val storageSummary: StateFlow<OmniStorageSummary> = _storageSummary.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _transferProgress = MutableStateFlow<OmniTransferProgress?>(null)
    val transferProgress: StateFlow<OmniTransferProgress?> = _transferProgress.asStateFlow()

    private val _activeConflict = MutableStateFlow<OmniFileConflictRequest?>(null)
    val activeConflict: StateFlow<OmniFileConflictRequest?> = _activeConflict.asStateFlow()

    private data class MovedItem(val source: String, val destination: String, val identity: String)
    private val lastMove = MutableStateFlow<List<MovedItem>>(emptyList())
    private val _undoMoveCount = MutableStateFlow(0)
    val undoMoveCount: StateFlow<Int> = _undoMoveCount.asStateFlow()

    private fun rememberMove(items: List<MovedItem>) {
        lastMove.value = items.toList()
        _undoMoveCount.value = items.size
    }

    private var loadGeneration = 0L
    private val transferIdGen = AtomicLong(0L)
    @Volatile
    private var activeTransferJob: Job? = null
    @Volatile
    private var conflictDeferred: CompletableDeferred<OmniConflictDecision>? = null

    private val backStack = ArrayDeque<OmniFileLocation>()
    private val forwardStack = ArrayDeque<OmniFileLocation>()

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    private val _canGoForward = MutableStateFlow(false)
    val canGoForward: StateFlow<Boolean> = _canGoForward.asStateFlow()

    /** +1 表示前进/进入子目录，-1 表示后退返回上级目录，用于驱动 visionOS 微幅缩放+模糊切换动画 */
    private val _navDirection = MutableStateFlow(1)
    val navDirection: StateFlow<Int> = _navDirection.asStateFlow()

    val rootStoragePath: String = Environment.getExternalStorageDirectory().absolutePath
    val downloadsPath: String = File(rootStoragePath, "Download").absolutePath
    val androidDataPath: String = File(rootStoragePath, "Android/data").absolutePath
    val obbPath: String = File(rootStoragePath, "Android/obb").absolutePath
    val trashDir: File get() = File(rootStoragePath, ".OmniFilesTrash")

    init {
        refreshExternalAndStorage()
        loadCurrentLocation()
        scope.launch {
            var prevConnected = shizuku.status.value.connected
            shizuku.status.collect { st ->
                if (!prevConnected && st.connected && isCurrentLocationRestricted()) {
                    loadCurrentLocation()
                }
                prevConnected = st.connected
            }
        }
    }

    fun isRestrictedPath(path: String): Boolean {
        val norm = path.trimEnd('/')
        return norm == androidDataPath ||
            norm.startsWith("$androidDataPath/") ||
            norm == obbPath ||
            norm.startsWith("$obbPath/") ||
            norm == "/sdcard/Android/data" ||
            norm.startsWith("/sdcard/Android/data/") ||
            norm == "/sdcard/Android/obb" ||
            norm.startsWith("/sdcard/Android/obb/")
    }

    fun isCurrentLocationRestricted(): Boolean {
        val cur = currentDirectoryPath() ?: return false
        return isRestrictedPath(cur)
    }

    private fun useShizukuFor(vararg paths: String): Boolean =
        shizuku.status.value.connected && paths.any { isRestrictedPath(it) }

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun resolveConflict(action: OmniConflictAction, applyToAll: Boolean) {
        val deferred = conflictDeferred
        conflictDeferred = null
        _activeConflict.value = null
        deferred?.complete(OmniConflictDecision(action = action, applyToAll = applyToAll))
    }

    @Synchronized
    fun cancelTransfer() {
        val deferred = conflictDeferred
        conflictDeferred = null
        _activeConflict.value = null
        deferred?.complete(OmniConflictDecision(action = OmniConflictAction.CANCEL, applyToAll = false))
        activeTransferJob?.cancel()
        showToast("已取消传输")
    }

    private suspend fun awaitConflictDecision(request: OmniFileConflictRequest): OmniConflictDecision {
        val deferred = CompletableDeferred<OmniConflictDecision>()
        conflictDeferred = deferred
        _activeConflict.value = request
        return try {
            deferred.await()
        } finally {
            if (conflictDeferred === deferred) conflictDeferred = null
            if (_activeConflict.value == request) _activeConflict.value = null
        }
    }

    fun hasAllFilesAccess(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else true

    fun updateConfig(transform: (OmniFilesConfig) -> OmniFilesConfig) {
        val next = transform(_config.value)
        _config.value = next
        saveConfig(next)
        val sorted = sortEntries(_entries.value, next)
        _entries.value = sorted
        _pageSnapshot.value = _pageSnapshot.value.copy(entries = sorted)
    }

    fun setShowHidden(show: Boolean) {
        updateConfig { it.copy(showHidden = show) }
        loadCurrentLocation()
    }

    fun currentDirectoryPath(): String? = when (val loc = _location.value) {
        is OmniFileLocation.OnMyQuest -> rootStoragePath
        is OmniFileLocation.Downloads -> downloadsPath
        is OmniFileLocation.AndroidData -> androidDataPath
        is OmniFileLocation.Obb -> obbPath
        is OmniFileLocation.PhoneDevice -> loc.path
        is OmniFileLocation.External -> loc.path
        is OmniFileLocation.Trash -> trashDir.absolutePath
        is OmniFileLocation.Folder -> loc.path
        OmniFileLocation.Recents, OmniFileLocation.Screenshots, is OmniFileLocation.TagFilter -> null
    }

    @Synchronized
    fun navigateTo(target: OmniFileLocation, recordHistory: Boolean = true) {
        if (target is OmniFileLocation.Folder && target.path.onPhone()) return openFolder(target.path)
        val current = _location.value
        if (current.id == target.id) {
            loadCurrentLocation()
            return
        }
        if (recordHistory) {
            backStack.addLast(current)
            if (backStack.size > 40) backStack.removeFirst()
            forwardStack.clear()
            syncNavFlags()
        }
        _navDirection.value = 1
        _location.value = target
        loadCurrentLocation()
    }

    fun openFolder(path: String, label: String? = null) {
        if (path.onPhone()) {
            val device=phone.runtime.value.activeDevice
            if (device?.id!=path.phoneId()) return showToast("原手机已断开")
            return navigateTo(OmniFileLocation.PhoneDevice(device.id,device.model,path.remotePath()))
        }
        val file = File(path)
        val loc = when (file.absolutePath) {
            rootStoragePath -> OmniFileLocation.OnMyQuest
            downloadsPath -> OmniFileLocation.Downloads
            androidDataPath -> OmniFileLocation.AndroidData
            obbPath -> OmniFileLocation.Obb
            trashDir.absolutePath -> OmniFileLocation.Trash
            else -> OmniFileLocation.Folder(file.absolutePath, label ?: file.name.ifBlank { file.absolutePath })
        }
        navigateTo(loc, recordHistory = true)
    }

    @Synchronized
    fun goBack() {
        val prev = backStack.removeLastOrNull() ?: return
        forwardStack.addLast(_location.value)
        syncNavFlags()
        _navDirection.value = -1
        _location.value = prev
        loadCurrentLocation()
    }

    @Synchronized
    fun goForward() {
        val next = forwardStack.removeLastOrNull() ?: return
        backStack.addLast(_location.value)
        syncNavFlags()
        _navDirection.value = 1
        _location.value = next
        loadCurrentLocation()
    }

    fun breadcrumbParents(): List<Pair<String, String>> {
        val path = currentDirectoryPath() ?: return emptyList()
        val result = mutableListOf<Pair<String, String>>()
        val mobile=_location.value as? OmniFileLocation.PhoneDevice
        val rootStoragePath=mobile?.copy(remotePath="/sdcard")?.path ?: this.rootStoragePath
        var cur = File(path).parentFile
        while (cur != null && cur.absolutePath.startsWith(rootStoragePath)) {
            val label = if (cur.absolutePath == rootStoragePath) (mobile?.deviceName ?: "我的 Quest") else cur.name
            result += cur.absolutePath to label
            if (cur.absolutePath == rootStoragePath) break
            cur = cur.parentFile
        }
        return result
    }

    fun refreshExternalAndStorage() {
        scope.launch {
            val stat = runCatching { StatFs(rootStoragePath) }.getOrNull()
            if (stat != null) {
                val total = stat.totalBytes
                val avail = stat.availableBytes
                _storageSummary.value = OmniStorageSummary(total, avail, (total - avail).coerceAtLeast(0L))
            }
            val storageRoot = File("/storage")
            val externals = storageRoot.listFiles()?.mapNotNull { dir ->
                val name = dir.name
                if (!dir.isDirectory || name == "emulated" || name == "self" || !dir.canRead()) null
                else OmniFileLocation.External(dir.absolutePath, "外部存储 ($name)")
            }.orEmpty()
            _externalStorages.value = externals
        }
    }

    @Synchronized
    fun loadCurrentLocation() {
        val loc = _location.value
        val cfg = _config.value
        val direction = _navDirection.value
        val generation = ++loadGeneration
        _loading.value = true
        scope.launch {
            val list = runCatching {
                when (loc) {
                    OmniFileLocation.OnMyQuest -> listDirectory(File(rootStoragePath), cfg)
                    OmniFileLocation.Downloads -> listDirectory(File(downloadsPath), cfg)
                    OmniFileLocation.AndroidData -> listDirectory(File(androidDataPath), cfg)
                    OmniFileLocation.Obb -> listDirectory(File(obbPath), cfg)
                    is OmniFileLocation.PhoneDevice -> phoneEntries(loc.path,cfg)
                    is OmniFileLocation.External -> listDirectory(File(loc.path), cfg)
                    is OmniFileLocation.Folder -> listDirectory(File(loc.path), cfg)
                    OmniFileLocation.Trash -> listTrash(cfg)
                    OmniFileLocation.Recents -> scanRecentFiles(cfg)
                    OmniFileLocation.Screenshots -> scanMediaCaptures(cfg)
                    is OmniFileLocation.TagFilter -> listByTag(loc.tag, cfg)
                }
            }.onFailure { if (loc is OmniFileLocation.PhoneDevice) showToast(it.message ?: "无法打开手机目录") }.getOrDefault(emptyList())
            val sorted = sortEntries(list, cfg)
            synchronized(this@OmniFilesController) {
                if (generation != loadGeneration || loc.id != _location.value.id) return@synchronized
                _entries.value = sorted
                _pageSnapshot.value = OmniPageSnapshot(location = loc, entries = sorted, direction = direction)
                _loading.value = false
            }
        }
    }

    suspend fun listDirectoryEntries(path: String): List<OmniFileEntry> = withContext(Dispatchers.IO) {
        val cfg = _config.value
        sortEntries(listDirectory(File(path), cfg), cfg)
    }

    private suspend fun listDirectory(dir: File, cfg: OmniFilesConfig): List<OmniFileEntry> {
        if (dir.path.onPhone()) return phoneEntries(dir.path,cfg)
        if (useShizukuFor(dir.absolutePath)) {
            val privileged = listDirectoryViaShizuku(dir.absolutePath, cfg)
            if (privileged != null) return privileged
        }
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val files = dir.listFiles() ?: return emptyList()
        return files.mapNotNull { f ->
            if (!cfg.showHidden && f.name.startsWith(".")) return@mapNotNull null
            if (f.absolutePath == trashDir.absolutePath) return@mapNotNull null
            fileToEntry(f, cfg)
        }
    }

    private suspend fun listDirectoryViaShizuku(dirPath: String, cfg: OmniFilesConfig): List<OmniFileEntry>? {
        val qDir = shQuote(dirPath)
        val cmd = """
            d=$qDir
            [ -d "${'$'}d" ] || exit 0
            for f in "${'$'}d"/* "${'$'}d"/.*; do
              b="${'$'}{f##*/}"
              [ "${'$'}b" = "*" ] || [ "${'$'}b" = ".*" ] || [ "${'$'}b" = "." ] || [ "${'$'}b" = ".." ] && continue
              [ -e "${'$'}f" ] || [ -L "${'$'}f" ] || continue
              if [ -d "${'$'}f" ]; then
                t="D"
                s="0"
                c=${'$'}(ls -A "${'$'}f" 2>/dev/null | wc -l)
              else
                t="F"
                s=${'$'}(stat -c %s "${'$'}f" 2>/dev/null || echo 0)
                c="0"
              fi
              m=${'$'}(stat -c %Y "${'$'}f" 2>/dev/null || echo 0)
              printf '%s\t%s\t%s\t%s\t%s\n' "${'$'}t" "${'$'}s" "${'$'}m" "${'$'}c" "${'$'}b"
            done
        """.trimIndent()
        val output = shizuku.runShell(cmd).getOrNull() ?: return null
        val normParent = dirPath.trimEnd('/')
        val results = ArrayList<OmniFileEntry>()
        for (line in output.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('\t', limit = 5)
            if (parts.size < 5) continue
            val isDir = parts[0] == "D"
            val sizeBytes = parts[1].trim().toLongOrNull() ?: 0L
            val modSec = parts[2].trim().toLongOrNull() ?: 0L
            val childCount = parts[3].trim().toIntOrNull() ?: 0
            val name = parts[4]
            if (name.isEmpty()) continue
            if (!cfg.showHidden && name.startsWith(".")) continue
            val fullPath = "$normParent/$name"
            if (fullPath == trashDir.absolutePath) continue
            val ext = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
            val tags = cfg.fileTags[fullPath]
                ?.mapNotNull { tagName -> OmniFileTag.entries.firstOrNull { it.name == tagName } }
                ?.toSet()
                .orEmpty()
            val (pkgName, appLabel, isOrphan) = resolveAppFolderMeta(normParent, name, isDir)
            results += OmniFileEntry(
                path = fullPath,
                name = name,
                isDirectory = isDir,
                sizeBytes = if (isDir) 0L else sizeBytes,
                lastModifiedMs = modSec * 1000L,
                childCount = childCount,
                extension = ext,
                kindLabel = resolveKindLabel(isDir, ext),
                tags = tags,
                appPackageName = pkgName,
                appDisplayName = appLabel,
                isOrphanAppFolder = isOrphan
            )
        }
        return results
    }

    private fun getInstalledAppLabels(): Map<String, String> {
        installedAppLabelsCache?.let { return it }
        val pm = context.packageManager
        val map = HashMap<String, String>()
        runCatching {
            pm.getInstalledApplications(0).forEach { info ->
                val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: info.packageName
                map[info.packageName] = label
            }
        }
        installedAppLabelsCache = map
        return map
    }

    private fun resolveAppFolderMeta(
        parentPath: String,
        name: String,
        isDir: Boolean
    ): Triple<String?, String?, Boolean> {
        if (!isDir) return Triple(null, null, false)
        val normParent = parentPath.trimEnd('/')
        val isAppRoot = normParent == androidDataPath ||
            normParent == obbPath ||
            normParent == "/sdcard/Android/data" ||
            normParent == "/sdcard/Android/obb"
        if (!isAppRoot) return Triple(null, null, false)
        val labels = getInstalledAppLabels()
        val label = labels[name]
        if (label != null) {
            return Triple(name, label, false)
        }
        val looksLikePackage = name.contains('.') && !name.startsWith('.')
        return Triple(null, null, looksLikePackage)
    }

    private fun listTrash(cfg: OmniFilesConfig): List<OmniFileEntry> {
        if (!trashDir.exists() || !trashDir.isDirectory) return emptyList()
        return trashDir.listFiles().orEmpty().map { f ->
            fileToEntry(f, cfg, originalPath = cfg.trashOriginPaths[f.absolutePath])
        }
    }

    private fun scanRecentFiles(cfg: OmniFilesConfig): List<OmniFileEntry> {
        val roots = listOf(
            File(rootStoragePath, "Download"),
            File(rootStoragePath, "Documents"),
            File(rootStoragePath, "Pictures"),
            File(rootStoragePath, "Movies"),
            File(rootStoragePath, "Oculus/Screenshots"),
            File(rootStoragePath, "Oculus/VideoShots")
        )
        val collected = ArrayList<File>()
        for (root in roots) {
            if (!root.exists() || !root.isDirectory) continue
            collectFilesLimited(root, depth = 0, maxDepth = 3, out = collected, maxCount = 240, showHidden = cfg.showHidden)
        }
        return collected
            .sortedByDescending { it.lastModified() }
            .take(80)
            .map { fileToEntry(it, cfg) }
    }

    private fun scanMediaCaptures(cfg: OmniFilesConfig): List<OmniFileEntry> {
        val roots = listOf(
            File(rootStoragePath, "Oculus/Screenshots"),
            File(rootStoragePath, "Oculus/VideoShots"),
            File(rootStoragePath, "Pictures/OmniQuest"),
            File(rootStoragePath, "Pictures/OmniLink"),
            File(rootStoragePath, "Movies/OmniLink")
        )
        val collected = ArrayList<File>()
        for (root in roots) {
            if (!root.exists() || !root.isDirectory) continue
            collectFilesLimited(root, depth = 0, maxDepth = 2, out = collected, maxCount = 200, showHidden = cfg.showHidden)
        }
        return collected
            .sortedByDescending { it.lastModified() }
            .map { fileToEntry(it, cfg) }
    }

    private fun listByTag(tag: OmniFileTag, cfg: OmniFilesConfig): List<OmniFileEntry> {
        return cfg.fileTags.entries
            .filter { (_, tags) -> tag.name in tags }
            .mapNotNull { (path, _) ->
                val f = File(path)
                if (f.exists()) fileToEntry(f, cfg) else null
            }
    }

    private fun collectFilesLimited(
        dir: File,
        depth: Int,
        maxDepth: Int,
        out: MutableList<File>,
        maxCount: Int,
        showHidden: Boolean
    ) {
        if (depth > maxDepth || out.size >= maxCount) return
        val children = dir.listFiles() ?: return
        for (c in children) {
            if (out.size >= maxCount) break
            if (!showHidden && c.name.startsWith(".")) continue
            if (c.absolutePath == trashDir.absolutePath) continue
            if (c.isDirectory) {
                collectFilesLimited(c, depth + 1, maxDepth, out, maxCount, showHidden)
            } else {
                out += c
            }
        }
    }

    private fun fileToEntry(f: File, cfg: OmniFilesConfig, originalPath: String? = null): OmniFileEntry {
        val isDir = f.isDirectory
        val ext = if (isDir) "" else f.extension.lowercase()
        val childCount = if (isDir) {
            runCatching {
                f.listFiles()?.count { cfg.showHidden || !it.name.startsWith(".") } ?: 0
            }.getOrDefault(0)
        } else 0
        val tags = cfg.fileTags[f.absolutePath]
            ?.mapNotNull { name -> OmniFileTag.entries.firstOrNull { it.name == name } }
            ?.toSet()
            .orEmpty()
        val (pkgName, appLabel, isOrphan) = resolveAppFolderMeta(f.parent.orEmpty(), f.name, isDir)
        return OmniFileEntry(
            path = f.absolutePath,
            name = f.name,
            isDirectory = isDir,
            sizeBytes = if (isDir) 0L else f.length(),
            lastModifiedMs = f.lastModified(),
            childCount = childCount,
            extension = ext,
            kindLabel = resolveKindLabel(isDir, ext),
            tags = tags,
            originalPath = originalPath,
            appPackageName = pkgName,
            appDisplayName = appLabel,
            isOrphanAppFolder = isOrphan
        )
    }

    private fun resolveKindLabel(isDir: Boolean, ext: String): String = when {
        isDir -> "文件夹"
        ext in OmniFileEntry.IMAGE_EXTENSIONS -> "图像"
        ext in OmniFileEntry.VIDEO_EXTENSIONS -> "视频"
        ext in OmniFileEntry.ARCHIVE_EXTENSIONS -> "压缩归档"
        ext in OmniFileEntry.APK_EXTENSIONS -> "安装包"
        ext in setOf("mp3", "wav", "flac", "ogg", "m4a", "aac") -> "音频"
        ext in setOf("pdf") -> "PDF 文稿"
        ext in setOf("kt", "kts", "java", "json", "xml", "md", "txt", "log", "sh", "py") -> "文本 / 代码"
        ext.isNotBlank() -> "${ext.uppercase()} 文件"
        else -> "文稿"
    }

    private fun sortEntries(list: List<OmniFileEntry>, cfg: OmniFilesConfig): List<OmniFileEntry> {
        val cmp: Comparator<OmniFileEntry> = when (cfg.sortBy) {
            OmniFileSortBy.NAME -> compareByDescending<OmniFileEntry> { it.isDirectory }
                .thenBy { it.name.lowercase() }
            OmniFileSortBy.KIND -> compareByDescending<OmniFileEntry> { it.isDirectory }
                .thenBy { it.kindLabel }
                .thenBy { it.name.lowercase() }
            OmniFileSortBy.DATE -> compareBy<OmniFileEntry> { it.lastModifiedMs }
                .thenBy { it.name.lowercase() }
            OmniFileSortBy.SIZE -> compareBy<OmniFileEntry> { if (it.isDirectory) it.childCount.toLong() else it.sizeBytes }
                .thenBy { it.name.lowercase() }
            OmniFileSortBy.TAGS -> compareByDescending<OmniFileEntry> { it.tags.isNotEmpty() }
                .thenBy { it.tags.firstOrNull()?.ordinal ?: Int.MAX_VALUE }
                .thenBy { it.name.lowercase() }
        }
        val sorted = list.sortedWith(cmp)
        return if (cfg.sortAscending) sorted else sorted.reversed()
    }

    // region File Operations

    private suspend fun pathExists(path: String): Boolean {
        if (path.onPhone()) return statPath(path).exists
        if (useShizukuFor(path)) {
            return shizuku.runShell("[ -e ${shQuote(path)} ] || [ -L ${shQuote(path)} ]").isSuccess
        }
        return File(path).exists()
    }

    private suspend fun makeDir(path: String): Boolean {
        if (path.onPhone()) { remote.mutate("mkdir",checked(path)); return true }
        if (useShizukuFor(path)) {
            return shizuku.runShell("mkdir -p ${shQuote(path)}").isSuccess
        }
        return runCatching { File(path).mkdirs() }.getOrDefault(false)
    }

    private suspend fun movePath(srcPath: String, dstPath: String): Boolean {
        if (srcPath.onPhone()) { remote.mutate("rename",checked(srcPath),checked(dstPath)); return true }
        if (useShizukuFor(srcPath, dstPath)) {
            val parent = File(dstPath).parent
            val prefix = if (parent != null) "mkdir -p ${shQuote(parent)} && " else ""
            return shizuku.runShell("${prefix}mv ${shQuote(srcPath)} ${shQuote(dstPath)}").isSuccess
        }
        val src = File(srcPath)
        val dst = File(dstPath)
        return runCatching {
            if (src.renameTo(dst)) true
            else {
                src.copyRecursively(dst, overwrite = true)
                src.deleteRecursively()
            }
        }.getOrDefault(false)
    }

    private suspend fun copyPath(srcPath: String, dstPath: String): Boolean {
        if (srcPath.onPhone()) { remote.mutate("copy",checked(srcPath),checked(dstPath)); return true }
        if (useShizukuFor(srcPath, dstPath)) {
            val parent = File(dstPath).parent
            val prefix = if (parent != null) "mkdir -p ${shQuote(parent)} && " else ""
            return shizuku.runShell("${prefix}cp -a ${shQuote(srcPath)} ${shQuote(dstPath)}").isSuccess
        }
        val src = File(srcPath)
        val dst = File(dstPath)
        return runCatching { src.copyRecursively(dst, overwrite = true) }.getOrDefault(false)
    }

    private suspend fun deletePath(path: String): Boolean {
        if (useShizukuFor(path)) {
            return shizuku.runShell("rm -rf ${shQuote(path)}").isSuccess
        }
        return runCatching { File(path).deleteRecursively() }.getOrDefault(false)
    }

    private suspend fun uniqueTargetPath(dirPath: String, name: String): String {
        val normDir = dirPath.trimEnd('/')
        var candidate = "$normDir/$name"
        if (!pathExists(candidate)) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val suffix = if (dot > 0) name.substring(dot) else ""
        var idx = 2
        while (pathExists(candidate)) {
            candidate = "$normDir/$stem ($idx)$suffix"
            idx++
        }
        return candidate
    }

    fun createFolder(name: String) {
        val dirPath = currentDirectoryPath() ?: run {
            showToast("当前视图不支持新建文件夹")
            return
        }
        val clean = name.trim().replace('/', '_')
        if (clean.isEmpty()) return
        scope.launch {
            val targetPath = File(dirPath, clean).absolutePath
            val ok = makeDir(targetPath)
            showToast(if (ok) "已创建文件夹「$clean」" else "创建失败（可能已存在或无权限）")
            loadCurrentLocation()
        }
    }

    fun createUntitledFolder(
        defaultName: String = "未命名文件夹",
        onCreated: (OmniFileEntry) -> Unit = {}
    ) {
        val dirPath = currentDirectoryPath() ?: run {
            showToast("当前视图不支持新建文件夹")
            return
        }
        if (_location.value is OmniFileLocation.Trash) {
            showToast("最近删除中不支持新建文件夹")
            return
        }
        scope.launch {
            val dir = File(dirPath)
            val targetPath = uniqueTargetPath(dirPath, defaultName)
            val ok = makeDir(targetPath)
            if (!ok) {
                showToast("创建失败（无权限）")
                return@launch
            }
            val loc = _location.value
            val cfg = _config.value
            val list = runCatching { listDirectory(dir, cfg) }.getOrDefault(emptyList())
            val sorted = sortEntries(list, cfg)
            _entries.value = sorted
            _pageSnapshot.value = OmniPageSnapshot(
                location = loc,
                entries = sorted,
                direction = _navDirection.value
            )
            val created = sorted.firstOrNull { it.path == targetPath }
                ?: fileToEntry(File(targetPath), cfg)
            withContext(Dispatchers.Main) {
                onCreated(created)
            }
        }
    }

    fun renameEntry(entry: OmniFileEntry, newName: String, confirmed: Boolean=false) {
        if (!confirmed && entry.path.criticalPhoneFolder()) return confirmPhone(listOf(entry.path),true) { renameEntry(entry,newName,true) }
        val clean = newName.trim().replace('/', '_')
        if (clean.isEmpty() || clean == entry.name) return
        scope.launch {
            val parent = File(entry.path).parent ?: return@launch
            val dstPath = File(parent, clean).absolutePath
            val ok = movePath(entry.path, dstPath)
            if (ok) {
                migrateTags(entry.path, dstPath)
                showToast("已重命名为「$clean」")
            } else {
                showToast("重命名失败")
            }
            loadCurrentLocation()
        }
    }

    fun duplicateEntry(entry: OmniFileEntry) {
        duplicatePaths(listOf(entry.path))
    }

    fun duplicatePaths(paths: List<String>) {
        if (paths.isEmpty()) return
        scope.launch {
            var count = 0
            var lastName = ""
            for (p in paths) {
                val src = File(p)
                val parent = src.parent ?: continue
                if (!pathExists(p)) continue
                val dstPath = uniqueTargetPath(parent, src.name)
                val ok = copyPath(p, dstPath)
                if (ok) {
                    count++
                    lastName = File(dstPath).name
                }
            }
            showToast(
                when {
                    count == 1 -> "已制作副本「$lastName」"
                    count > 1 -> "已制作 $count 项副本"
                    else -> "制作副本失败"
                }
            )
            loadCurrentLocation()
            refreshExternalAndStorage()
        }
    }

    fun newFolderWithItems(paths: List<String>) {
        if (paths.isEmpty()) return
        val baseDirPath = currentDirectoryPath() ?: File(paths.first()).parent ?: return
        scope.launch {
            val newDirPath = uniqueTargetPath(baseDirPath, "包含项目的文件夹")
            if (!makeDir(newDirPath)) {
                showToast("创建文件夹失败")
                return@launch
            }
            runBatchTransfer(paths, newDirPath, isMove = true)
        }
    }

    private data class PathStat(
        val exists: Boolean,
        val isDirectory: Boolean = false,
        val sizeBytes: Long = 0L,
        val modifiedMs: Long = 0L
    )

    private suspend fun statPath(path: String): PathStat {
        if (path.onPhone()) {
            if (checked(path)=="/sdcard") return PathStat(true,true)
            val stat=remote.json("stat?path="+android.net.Uri.encode(checked(path)))
            if (stat!=null) {
                val info=org.json.JSONObject(stat)
                return PathStat(info.getBoolean("exists"),info.getBoolean("dir"),info.getLong("size"),info.getLong("mtime"))
            }
            val q=shQuote(checked(path))
            val fields=remote.shell("if [ -e $q ]; then stat -c '%f %s %Y' $q; fi").trim().split(" ")
            if (fields.size!=3) return PathStat(false)
            return PathStat(true,fields[0].toInt(16) and 61440 == 16384,fields[1].toLong(),fields[2].toLong()*1000)
        }
        if (useShizukuFor(path)) {
            val q = shQuote(path)
            val cmd = """
                p=$q
                if [ -d "${'$'}p" ]; then
                  m=${'$'}(stat -c %Y "${'$'}p" 2>/dev/null || echo 0)
                  printf 'D\t0\t%s\n' "${'$'}m"
                elif [ -e "${'$'}p" ] || [ -L "${'$'}p" ]; then
                  s=${'$'}(stat -c %s "${'$'}p" 2>/dev/null || echo 0)
                  m=${'$'}(stat -c %Y "${'$'}p" 2>/dev/null || echo 0)
                  printf 'F\t%s\t%s\n' "${'$'}s" "${'$'}m"
                else
                  printf 'N\t0\t0\n'
                fi
            """.trimIndent()
            val out = shizuku.runShell(cmd).getOrNull()?.trim().orEmpty()
            val parts = out.split('\t')
            if (parts.size >= 3) {
                val type = parts[0]
                if (type == "N") return PathStat(exists = false)
                return PathStat(
                    exists = true,
                    isDirectory = type == "D",
                    sizeBytes = parts[1].toLongOrNull() ?: 0L,
                    modifiedMs = (parts[2].toLongOrNull() ?: 0L) * 1000L
                )
            }
            return PathStat(exists = false)
        }
        val f = File(path)
        if (!f.exists()) return PathStat(exists = false)
        return PathStat(
            exists = true,
            isDirectory = f.isDirectory,
            sizeBytes = if (f.isDirectory) 0L else f.length(),
            modifiedMs = f.lastModified()
        )
    }

    private fun measureLocalBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (!file.isDirectory) return file.length().coerceAtLeast(0L)
        var sum = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(file)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            val children = cur.listFiles() ?: continue
            for (c in children) {
                if (c.isDirectory) stack.addLast(c)
                else sum += c.length().coerceAtLeast(0L)
            }
        }
        return sum
    }

    private suspend fun copyFileStream(
        src: File,
        dst: File,
        onBytesDelta: (Long) -> Unit
    ) {
        dst.parentFile?.mkdirs()
        val buf = ByteArray(262_144)
        var completed = false
        try {
            FileInputStream(src).use { fis ->
                FileOutputStream(dst).use { fos ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = fis.read(buf)
                        if (read <= 0) break
                        fos.write(buf, 0, read)
                        onBytesDelta(read.toLong())
                    }
                }
            }
            completed = true
        } finally {
            if (!completed) {
                runCatching { dst.delete() }
            }
        }
    }

    private suspend fun transferLocalNode(
        src: File,
        dst: File,
        isMove: Boolean,
        mergeDirectories: Boolean,
        onCurrentFile: (String) -> Unit,
        onBytesDelta: (Long) -> Unit
    ): Boolean {
        currentCoroutineContext().ensureActive()
        if (!src.exists()) return false
        if (src.isDirectory) {
            if (isMove && !dst.exists()) {
                dst.parentFile?.mkdirs()
                if (src.renameTo(dst)) {
                    onBytesDelta(measureLocalBytes(dst))
                    return true
                }
            }
            if (dst.exists() && !dst.isDirectory) {
                dst.delete()
            }
            if (!dst.exists() && !dst.mkdirs()) return false
            val children = src.listFiles() ?: return false
            var allOk = true
            for (child in children) {
                currentCoroutineContext().ensureActive()
                val childDst = File(dst, child.name)
                val ok = transferLocalNode(
                    src = child,
                    dst = childDst,
                    isMove = isMove,
                    mergeDirectories = mergeDirectories,
                    onCurrentFile = onCurrentFile,
                    onBytesDelta = onBytesDelta
                )
                if (!ok) allOk = false
            }
            return allOk && (!isMove || src.delete())
        } else {
            onCurrentFile(src.name)
            val fileSize = src.length().coerceAtLeast(0L)
            if (dst.exists() && dst.isDirectory) {
                dst.deleteRecursively()
            }
            if (isMove) {
                dst.parentFile?.mkdirs()
                if (dst.exists()) dst.delete()
                if (src.renameTo(dst)) {
                    onBytesDelta(fileSize)
                    return true
                }
            }
            copyFileStream(src, dst, onBytesDelta)
            return !isMove || src.delete()
        }
    }

    private suspend fun transferViaShizuku(
        srcPath: String,
        dstPath: String,
        isMove: Boolean,
        mergeDirectory: Boolean,
        replaceExisting: Boolean
    ): Boolean {
        val parent = File(dstPath).parent
        val mkdirPrefix = if (parent != null) "mkdir -p ${shQuote(parent)} && " else ""
        val cmd = when {
            mergeDirectory -> {
                if (isMove) {
                    "mkdir -p ${shQuote(dstPath)} && cp -af ${shQuote(srcPath)}/. ${shQuote(dstPath)}/ && rm -rf ${shQuote(srcPath)}"
                } else {
                    "mkdir -p ${shQuote(dstPath)} && cp -af ${shQuote(srcPath)}/. ${shQuote(dstPath)}/"
                }
            }
            replaceExisting -> {
                if (isMove) {
                    "rm -rf ${shQuote(dstPath)} && ${mkdirPrefix}mv ${shQuote(srcPath)} ${shQuote(dstPath)}"
                } else {
                    "rm -rf ${shQuote(dstPath)} && ${mkdirPrefix}cp -af ${shQuote(srcPath)} ${shQuote(dstPath)}"
                }
            }
            else -> {
                if (isMove) {
                    "${mkdirPrefix}mv -nT ${shQuote(srcPath)} ${shQuote(dstPath)} && " +
                        "[ ! -e ${shQuote(srcPath)} ] && [ ! -L ${shQuote(srcPath)} ]"
                } else {
                    "${mkdirPrefix}cp -a ${shQuote(srcPath)} ${shQuote(dstPath)}"
                }
            }
        }
        return shizuku.runShell(cmd).isSuccess
    }

    @Synchronized
    private fun startTrackedTransfer(
        operation: OmniTransferOperation,
        totalItems: Int,
        initialItemName: String,
        block: suspend (
            updateProgress: (
                currentItem: String,
                processedBytes: Long,
                totalBytes: Long,
                completedItems: Int,
                indeterminate: Boolean
            ) -> Unit
        ) -> Unit
    ) {
        if (activeTransferJob != null) {
            showToast("当前已有进行中的传输任务，请等待完成或先取消")
            return
        }
        val taskId = transferIdGen.incrementAndGet()
        val startTimeMs = System.currentTimeMillis()
        var lastEmitMs = 0L
        var lastSpeedSampleMs = startTimeMs
        var lastSpeedSampleBytes = 0L
        var currentSpeedBps = 0L

        _transferProgress.value = OmniTransferProgress(
            id = taskId,
            operation = operation,
            currentItemName = initialItemName,
            totalItems = totalItems.coerceAtLeast(1),
            indeterminate = true
        )

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block { currentItem, processedBytes, totalBytes, completedItems, indeterminate ->
                    val now = System.currentTimeMillis()
                    val speedElapsed = now - lastSpeedSampleMs
                    if (speedElapsed >= 350L) {
                        val delta = (processedBytes - lastSpeedSampleBytes).coerceAtLeast(0L)
                        currentSpeedBps = (delta * 1000L / speedElapsed.coerceAtLeast(1L))
                        lastSpeedSampleMs = now
                        lastSpeedSampleBytes = processedBytes
                    }
                    if (now - lastEmitMs >= 90L || (processedBytes >= totalBytes && totalBytes > 0L)) {
                        lastEmitMs = now
                        _transferProgress.value = OmniTransferProgress(
                            id = taskId,
                            operation = operation,
                            currentItemName = currentItem,
                            processedBytes = processedBytes,
                            totalBytes = totalBytes,
                            completedItems = completedItems,
                            totalItems = totalItems.coerceAtLeast(1),
                            bytesPerSecond = currentSpeedBps,
                            indeterminate = indeterminate
                        )
                    }
                }
            } catch (_: CancellationException) {
                // 已由 cancelTransfer() 提示
            } finally {
                loadCurrentLocation()
                refreshExternalAndStorage()
            }
        }
        activeTransferJob = job
        job.invokeOnCompletion {
            synchronized(this@OmniFilesController) {
                if (activeTransferJob === job) {
                    activeTransferJob = null
                    _transferProgress.value = null
                }
            }
        }
        job.start()
    }

    private fun runBatchTransfer(
        paths: List<String>,
        targetDirPath: String,
        isMove: Boolean,
        clearClipboardOnFinish: Boolean = false
    ) {
        if (paths.isEmpty()) return
        if (isMove && paths.any { it.criticalPhoneFolder() }) return showToast("系统关键目录仅允许复制")
        val clipAtStart = _clipboard.value
        val completed = mutableSetOf<String>()
        val firstName = File(paths.first()).name
        val destName = File(targetDirPath).name
        startTrackedTransfer(
            operation = if (isMove) OmniTransferOperation.MOVE else OmniTransferOperation.COPY,
            totalItems = paths.size,
            initialItemName = firstName
        ) { emit ->
            val cross=targetDirPath.onPhone() || paths.any { it.onPhone() }
            if (!statPath(targetDirPath).isDirectory) {
                showToast("目标文件夹已不可用")
                return@startTrackedTransfer
            }
            val undoItems = mutableListOf<MovedItem>()
            var recordedThisMove = false
            val totalBytes = paths.sumOf { p ->
                if (p.onPhone()) {
                    val st=statPath(p)
                    if(st.isDirectory) remote.measure(checked(p),false) ?: 0L else st.sizeBytes
                } else if (isRestrictedPath(p)) statPath(p).sizeBytes else measureLocalBytes(File(p))
            }
            var processedBytes = 0L
            var successCount = 0
            var skippedCount = 0
            var rememberedAction: OmniConflictAction? = null
            var cancelledByUser = false

            emit(firstName, 0L, totalBytes, 0, totalBytes == 0L)

            for ((index, srcPath) in paths.withIndex()) {
                currentCoroutineContext().ensureActive()
                val srcFile = File(srcPath)
                val srcStat = statPath(srcPath)
                if (!srcStat.exists) continue

                val normSrc = srcFile.absolutePath.trimEnd('/')
                val normDest = File(targetDirPath).absolutePath.trimEnd('/')
                if (!canMoveIntoFileFolder(normSrc, normDest)) continue
                if (isMove && srcFile.parentFile?.absolutePath?.trimEnd('/') == normDest) continue
                val canonicalSource = runCatching { srcFile.canonicalPath }.getOrDefault(normSrc)
                val canonicalDestination = runCatching { File(normDest).canonicalPath }.getOrDefault(normDest)
                if (!canMoveIntoFileFolder(canonicalSource, canonicalDestination)) continue

                val directTargetPath = "$normDest/${srcFile.name}"
                val targetStat = statPath(directTargetPath)
                val isSelfSameFile = !isMove && normSrc == directTargetPath

                var resolvedTargetPath = directTargetPath
                var mergeDir = false
                var replaceExisting = false

                if (isSelfSameFile) {
                    resolvedTargetPath = uniqueTargetPath(normDest, srcFile.name)
                } else if (targetStat.exists) {
                    val action = rememberedAction ?: run {
                        val decision = awaitConflictDecision(
                            OmniFileConflictRequest(
                                itemName = srcFile.name,
                                sourcePath = srcPath,
                                targetPath = directTargetPath,
                                sourceIsDirectory = srcStat.isDirectory,
                                targetIsDirectory = targetStat.isDirectory,
                                sourceSizeBytes = srcStat.sizeBytes,
                                targetSizeBytes = targetStat.sizeBytes,
                                sourceModifiedMs = srcStat.modifiedMs,
                                targetModifiedMs = targetStat.modifiedMs,
                                remainingCount = (paths.size - index - 1).coerceAtLeast(0)
                            )
                        )
                        if (decision.applyToAll && decision.action != OmniConflictAction.CANCEL) {
                            rememberedAction = decision.action
                        }
                        decision.action
                    }

                    when (action) {
                        OmniConflictAction.CANCEL -> {
                            cancelledByUser = true
                            break
                        }
                        OmniConflictAction.SKIP -> {
                            skippedCount++
                            if (!useShizukuFor(srcPath, targetDirPath)) {
                                processedBytes += measureLocalBytes(srcFile)
                            }
                            emit(srcFile.name, processedBytes, totalBytes, index + 1, totalBytes == 0L)
                            continue
                        }
                        OmniConflictAction.KEEP_BOTH -> {
                            resolvedTargetPath = uniqueTargetPath(normDest, srcFile.name)
                        }
                        OmniConflictAction.REPLACE_OR_MERGE -> {
                            if (srcStat.isDirectory && targetStat.isDirectory) {
                                mergeDir = true
                            } else {
                                replaceExisting = true
                            }
                        }
                    }
                }

                if (!mergeDir && !replaceExisting && pathExists(resolvedTargetPath)) {
                    skippedCount++
                    continue
                }
                val ok = if (srcPath.onPhone() || resolvedTargetPath.onPhone()) {
                    com.omniquest.app.phonecast.protectedTransfer(context) {
                        transferPhoneNode(srcPath,resolvedTargetPath,isMove) { delta ->
                            processedBytes += delta
                            emit(srcFile.name,processedBytes,totalBytes,index,totalBytes==0L)
                        }
                    }
                    true
                } else if (useShizukuFor(srcPath, resolvedTargetPath)) {
                    emit(srcFile.name, processedBytes, totalBytes, index, true)
                    transferViaShizuku(
                        srcPath = srcPath,
                        dstPath = resolvedTargetPath,
                        isMove = isMove,
                        mergeDirectory = mergeDir,
                        replaceExisting = replaceExisting
                    )
                } else {
                    emit(srcFile.name, processedBytes, totalBytes, index, false)
                    runCatching {
                        transferLocalNode(
                            src = srcFile,
                            dst = File(resolvedTargetPath),
                            isMove = isMove,
                            mergeDirectories = mergeDir,
                            onCurrentFile = { curName ->
                                emit(curName, processedBytes, totalBytes, index, false)
                            },
                            onBytesDelta = { delta ->
                                processedBytes += delta
                                emit(srcFile.name, processedBytes, totalBytes, index, false)
                            }
                        )
                    }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        false
                    }
                }

                if (ok) {
                    successCount++
                    completed += srcPath
                    if (isMove && !cross) {
                        migrateTags(srcFile.absolutePath, resolvedTargetPath)
                        if (!replaceExisting && !mergeDir && !pathExists(srcFile.absolutePath)) {
                            fileIdentity(resolvedTargetPath)?.let { identity ->
                                undoItems.add(MovedItem(srcFile.absolutePath, resolvedTargetPath, identity))
                            }
                        }
                        rememberMove(undoItems)
                        recordedThisMove = true
                    }
                }
                emit(srcFile.name, processedBytes, totalBytes, index + 1, totalBytes == 0L)
            }

            if (clearClipboardOnFinish && isMove) {
                _clipboard.compareAndSet(clipAtStart,clipAtStart?.afterPaste(completed))
            }
            if (cancelledByUser) {
                showToast(if (successCount > 0) "已停止（已完成 $successCount 项）" else "已停止传输")
            } else if (successCount > 0) {
                val verb = if (isMove) "已移动" else "已复制"
                val skipNote = if (skippedCount > 0) "，跳过 $skippedCount 项" else ""
                val undoNote = if (recordedThisMove && undoItems.size < successCount) {
                    "，${successCount - undoItems.size} 项无法撤回"
                } else ""
                showToast("$verb $successCount 项到「$destName」$skipNote$undoNote")
            } else if (skippedCount > 0) {
                showToast("已跳过 $skippedCount 个同名项目")
            }
        }
    }

    private suspend fun fileIdentity(path: String): String? {
        if (useShizukuFor(path)) {
            return shizuku.runShell("stat -c '%d:%i' ${shQuote(path)}")
                .getOrNull()?.trim()?.takeIf { it.matches(Regex("[0-9]+:[0-9]+")) }
        }
        return runCatching { android.system.Os.lstat(path) }
            .getOrNull()?.let { "${it.st_dev}:${it.st_ino}" }
    }

    private suspend fun restoreMovedItem(item: MovedItem): Boolean {
        val parent = File(item.source).parent ?: return false
        if (fileIdentity(item.destination) != item.identity || !statPath(parent).isDirectory) return false
        if (useShizukuFor(item.source, item.destination)) {
            val source = shQuote(item.destination)
            val destination = shQuote(item.source)
            val command = "[ ! -e $destination ] && [ ! -L $destination ] && " +
                "mv -nT $source $destination && [ ! -e $source ] && [ ! -L $source ]"
            return shizuku.runShell(command).isSuccess
        }
        if (restoreLocalFileMoveWithoutReplacing(File(item.destination), File(item.source))) return true
        if (fileIdentity(item.source) != null || fileIdentity(item.destination) != item.identity) return false

        // The Android filesystem provider cannot move a nonempty directory across volumes.
        // Device mv can copy and remove it, with no-clobber and no directory nesting.
        val movedAcrossVolumes = runCatching {
            val process = ProcessBuilder("/system/bin/mv", "-nT", item.destination, item.source)
                .redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
            process.waitFor() == 0
        }.getOrDefault(false)
        return movedAcrossVolumes && fileIdentity(item.destination) == null && fileIdentity(item.source) != null
    }

    fun undoLastMove() {
        val move = lastMove.value
        if (move.isEmpty()) return
        startTrackedTransfer(OmniTransferOperation.MOVE, move.size, File(move.last().destination).name) { emit ->
            val remaining = move.toMutableList()
            for ((index, item) in move.asReversed().withIndex()) {
                currentCoroutineContext().ensureActive()
                emit(File(item.destination).name, 0L, 0L, index, true)
                if (restoreMovedItem(item)) {
                    migrateTags(item.destination, item.source)
                    remaining.remove(item)
                    rememberMove(remaining)
                }
            }
            val restored = move.size - remaining.size
            showToast(when {
                remaining.isEmpty() -> "已撤回移动，恢复 $restored 项"
                restored == 0 -> "无法撤回：原位置被占用，或项目已被移动或更改"
                else -> "已恢复 $restored 项，另有 ${remaining.size} 项无法撤回"
            })
        }
    }

    fun moveEntriesToDirectory(paths: List<String>, targetDirPath: String) {
        runBatchTransfer(paths = paths, targetDirPath = targetDirPath, isMove = true, clearClipboardOnFinish = false)
    }

    fun copyEntriesToDirectory(paths: List<String>, targetDirPath: String) {
        runBatchTransfer(paths = paths, targetDirPath = targetDirPath, isMove = false, clearClipboardOnFinish = false)
    }

    fun directoryPathForLocation(loc: OmniFileLocation): String? = when (loc) {
        is OmniFileLocation.OnMyQuest -> rootStoragePath
        is OmniFileLocation.Downloads -> downloadsPath
        is OmniFileLocation.AndroidData -> androidDataPath
        is OmniFileLocation.Obb -> obbPath
        is OmniFileLocation.PhoneDevice -> loc.path
        is OmniFileLocation.External -> loc.path
        is OmniFileLocation.Trash -> trashDir.absolutePath
        is OmniFileLocation.Folder -> loc.path
        OmniFileLocation.Recents, OmniFileLocation.Screenshots, is OmniFileLocation.TagFilter -> null
    }

    fun openEnclosingFolder(entry: OmniFileEntry) {
        val parent = File(entry.path).parentFile ?: return
        openFolder(parent.absolutePath)
    }

    fun setClipboard(paths: List<String>, isMove: Boolean) {
        if (paths.isEmpty()) return
        if (isMove && paths.any { it.criticalPhoneFolder() }) return showToast("系统关键目录仅允许复制")
        _clipboard.value = OmniFileClipboard(paths, isMove)
        showToast(if (isMove) "已剪切 ${paths.size} 项，前往目标目录粘贴" else "已复制 ${paths.size} 项，前往目标目录粘贴")
    }

    fun clearClipboard() {
        _clipboard.value = null
    }

    fun pasteClipboardHere() {
        val clip = _clipboard.value ?: return
        val destDirPath = currentDirectoryPath() ?: run {
            showToast("请先进入具体文件夹再粘贴")
            return
        }
        runBatchTransfer(
            paths = clip.paths,
            targetDirPath = destDirPath,
            isMove = clip.isMove,
            clearClipboardOnFinish = true
        )
    }

    fun moveToTrash(paths: List<String>) {
        if (paths.any { it.onPhone() }) return confirmPhone(paths,false) {
            scope.launch {
                paths.forEach { remote.mutate("delete",checked(it)) }
                loadCurrentLocation()
            }
        }
        if (paths.isEmpty()) return
        scope.launch {
            trashDir.mkdirs()
            var count = 0
            val newOrigins = LinkedHashMap(_config.value.trashOriginPaths)
            for (p in paths) {
                val src = File(p)
                if (!pathExists(p)) continue
                val dstPath = uniqueTargetPath(trashDir.absolutePath, src.name)
                val moved = movePath(p, dstPath)
                if (moved) {
                    count++
                    newOrigins[dstPath] = src.absolutePath
                }
            }
            updateConfig { it.copy(trashOriginPaths = newOrigins) }
            showToast("已移至最近删除（$count 项）")
            loadCurrentLocation()
            refreshExternalAndStorage()
        }
    }

    fun restoreFromTrash(paths: List<String>) {
        if (paths.isEmpty()) return
        scope.launch {
            var count = 0
            val origins = LinkedHashMap(_config.value.trashOriginPaths)
            for (p in paths) {
                val src = File(p)
                if (!pathExists(p)) continue
                val origPath = origins[src.absolutePath]
                val targetParent = origPath?.let { File(it).parent } ?: downloadsPath
                makeDir(targetParent)
                val targetName = origPath?.let { File(it).name } ?: src.name
                val dstPath = uniqueTargetPath(targetParent, targetName)
                val ok = movePath(p, dstPath)
                if (ok) {
                    count++
                    origins.remove(src.absolutePath)
                }
            }
            updateConfig { it.copy(trashOriginPaths = origins) }
            showToast("已放回原处（$count 项）")
            loadCurrentLocation()
        }
    }

    fun deletePermanently(paths: List<String>) {
        if (paths.any { it.onPhone() }) return confirmPhone(paths,false) {
            scope.launch {
                paths.forEach { remote.mutate("delete",checked(it)) }
                loadCurrentLocation()
            }
        }
        if (paths.isEmpty()) return
        scope.launch {
            var count = 0
            val origins = LinkedHashMap(_config.value.trashOriginPaths)
            val tags = LinkedHashMap(_config.value.fileTags)
            for (p in paths) {
                val ok = deletePath(p)
                if (ok) {
                    count++
                    origins.remove(p)
                    tags.remove(p)
                }
            }
            updateConfig { it.copy(trashOriginPaths = origins, fileTags = tags) }
            showToast("已彻底删除 $count 项")
            loadCurrentLocation()
            refreshExternalAndStorage()
        }
    }

    fun emptyTrash() {
        val items = trashDir.listFiles()?.map { it.absolutePath }.orEmpty()
        if (items.isEmpty()) {
            showToast("最近删除已为空")
            return
        }
        deletePermanently(items)
    }

    fun toggleTag(paths: List<String>, tag: OmniFileTag) {
        if (paths.isEmpty()) return
        updateConfig { cfg ->
            val nextMap = LinkedHashMap(cfg.fileTags)
            val allHave = paths.all { tag.name in nextMap[it].orEmpty() }
            for (p in paths) {
                val cur = nextMap[p].orEmpty().toMutableSet()
                if (allHave) cur.remove(tag.name) else cur.add(tag.name)
                if (cur.isEmpty()) nextMap.remove(p) else nextMap[p] = cur
            }
            cfg.copy(fileTags = nextMap)
        }
        loadCurrentLocation()
    }

    fun toggleFavoriteFolder(path: String, label: String) {
        updateConfig { cfg ->
            val exists = cfg.customFavorites.any { it.path == path }
            val next = if (exists) cfg.customFavorites.filterNot { it.path == path }
            else cfg.customFavorites + OmniFavoriteFolder(path, label)
            cfg.copy(customFavorites = next)
        }
        showToast("已更新侧边栏个人收藏")
    }

    fun compressToZip(paths: List<String>) {
        if (paths.any { it.onPhone() }) return showToast("请先复制到 Quest 再压缩")
        if (paths.isEmpty()) return
        val first = File(paths.first())
        val parent = first.parentFile ?: File(downloadsPath)
        val baseName = if (paths.size == 1) first.nameWithoutExtension.ifBlank { first.name } else "归档"
        startTrackedTransfer(
            operation = OmniTransferOperation.COMPRESS,
            totalItems = paths.size,
            initialItemName = "$baseName.zip"
        ) { emit ->
            val outZip = uniqueFile(parent, "$baseName.zip")
            val totalBytes = paths.sumOf { measureLocalBytes(File(it)) }
            var processedBytes = 0L
            emit(outZip.name, 0L, totalBytes, 0, totalBytes == 0L)
            val res = runCatching {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                    for ((idx, p) in paths.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val f = File(p)
                        if (f.exists()) {
                            zipFileRecursive(f, f.name, zos) { name, delta ->
                                processedBytes += delta
                                emit(name, processedBytes, totalBytes, idx, totalBytes == 0L)
                            }
                        }
                        emit(f.name, processedBytes, totalBytes, idx + 1, totalBytes == 0L)
                    }
                }
            }
            if (res.exceptionOrNull() is CancellationException) {
                runCatching { outZip.delete() }
                throw res.exceptionOrNull() as CancellationException
            }
            showToast(if (res.isSuccess) "已压缩为 ${outZip.name}" else "压缩失败：${res.exceptionOrNull()?.message}")
        }
    }

    fun extractZip(entry: OmniFileEntry) {
        if (entry.path.onPhone()) return showToast("请先复制到 Quest 再解压")
        val src = File(entry.path)
        val parent = src.parentFile ?: File(downloadsPath)
        startTrackedTransfer(
            operation = OmniTransferOperation.EXTRACT,
            totalItems = 1,
            initialItemName = entry.name
        ) { emit ->
            val outDir = uniqueFile(parent, src.nameWithoutExtension.ifBlank { "解压目录" })
            outDir.mkdirs()
            val canonicalOut = outDir.canonicalPath
            val totalBytes = runCatching {
                ZipFile(src).use { zf ->
                    var sum = 0L
                    val entriesEnum = zf.entries()
                    while (entriesEnum.hasMoreElements()) {
                        val sz = entriesEnum.nextElement().size
                        if (sz > 0L) sum += sz
                    }
                    sum
                }
            }.getOrDefault(0L)
            var processedBytes = 0L
            emit(entry.name, 0L, totalBytes, 0, totalBytes == 0L)

            val res = runCatching {
                ZipInputStream(BufferedInputStream(FileInputStream(src))).use { zis ->
                    var ze: ZipEntry? = zis.nextEntry
                    val buf = ByteArray(131_072)
                    while (ze != null) {
                        currentCoroutineContext().ensureActive()
                        val outFile = File(outDir, ze.name)
                        // 防止 Zip Slip 路径穿越
                        if (outFile.canonicalPath.startsWith(canonicalOut + File.separator)) {
                            if (ze.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                val itemLabel = outFile.name
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val len = zis.read(buf)
                                        if (len <= 0) break
                                        fos.write(buf, 0, len)
                                        processedBytes += len.toLong()
                                        emit(itemLabel, processedBytes, totalBytes, 0, totalBytes == 0L)
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        ze = zis.nextEntry
                    }
                }
            }
            if (res.exceptionOrNull() is CancellationException) {
                throw res.exceptionOrNull() as CancellationException
            }
            showToast(if (res.isSuccess) "已解压到「${outDir.name}」" else "解压失败：${res.exceptionOrNull()?.message}")
        }
    }

    private suspend fun zipFileRecursive(
        file: File,
        entryName: String,
        zos: ZipOutputStream,
        onBytesDelta: (String, Long) -> Unit
    ) {
        currentCoroutineContext().ensureActive()
        if (file.isDirectory) {
            val children = file.listFiles().orEmpty()
            if (children.isEmpty()) {
                zos.putNextEntry(ZipEntry("$entryName/"))
                zos.closeEntry()
            } else {
                for (c in children) zipFileRecursive(c, "$entryName/${c.name}", zos, onBytesDelta)
            }
        } else {
            val buf = ByteArray(131_072)
            FileInputStream(file).use { fis ->
                zos.putNextEntry(ZipEntry(entryName))
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val len = fis.read(buf)
                    if (len <= 0) break
                    zos.write(buf, 0, len)
                    onBytesDelta(file.name, len.toLong())
                }
                zos.closeEntry()
            }
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val suffix = if (dot > 0) name.substring(dot) else ""
        var idx = 2
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($idx)$suffix")
            idx++
        }
        return candidate
    }

    private fun migrateTags(oldPath: String, newPath: String) {
        val prefix = "$oldPath/"
        updateConfig { cfg ->
            val moved = cfg.fileTags.filterKeys { it == oldPath || it.startsWith(prefix) }
            if (moved.isEmpty()) return@updateConfig cfg
            val next = LinkedHashMap(cfg.fileTags)
            for ((path, tags) in moved) {
                next.remove(path)
                next[newPath + path.removePrefix(oldPath)] = tags
            }
            cfg.copy(fileTags = next)
        }
    }

    private fun syncNavFlags() {
        _canGoBack.value = backStack.isNotEmpty()
        _canGoForward.value = forwardStack.isNotEmpty()
    }

    private fun loadConfig(): OmniFilesConfig {
        val raw = prefs.getString("config_v1", null) ?: return OmniFilesConfig()
        return runCatching { json.decodeFromString<OmniFilesConfig>(raw) }.getOrDefault(OmniFilesConfig())
    }

    private fun saveConfig(cfg: OmniFilesConfig) {
        prefs.edit().putString("config_v1", json.encodeToString(cfg)).apply()
    }
}
