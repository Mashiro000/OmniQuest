package com.omniquest.app.cleaner

data class ScanCoverage(
    val cacheFiles: Int = 0,
    val cacheBytes: Long = 0,
    val recentFiles: Int = 0,
    val recentBytes: Long = 0,
    val directories: Int = 0,
    val unreadable: Int = 0,
    val protectedItems: Int = 0,
    val retentionHours: Int = 24,
    val ignored: Int = 0,
    val unmatched: Int = 0,
    val duplicates: Int = 0,
    val sharedBytes: Long = 0,
    val skippedDirectories: Int = 0,
    val recentSharedFiles: Int = 0,
    val recentSharedBytes: Long = 0,
    val inventory: StorageInventory? = null,
    /** v2：所有文件级 / 目录级判定的只读聚合，驱动“已保护与扫描范围”和零结果说明。 */
    val aggregate: ClassificationAggregate? = null,
    val totalFiles: Int = 0,
    val totalBytes: Long = 0
)

internal class CoverageCounter(private val hours: Int = 24) {
    private val seen = HashSet<String>()
    var directories = 0
    var unreadable = 0
    var protectedItems = 0
    var ignored = 0
    var unmatched = 0
    var duplicates = 0
    var sharedBytes = 0L
    var skippedDirectories = 0
    private var bytes = 0L
    private var recent = 0
    private var recentBytes = 0L
    private var recentShared = 0
    private var recentSharedBytes = 0L

    fun eligible(path: String, size: Long, age: Long): Boolean {
        if (size < 0) { unreadable++; return false }
        if (!seen.add(path)) { duplicates++; return false }
        bytes += size
        if (age >= hours * 3600000L) return true
        recent++
        recentBytes += size
        return false
    }

    fun noteRecentShared(size: Long) { recentShared++; recentSharedBytes += size }

    val files get() = seen.size
    fun snapshot() = ScanCoverage(files, bytes, recent, recentBytes, directories, unreadable, protectedItems, hours,
        ignored, unmatched, duplicates, sharedBytes, skippedDirectories, recentShared, recentSharedBytes)
}

// Read-only census of directory entries. Never use path hints as deletion permissions.
data class StorageInventory(
    val files: Int = 0,
    val directories: Int = 0,
    val androidFiles: Int = 0,
    val hiddenFiles: Int = 0,
    val cacheHints: Int = 0,
    val cacheHintBytes: Long = 0,
    val partialRoots: List<String> = emptyList()
)

internal class InventoryCounter(private val progress: (Int, Int) -> Unit = { _, _ -> }) {
    private var files = 0
    private var directories = 0
    private var androidFiles = 0
    private var hidden = 0
    private var hints = 0
    private var bytes = 0L
    private val cacheNames = setOf("cache", "caches", "code_cache", ".cache", ".thumbnails", "thumbnails", "image_cache", "webviewcache", "shadercache")

    fun reset() {
        files = 0
        directories = 0
        androidFiles = 0
        hidden = 0
        hints = 0
        bytes = 0L
    }

    fun visit(path: String, directory: Boolean, size: Long) {
        if (directory) {
            directories++
        } else {
            files++
            if (path.startsWith("Android/", true)) androidFiles++
            if (path.startsWith('.') || "/." in path) hidden++
            val parents = path.substringBeforeLast('/', "").split('/')
            val standard = parents.size >= 4 && parents[0] == "Android" && parents[1] == "data" &&
                (parents[3] == "cache" || parents[3] == "code_cache")
            if (!standard && parents.any { it.lowercase() in cacheNames }) {
                hints++
                bytes += size
            }
        }
        if ((files + directories) % 256 == 0) progress(files, directories)
    }

    fun snapshot(partial: List<String>) = StorageInventory(files, directories, androidFiles, hidden, hints, bytes, partial)
}
