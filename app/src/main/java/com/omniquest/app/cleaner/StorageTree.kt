package com.omniquest.app.cleaner

import com.omniquest.app.shizuku.ShizukuController
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class StorageChild(
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val partial: Boolean = false,
    val pending: Boolean = false
) {
    val name get() = File(path).name
}

internal data class TreeResult(
    val children: List<StorageChild>,
    val warning: String? = null,
    val unreadable: Boolean = false
)

internal typealias TreeProgress = suspend (List<StorageChild>) -> Unit

// Include hidden entries exactly once. The first pass enumerates direct children
// before walking any subtree, so a large game cannot hide its siblings.
internal fun treeCommand(dir: File): String {
    require(dir.isAbsolute && '\u0000' !in dir.path)
    val quoted = dir.path.replace("'", "'\\''")
    val f = "$" + "f"
    return """
        cd '$quoted' 2>/dev/null && [ -r . ] && [ -x . ] || exit 1
        [ "$(pwd -P)" = '$quoted' ] || exit 1
        find . -mindepth 1 -maxdepth 1 -printf '%M %s %p\000' 2>/dev/null || exit 1
        printf 'listed 0 .\000'
        for f in ./* ./.[!.]* ./..?*; do
            [ -d "$f" ] && [ ! -L "$f" ] || continue
            find "$f" -mindepth 1 -printf '%M %s %p\000' 2>/dev/null || printf 'partial 0 %s\000' "$f"
            printf 'done 0 %s\000' "$f"
        done
        printf 'finished 0 .\000'
    """.trimIndent()
}

private fun failedTree() = TreeResult(emptyList(), "无法读取此目录，请检查权限或返回上级", true)

internal suspend fun readTree(
    dir: File,
    shell: ShizukuController?,
    inventory: InventoryCounter? = null,
    progress: TreeProgress? = null
): TreeResult = withContext(Dispatchers.IO) {
    val ctx = currentCoroutineContext()
    var fallback = false
    val resolvedDir = runCatching { dir.canonicalFile }.getOrDefault(dir)
    if (shell != null && shell.probeStorage()) {
        try {
            return@withContext shell.streamProcess(treeCommand(resolvedDir)) { input, _ ->
                parseTree(resolvedDir, input, progress, framed = true, inventory = inventory)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ctx.ensureActive()
            android.util.Log.w("StorageTree", "Enhanced read failed for ${resolvedDir.path}: ${e.javaClass.simpleName}: ${e.message}", e)
            inventory?.reset()
            fallback = true
        }
    }
    if (runCatching { dir.canonicalFile != dir.absoluteFile }.getOrDefault(true)) return@withContext failedTree()
    val direct = runCatching { dir.listFiles() }.getOrNull() ?: return@withContext failedTree()
    val children = direct.map { file ->
        val attr = attributes(file)
        if (attr != null && (attr.isDirectory || attr.isRegularFile)) inventory?.visit(file.name, attr.isDirectory, attr.size())
        StorageChild(file.path, attr?.isDirectory == true,
            if (attr?.isRegularFile == true) attr.size() else 0L,
            partial = attr == null || (!attr.isDirectory && !attr.isRegularFile),
            pending = attr?.isDirectory == true)
    }.toMutableList()
    progress?.invoke(children.toList())
    var published = System.nanoTime()
    for ((i, first) in direct.withIndex()) {
        ctx.ensureActive()
        if (!children[i].isDirectory) continue
        var size = 0L
        var partial = false
        val pending = ArrayDeque<File>()
        pending.add(first)
        while (pending.isNotEmpty()) {
            ctx.ensureActive()
            val file = pending.removeLast()
            val attr = attributes(file)
            if (file != first && attr != null && (attr.isDirectory || attr.isRegularFile)) {
                inventory?.visit(file.relativeTo(dir).path, attr.isDirectory, attr.size())
            }
            when {
                attr == null -> partial = true
                attr.isDirectory -> runCatching { file.listFiles() }.getOrNull()?.let { pending.addAll(it) }
                    ?: run { partial = true }
                attr.isRegularFile -> size = Math.addExact(size, attr.size())
                else -> partial = true
            }
            if (progress != null && System.nanoTime() - published >= 120_000_000L) {
                children[i] = children[i].copy(sizeBytes = size, partial = partial)
                progress(children.toList())
                published = System.nanoTime()
            }
        }
        children[i] = StorageChild(first.path, true, size, partial)
    }
    TreeResult(children, when {
        fallback -> "增强读取失败 · 已切换普通访问，部分位置可能不可见"
        children.any { it.partial } -> "部分目录受限或包含链接，仅统计可读文件"
        shell != null -> "普通访问范围 · 受限位置可能不可见"
        else -> null
    })
}

private fun attributes(file: File) = runCatching {
    Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
}.getOrNull()

internal suspend fun parseTree(
    dir: File,
    input: InputStream,
    progress: TreeProgress? = null,
    framed: Boolean = false,
    inventory: InventoryCounter? = null
): TreeResult {
    val ctx = currentCoroutineContext()
    val nodes = linkedMapOf<String, StorageChild>()
    val record = StringBuilder()
    val reader = input.bufferedReader()
    var listed = false
    var finished = false
    var published = System.nanoTime()
    while (true) {
        val c = reader.read()
        if (c == -1) break
        if (c != 0) {
            require(record.length < 8192)
            record.append(c.toChar())
            continue
        }
        ctx.ensureActive()
        check(!finished)
        val rawLine = record.toString()
        record.clear()
        val parts = rawLine.split(' ', limit = 3)
        if (parts.size != 3) continue
        val (mode, length, relative) = parts
        if (framed && relative == ".") {
            when (mode) {
                "listed" -> {
                    check(!listed)
                    listed = true
                    progress?.invoke(nodes.values.toList())
                }
                "finished" -> { check(listed); finished = true }
                else -> error("目录记录损坏")
            }
            continue
        }
        val path = relative.removePrefix("./")
        if (path.split('/').any { it.isEmpty() || it == ".." || it == "." }) continue
        val name = path.substringBefore('/')
        val parent = nodes[name] ?: StorageChild(File(dir, name).path, mode.startsWith('d') || '/' in path, 0)
        val bytes = length.toLongOrNull()?.takeIf { it >= 0L } ?: continue
        if (mode != "done" && (mode.startsWith('-') || mode.startsWith('d'))) inventory?.visit(path, mode.startsWith('d'), bytes)
        nodes[name] = when {
            mode == "done" -> parent.copy(pending = false)
            mode.startsWith('-') -> parent.copy(sizeBytes = Math.addExact(parent.sizeBytes, bytes))
            mode.startsWith('d') -> parent.copy(pending = framed)
            else -> parent.copy(partial = true)
        }
        if (progress != null && listed && System.nanoTime() - published >= 120_000_000L) {
            progress(nodes.values.toList())
            published = System.nanoTime()
        }
    }
    check(record.isEmpty() && (!framed || finished))
    val children = nodes.values.map { if (it.pending) it.copy(pending = false, partial = true) else it }
    return TreeResult(children, if (children.any { it.partial }) "部分目录受限，链接或特殊文件未计入" else null)
}

internal data class TreeScanProgress(
    val dirsScanned: Int,
    val filesScanned: Int,
    val bytesScanned: Long,
    val currentPath: String,
)

internal data class FullTreeResult(
    val childrenByDir: Map<String, List<StorageChild>>,
    val warning: String? = null,
    val unreadable: Boolean = false,
)

/**
 * One-shot full recursive scan (Everything-style): walks the entire [rootDir] once and builds
 * an in-memory map of every directory's direct children with rolled-up logical sizes, so drilling
 * into any folder afterward is instant (0ms, zero re-scanning).
 */
internal suspend fun scanFullStorageTree(
    rootDir: File,
    shell: ShizukuController?,
    onProgress: suspend (TreeScanProgress) -> Unit,
): FullTreeResult = withContext(Dispatchers.IO) {
    val ctx = currentCoroutineContext()
    val resolvedRoot = runCatching { rootDir.canonicalFile }.getOrDefault(rootDir)
    val rootPath = resolvedRoot.path.trimEnd('/')

    // Accumulators:
    // dirEntries[parentPath] -> mutable set of direct child names
    // isDirSet -> paths known to be directories
    // dirBytes[dirPath] -> total recursive size of files inside dirPath
    // fileBytes[filePath] -> file size
    // partialDirs -> dirs with restricted/link entries
    val dirChildren = HashMap<String, LinkedHashSet<String>>()
    val isDirSet = HashSet<String>().apply { add(rootPath) }
    val dirBytes = HashMap<String, Long>()
    val fileBytes = HashMap<String, Long>()
    val partialSet = HashSet<String>()
    var dirsScanned = 0
    var filesScanned = 0
    var totalBytes = 0L
    var lastReportNs = 0L
    var warning: String? = null

    fun ensureParentChain(absPath: String, treatAsDir: Boolean) {
        if (!absPath.startsWith("$rootPath/")) return
        var cur = absPath
        var curIsDir = treatAsDir
        while (cur.length > rootPath.length) {
            val slash = cur.lastIndexOf('/')
            if (slash <= rootPath.length - 1) break
            val parent = cur.substring(0, slash)
            val name = cur.substring(slash + 1)
            dirChildren.getOrPut(parent) { LinkedHashSet() }.add(name)
            if (curIsDir) {
                isDirSet.add(cur)
                dirChildren.getOrPut(cur) { LinkedHashSet() }
            }
            cur = parent
            curIsDir = true
        }
    }

    fun addFileSize(absPath: String, bytes: Long) {
        if (!absPath.startsWith("$rootPath/")) return
        fileBytes[absPath] = bytes
        totalBytes += bytes
        filesScanned++
        var cur = absPath
        while (cur.length > rootPath.length) {
            val slash = cur.lastIndexOf('/')
            if (slash < rootPath.length) break
            val parent = cur.substring(0, slash)
            dirBytes[parent] = (dirBytes[parent] ?: 0L) + bytes
            cur = parent
        }
    }

    suspend fun maybeReport(current: String, force: Boolean = false) {
        val now = System.nanoTime()
        if (force || now - lastReportNs >= 90_000_000L) {
            lastReportNs = now
            onProgress(TreeScanProgress(dirsScanned, filesScanned, totalBytes, current))
        }
    }

    var enhancedOk = false
    if (shell != null && shell.probeStorage()) {
        try {
            val quoted = rootPath.replace("'", "'\\''")
            val cmd = "cd '$quoted' 2>/dev/null && find . -mindepth 1 -printf '%M %s %p\\000' 2>/dev/null; printf 'finished 0 .\\000'"
            shell.streamProcess(cmd) { input, _ ->
                val reader = input.bufferedReader()
                val record = StringBuilder()
                while (true) {
                    val c = reader.read()
                    if (c == -1) break
                    if (c != 0) {
                        if (record.length < 8192) record.append(c.toChar())
                        continue
                    }
                    ctx.ensureActive()
                    val raw = record.toString()
                    record.clear()
                    val parts = raw.split(' ', limit = 3)
                    if (parts.size != 3) continue
                    val (mode, lenStr, rel) = parts
                    if (mode == "finished" && rel == ".") break
                    val cleanRel = rel.removePrefix("./")
                    if (cleanRel.isEmpty() || cleanRel.split('/').any { it.isEmpty() || it == ".." || it == "." }) continue
                    val abs = "$rootPath/$cleanRel"
                    when {
                        mode.startsWith('d') -> {
                            dirsScanned++
                            ensureParentChain(abs, treatAsDir = true)
                            maybeReport(cleanRel)
                        }
                        mode.startsWith('-') -> {
                            val bytes = lenStr.toLongOrNull()?.takeIf { it >= 0L } ?: 0L
                            ensureParentChain(abs, treatAsDir = false)
                            addFileSize(abs, bytes)
                            maybeReport(cleanRel)
                        }
                        else -> {
                            ensureParentChain(abs, treatAsDir = false)
                            partialSet.add(abs)
                        }
                    }
                }
            }
            enhancedOk = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ctx.ensureActive()
            android.util.Log.w("StorageTree", "Full tree enhanced scan failed, falling back", e)
            dirChildren.clear()
            dirBytes.clear()
            fileBytes.clear()
            partialSet.clear()
            isDirSet.clear()
            isDirSet.add(rootPath)
            dirsScanned = 0
            filesScanned = 0
            totalBytes = 0L
            warning = "增强扫描受限，已切换普通访问，部分系统目录可能不可见"
        }
    }

    if (!enhancedOk) {
        val stack = ArrayDeque<File>()
        stack.add(resolvedRoot)
        while (stack.isNotEmpty()) {
            ctx.ensureActive()
            val curDir = stack.removeLast()
            val curPath = curDir.path.trimEnd('/')
            dirsScanned++
            dirChildren.getOrPut(curPath) { LinkedHashSet() }
            val list = runCatching { curDir.listFiles() }.getOrNull()
            if (list == null) {
                partialSet.add(curPath)
                continue
            }
            for (child in list) {
                val attr = attributes(child)
                if (attr == null) {
                    partialSet.add(child.path)
                    continue
                }
                val childPath = child.path.trimEnd('/')
                ensureParentChain(childPath, treatAsDir = attr.isDirectory)
                when {
                    attr.isDirectory -> stack.add(child)
                    attr.isRegularFile -> addFileSize(childPath, attr.size())
                    else -> partialSet.add(childPath)
                }
            }
            maybeReport(curPath.removePrefix(rootPath).trimStart('/'))
        }
        if (warning == null && partialSet.isNotEmpty()) {
            warning = "部分目录受限或包含链接，仅统计可读文件"
        }
    }

    maybeReport("", force = true)

    val resultMap = HashMap<String, List<StorageChild>>(dirChildren.size)
    for ((parent, names) in dirChildren) {
        val children = names.map { name ->
            val childPath = "$parent/$name"
            val isDir = childPath in isDirSet
            val size = if (isDir) dirBytes[childPath] ?: 0L else fileBytes[childPath] ?: 0L
            StorageChild(
                path = childPath,
                isDirectory = isDir,
                sizeBytes = size,
                partial = childPath in partialSet,
                pending = false,
            )
        }
        resultMap[parent] = children
    }
    FullTreeResult(resultMap, warning = warning, unreadable = resultMap.isEmpty())
}
