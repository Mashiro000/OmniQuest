package com.omniquest.app.cleaner

import android.content.Context
import android.app.usage.StorageStatsManager
import android.os.storage.StorageManager
import android.os.Environment
import android.os.StatFs
import androidx.compose.ui.graphics.Color
import com.omniquest.app.shizuku.ShizukuController
import com.omniquest.app.ui.cleaner.AppCleanProfileUi
import com.omniquest.app.ui.cleaner.CleanerUiItem
import com.omniquest.app.ui.cleaner.DuplicateCopyUi
import com.omniquest.app.ui.cleaner.DuplicateGroupUi
import com.omniquest.app.ui.cleaner.GameSpaceUi
import com.omniquest.app.ui.cleaner.LargeFileUi
import com.omniquest.app.ui.cleaner.QuestMediaUi
import com.omniquest.app.ui.cleaner.StorageSliceUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StorageOverviewReport(
    val totalBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val freeBytes: Long = 0L,
    val slices: List<StorageSliceUi> = emptyList(),
    val dirRanks: List<Triple<String, String, Long>> = emptyList(),
    val largeFiles: List<LargeFileUi> = emptyList(),
    val questMedia: List<QuestMediaUi> = emptyList(),
    val duplicateGroups: List<DuplicateGroupUi> = emptyList(),
    val gameSpaces: List<GameSpaceUi> = emptyList(),
    val appProfiles: List<AppCleanProfileUi> = emptyList(),
    val accountNote: String = "",
    val capacityAvailable: Boolean = true,
    val partial: Boolean = false,
    val unreadableDirectories: Int = 0,
    val unreadableFiles: Int = 0,
    val skippedSymlinks: Int = 0,
    val warnings: List<String> = emptyList()
)

/**
 * 真实存储空间分析与专项分析引擎：
 * - 单次去重统计，绝不重复计算同一文件
 * - 大文件管理、重复文件（大小分组 → 头尾采样 → 完整 SHA-256）、Quest 游戏空间、Quest 截图录屏、应用专项画像
 */
internal class CleanerStorageAnalyzer(
    private val context: Context,
    private val shizuku: ShizukuController
) {
    private val imageExt = setOf("jpg", "jpeg", "png", "webp", "heic", "gif")
    private val videoExt = setOf("mp4", "mkv", "mov", "webm", "avi")
    private val apkExt = setOf("apk", "apks", "apkm", "xapk")
    private val archiveExt = setOf("zip", "rar", "7z", "tar", "gz", "obb")

    suspend fun analyzeAll(
        scanItems: List<CleanerUiItem>,
        sdcardOverride: File? = null,
        includeDuplicates: Boolean = false
    ): StorageOverviewReport = withContext(Dispatchers.IO) {
        val sdcard = sdcardOverride ?: Environment.getExternalStorageDirectory()
        val sdcardPath = CleanerSafetyEngine.canonicalizePath(sdcard.absolutePath, sdcard.absolutePath)
        val stat = runCatching { StatFs(sdcard.absolutePath) }.getOrNull()
        val totalBytes = stat?.totalBytes?.takeIf { it > 0L } ?: sdcard.totalSpace
        val capacityAvailable = totalBytes > 0L
        val freeBytes = stat?.availableBytes ?: sdcard.usableSpace
        val usedBytes = if (capacityAvailable) (totalBytes - freeBytes).coerceAtLeast(0L) else 0L
        val warnings = mutableListOf<String>()
        var unreadableDirectories = 0
        var unreadableFiles = 0
        var skippedSymlinks = 0
        var duplicateReadFailures = 0
        if (!capacityAvailable) warnings += "无法读取存储容量信息"

        var imagesBytes = 0L
        var videosBytes = 0L
        var apkBytes = 0L
        var downloadBytes = 0L
        var otherSharedBytes = 0L

        val dirSizes = mutableListOf<Triple<String, String, Long>>()
        val index = VrFileIndex()
        val candidateFilesForDup = mutableListOf<File>()
        val seenFiles = StorageFileDeduplicator()
        val nowMs = System.currentTimeMillis()
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

        val topLevel = sdcard.listFiles()
        if (topLevel == null) {
            unreadableDirectories++
            warnings += "无法列出共享存储顶层目录，统计不完整"
        }
        topLevel?.forEach { top ->
            currentCoroutineContext().ensureActive()
            val topName = top.name
            val topLower = topName.lowercase()
            if (topLower == "android") return@forEach

            var topBytes = 0L
            val isPersonal = CleanerSafetyEngine.isMandatoryProtectedPath(top.absolutePath, sdcardPath)
            val walk = walkFiles(top, seenFiles) { f ->
                val len = f.length()
                if (len <= 0L) return@walkFiles
                topBytes += len
                val ext = f.name.substringAfterLast('.', "").lowercase()
                when {
                    ext in imageExt -> imagesBytes += len
                    ext in videoExt -> videosBytes += len
                    ext in apkExt -> apkBytes += len
                    topLower == "download" -> downloadBytes += len
                    else -> otherSharedBytes += len
                }

                index.add(f.absolutePath, len, f.lastModified())

                // 重复文件候选（仅在用户进入专项工具时收集）
                if (includeDuplicates && !isPersonal && !CleanerSafetyEngine.looksLikeSaveOrModPath(f.path) &&
                    !CleanerSafetyEngine.isRecentlyModified(f.lastModified(), nowMs) && ext != "obb" &&
                    (ext in apkExt || ext in videoExt || ext in imageExt || ext in archiveExt)) {
                    candidateFilesForDup += f
                }
            }
            unreadableDirectories += walk.unreadableDirectories
            unreadableFiles += walk.unreadableFiles
            skippedSymlinks += walk.skippedSymlinks

            if (topBytes > 0L) {
                dirSizes += Triple(
                    top.absolutePath,
                    if (isPersonal) "个人媒体目录（受保护）" else "共享存储目录",
                    topBytes
                )
            }
        }

        // 重复文件 3 阶段校验：大小分组 → 头尾采样 → 完整 SHA-256
        val duplicateGroups = if (includeDuplicates) {
            findDuplicates(candidateFilesForDup, dateFmt) { duplicateReadFailures++ }
        } else emptyList()
        if (duplicateReadFailures > 0) {
            warnings += "有 $duplicateReadFailures 个文件无法读取完整摘要，重复文件结果不完整"
        }

        // 应用与游戏空间分析（结合 PackageManager + Shizuku Android/obb & data）
        val (gameSpaces, appProfiles, gamesTotalBytes, appsTotalBytes, appWarnings, appUnreadable, systemCache) =
            analyzeAppsAndGames(scanItems, sdcardOverride == null)
        warnings += appWarnings
        unreadableDirectories += appUnreadable

        val cacheTotalBytes = appProfiles.sumOf { it.cacheBytes }
        val shellAvailable = sdcardOverride == null && shizuku.status.value.connected
        val users = if (shellAvailable) shizuku.runShell("pm list users").getOrNull()
            ?.lineSequence()?.count { "UserInfo{" in it }?.takeIf { it > 0 } else null
        val snapshot = if (shellAvailable && systemCache == null)
            diskCacheSnapshot(shizuku.runShell("dumpsys diskstats").getOrNull().orEmpty()) else emptyMap()
        val accountNote = listOf(
            users?.let { "系统用户 $it 个" } ?: "用户数未知",
            when {
                systemCache != null -> "系统缓存已含外部缓存，按应用统计"
                snapshot.isNotEmpty() -> "缓存快照 ${snapshot.values.sum() / 1048576} MB（可能过期，未计入）"
                else -> "私有缓存未知"
            },
            "差额可能含系统、OTA、其他用户及不可读数据，无法直接清理"
        ).joinToString(" · ")
        val categories = listOf(
            StorageSliceUi("games", "VR 游戏", gamesTotalBytes, Color(0xFFA78BFA)),
            StorageSliceUi("apps", "常规应用", appsTotalBytes, Color(0xFF38BDF8)),
            StorageSliceUi("videos", "视频与录屏", videosBytes, Color(0xFFFB7185)),
            StorageSliceUi("cache", "已识别缓存", cacheTotalBytes + (systemCache ?: 0L), Color(0xFF4ADE80)),
            StorageSliceUi("apk", "安装包与下载", apkBytes + downloadBytes, Color(0xFFFBBF24)),
            StorageSliceUi("images", "图片与截图", imagesBytes, Color(0xFF34D399)),
            StorageSliceUi("other", "其他共享文件", otherSharedBytes, Color(0xFF64748B))
        )
        val amounts = accountStorage(usedBytes, categories.map { it.bytes })
        if (capacityAvailable && categories.sumOf { it.bytes } > usedBytes)
            warnings += "分类估算超过已用容量，按已用上限截断展示"
        val slices = if (!capacityAvailable) categories else categories.mapIndexed { i, slice ->
            slice.copy(bytes = amounts[i])
        } + StorageSliceUi("system", "幽灵空间", amounts.last(), Color(0xFF94A3B8))

        StorageOverviewReport(
            totalBytes = totalBytes,
            usedBytes = usedBytes,
            freeBytes = freeBytes,
            slices = slices.filter { it.bytes > 0 },
            accountNote = accountNote,
            dirRanks = dirSizes.sortedByDescending { it.third },
            largeFiles = index.largeFiles,
            questMedia = index.questMedia,
            duplicateGroups = duplicateGroups,
            gameSpaces = gameSpaces,
            appProfiles = appProfiles,
            capacityAvailable = capacityAvailable,
            partial = warnings.isNotEmpty() || unreadableDirectories > 0 || unreadableFiles > 0,
            unreadableDirectories = unreadableDirectories,
            unreadableFiles = unreadableFiles,
            skippedSymlinks = skippedSymlinks,
            warnings = warnings.distinct()
        )
    }

    /** 3 阶段精确去重：按大小分组 → 头尾 64KB 快速采样 → 完整 SHA-256 哈希校验。 */
    suspend fun findDuplicates(
        files: List<File>,
        dateFmt: SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()),
        onReadFailure: () -> Unit = {}
    ): List<DuplicateGroupUi> = withContext(Dispatchers.IO) {
        val bySize = files.filter { it.isFile && it.length() > 0 && localIdentity(it) != null }
            .distinctBy { localIdentity(it) }.groupBy { it.length() }.filterValues { it.size >= 2 }
        val groups = mutableListOf<DuplicateGroupUi>()

        for ((size, sameSizeList) in bySize.entries.sortedByDescending { it.key }) {
            currentCoroutineContext().ensureActive()
            // Stage 2: 头尾 64KB 采样
            val bySample = sameSizeList.groupBy {
                currentCoroutineContext().ensureActive()
                quickSampleHash(it).also { hash -> if (hash.isEmpty()) onReadFailure() }
            }.filterKeys { it.isNotEmpty() }.filterValues { it.size >= 2 }
            for ((_, sampleCluster) in bySample) {
                // Stage 3: 完整 SHA-256
                val byFullSha = sampleCluster.groupBy {
                    fullSha256(it).also { hash -> if (hash.isEmpty()) onReadFailure() }
                }.filterKeys { it.isNotEmpty() }.filterValues { it.size >= 2 }
                for ((sha, exactCopies) in byFullSha) {
                    val candidates = exactCopies.distinctBy { localIdentity(it) }.sortedBy { it.lastModified() }
                    if (candidates.size < 2) continue
                    val sorted = listOf(candidates.first()) + candidates.drop(1).filter {
                        byteIdentical(candidates.first(), it)
                    }
                    if (sorted.size < 2) continue
                    val ext = sorted.first().name.substringAfterLast('.', "").lowercase()
                    val typeLabel = when {
                        ext in apkExt -> "重复 APK"
                        ext in videoExt -> "重复视频"
                        ext in imageExt -> "重复图片"
                        ext in archiveExt -> "重复压缩包"
                        else -> "重复文件"
                    }
                    groups += DuplicateGroupUi(
                        id = "dup_$sha",
                        title = sorted.first().name,
                        type = typeLabel,
                        singleSizeBytes = size,
                        sha256Short = "${sha.take(4)}…${sha.takeLast(4)}",
                        copies = sorted.mapIndexed { idx, f ->
                            DuplicateCopyUi(
                                id = java.util.UUID.randomUUID().toString(), identity = localIdentity(f), modifiedMs = f.lastModified(),
                                fileName = f.name,
                                path = f.absolutePath,
                                modifiedText = dateFmt.format(Date(f.lastModified())),
                                isRecommendedKeep = idx == 0
                            )
                        }
                    )
                }
            }
        }
        groups
    }

    private data class AppsAndGamesBundle(
        val games: List<GameSpaceUi>,
        val appProfiles: List<AppCleanProfileUi>,
        val gamesBytes: Long,
        val appsBytes: Long,
        val warnings: List<String> = emptyList(),
        val unreadableDirectories: Int = 0,
        val systemCache: Long? = null
    )

    private suspend fun analyzeAppsAndGames(
        scanItems: List<CleanerUiItem>,
        allowShizuku: Boolean
    ): AppsAndGamesBundle {
        val pm = context.packageManager
        val warnings = mutableListOf<String>()
        var unreadableDirectories = 0
        val installed = runCatching { pm.getInstalledPackages(0) }.getOrElse {
            warnings += "无法读取已安装应用列表，应用占用排行不完整"
            emptyList()
        }
        val obbSizes = HashMap<String, Long>()
        val dataSizes = HashMap<String, Long>()

        if (!allowShizuku) {
            // A caller supplied an isolated directory; there is no Android/obb tree to inspect there.
        } else if (!shizuku.status.value.connected) {
            warnings += "Shizuku 未连接，Android/data 与 Android/obb 未纳入应用占用"
        } else {
            val android = File(Environment.getExternalStorageDirectory(), "Android")
            for ((folder, sizes) in listOf("obb" to obbSizes, "data" to dataSizes)) {
                val result = readTree(File(android, folder), shizuku)
                if (result.unreadable) {
                    unreadableDirectories++
                    warnings += "无法读取 Android/$folder，应用占用统计不完整"
                } else if (!result.warning.isNullOrBlank()) {
                    warnings += "Android/$folder 统计不完整：${result.warning}"
                }
                for (child in result.children) {
                    if (child.isDirectory) sizes[child.name] = child.sizeBytes
                }
            }
        }

        val itemsByPkg = scanItems.filter { it.category.name in setOf("APP_CACHE","QUEST_JUNK") && it.safety.canClean }.groupBy { it.packageName }
        val games = mutableListOf<GameSpaceUi>()
        val profiles = mutableListOf<AppCleanProfileUi>()
        var gamesTotal = 0L
        var appsTotal = 0L

        val now = System.currentTimeMillis()
        val uses = if (allowShizuku) lastGameUses(context, now) else emptyMap()
        val stats = if (allowShizuku) context.getSystemService(StorageStatsManager::class.java) else null
        val uidCounts = installed.groupingBy { it.applicationInfo?.uid }.eachCount()
        var systemCache: Long? = null
        installed.forEach { info ->
            currentCoroutineContext().ensureActive()
            val appInfo = info.applicationInfo ?: return@forEach
            val isSystem = (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
            val pkg = info.packageName
            val apkSize = (listOfNotNull(appInfo.sourceDir) + appInfo.splitSourceDirs.orEmpty().toList())
                .distinct().sumOf { path -> runCatching { File(path).length() }.getOrDefault(0L) }
            val obb = obbSizes[pkg] ?: 0L
            val data = dataSizes[pkg] ?: 0L
            val pkgItems = itemsByPkg[pkg].orEmpty()
            val cache = pkgItems.sumOf { it.sizeBytes }
            val measured = if (!isSystem && uidCounts[appInfo.uid] == 1) runCatching {
                stats?.queryStatsForUid(StorageManager.UUID_DEFAULT, appInfo.uid)
            }.getOrNull() else null
            // Android includes OBB in appBytes and cache in dataBytes. Keep file estimates
            // as fallback only, and split the measured cache from the package exactly once.
            val code = measured?.appBytes?.coerceAtLeast(obb)?.minus(obb) ?: apkSize
            val appData = maxOf(measured?.dataBytes ?: data, cache)
            val total = code + obb + appData
            val extraCache = ((measured?.cacheBytes ?: 0L).coerceAtMost(appData) - cache).coerceAtLeast(0)
            if (measured != null) systemCache = (systemCache ?: 0L) + extraCache
            val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(pkg)

            val isGame = (appInfo.category == android.content.pm.ApplicationInfo.CATEGORY_GAME) || obb > 100L * 1024L * 1024L
            if (!isSystem) {
                if (isGame) {
                    gamesTotal += total - cache - extraCache
                    games += GameSpaceUi(
                        id = "game_$pkg",
                        name = label,
                        packageName = pkg,
                        apkBytes = code,
                        obbBytes = obb,
                        dataBytes = appData - cache,
                        cacheBytes = cache,
                        cleanableBytes = pkgItems.filter { it.safety.defaultSelected }.sumOf { it.sizeBytes },
                        lastPlayed = when {
                            idleLargeGame(total, uses[pkg], now) -> "闲置超过 60 天 · 卸载前请确认 Meta 云存档"
                            else -> uses[pkg]?.takeIf { it > 0 }?.let {
                                "最近启动 " + SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it))
                            } ?: "最近启动未知"
                        },
                        hasModsOrSaves = data > 0L || obb > 0L
                    )
                } else {
                    appsTotal += total - cache - extraCache
                }
            }

            if (cache > 0L || (!isSystem && total > 50L * 1024L * 1024L)) {
                profiles += AppCleanProfileUi(
                    appName = label,
                    packageName = pkg,
                    totalBytes = total,
                    cacheBytes = cache,
                    junkBytes = cache,
                    residueNote = if (cache > 0L) "可复核 ${pkgItems.size} 项缓存/残留" else "当前无明显可清理缓存",
                    items = pkgItems
                )
            }
        }

        return AppsAndGamesBundle(
            games = games.sortedByDescending { it.totalBytes },
            appProfiles = profiles.sortedByDescending { it.junkBytes },
            gamesBytes = gamesTotal,
            appsBytes = appsTotal,
            warnings = warnings,
            unreadableDirectories = unreadableDirectories,
            systemCache = systemCache
        )
    }

    private data class WalkStats(
        val unreadableDirectories: Int = 0,
        val unreadableFiles: Int = 0,
        val skippedSymlinks: Int = 0
    )

    private suspend fun walkFiles(dir: File, seenFiles: StorageFileDeduplicator, onFile: (File) -> Unit): WalkStats {
        val pending = ArrayDeque<File>()
        pending.add(dir)
        val ctx = currentCoroutineContext()
        var unreadableDirectories = 0
        var unreadableFiles = 0
        var skippedSymlinks = 0
        while (pending.isNotEmpty()) {
            ctx.ensureActive()
            val next = pending.removeLast()
            val canonical = try {
                next.canonicalFile
            } catch (_: java.io.IOException) {
                unreadableDirectories++
                continue
            } catch (_: SecurityException) {
                unreadableDirectories++
                continue
            }
            if (canonical != next) {
                skippedSymlinks++
                continue
            }
            if (next.isFile) {
                if (!next.canRead()) {
                    unreadableFiles++
                } else {
                    if (seenFiles.accept(next)) onFile(next)
                }
            } else {
                val children = next.listFiles()
                if (children == null) unreadableDirectories++ else pending.addAll(children)
            }
        }
        return WalkStats(unreadableDirectories, unreadableFiles, skippedSymlinks)
    }

    private fun quickSampleHash(file: File): String = runCatching {
        val len = file.length()
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        RandomAccessFile(file, "r").use { raf ->
            val head = minOf(len, buf.size.toLong()).toInt()
            raf.readFully(buf, 0, head)
            md.update(buf, 0, head)
            val tail = minOf(len - head, buf.size.toLong()).toInt()
            if (tail > 0) {
                raf.seek(len - tail)
                raf.readFully(buf, 0, tail)
                md.update(buf, 0, tail)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    internal suspend fun fullSha256(file: File): String = try {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { ins ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: java.io.IOException) { "" } catch (_: SecurityException) { "" }


}

internal fun mediaAgeBucket(ageMs: Long): String = when {
    ageMs < 0 -> "日期异常"
    ageMs <= 7L * 86400000 -> "近 7 天"
    ageMs <= 30L * 86400000 -> "近 30 天"
    ageMs <= 90L * 86400000 -> "近 90 天"
    else -> "90 天以前"
}

internal suspend fun byteIdentical(first: File, second: File): Boolean {
    val length = first.length()
    if (length <= 0 || second.length() != length) return false
    return try {
        val a = ByteArray(65536)
        val b = ByteArray(65536)
        RandomAccessFile(first, "r").use { left ->
            RandomAccessFile(second, "r").use { right ->
                var remaining = length
                while (remaining > 0) {
                    currentCoroutineContext().ensureActive()
                    val size = minOf(remaining, a.size.toLong()).toInt()
                    left.readFully(a, 0, size)
                    right.readFully(b, 0, size)
                    if (!a.contentEquals(b)) return false
                    remaining -= size
                }
                left.length() == length && right.length() == length
            }
        }
    } catch (_: java.io.IOException) { false } catch (_: SecurityException) { false }
}

internal fun storageFileIdentityKey(file: File): String? = try {
    java.nio.file.Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java)
        .fileKey()?.toString()?.takeIf { it.isNotBlank() }
} catch (_: Exception) { null }

internal class StorageFileDeduplicator {
    private val seenKeys = mutableSetOf<String>()

    fun accept(file: File): Boolean {
        val key = storageFileIdentityKey(file) ?: return true
        return seenKeys.add(key)
    }
}
