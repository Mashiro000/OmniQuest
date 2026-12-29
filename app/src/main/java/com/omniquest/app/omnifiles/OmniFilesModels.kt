package com.omniquest.app.omnifiles

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable

@Serializable
enum class OmniFileViewMode(val label: String) {
    ICONS("图标"),
    LIST("列表"),
    COLUMNS("分栏")
}

@Serializable
enum class OmniFileSortBy(val label: String) {
    NAME("名称"),
    KIND("种类"),
    DATE("日期"),
    SIZE("大小"),
    TAGS("标签")
}

@Serializable
enum class OmniFileTag(val label: String, val colorArgb: Long) {
    RED("红色", 0xFFFF453AL),
    ORANGE("橙色", 0xFFFF9F0AL),
    YELLOW("黄色", 0xFFFFD60AL),
    GREEN("绿色", 0xFF30D158L),
    BLUE("蓝色", 0xFF0A84FFL);

    val color: Color get() = Color(colorArgb)
}

sealed class OmniFileLocation(val id: String, val title: String) {
    data class PhoneDevice(val deviceId: String,val deviceName: String,val remotePath: String="/sdcard") :
        OmniFileLocation("phone:$deviceId:$remotePath",if(remotePath=="/sdcard") deviceName else remotePath.substringAfterLast('/')) {
        val path get() = PHONE_PREFIX + deviceId + remotePath
    }
    data object Recents : OmniFileLocation("recents", "最近项目")
    data object Screenshots : OmniFileLocation("screenshots", "截图与录屏")
    data object Downloads : OmniFileLocation("downloads", "下载")
    data object AndroidData : OmniFileLocation("android_data", "Android/data")
    data object Obb : OmniFileLocation("obb", "Android/obb")
    data object OnMyQuest : OmniFileLocation("on_my_quest", "我的 Quest")
    data class External(val path: String, val label: String) : OmniFileLocation("ext:$path", label)
    data object Trash : OmniFileLocation("trash", "最近删除")
    data class TagFilter(val tag: OmniFileTag) : OmniFileLocation("tag:${tag.name}", tag.label)
    data class Folder(val path: String, val label: String) : OmniFileLocation("dir:$path", label)
}

data class OmniFileEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val childCount: Int = 0,
    val extension: String = "",
    val kindLabel: String = if (isDirectory) "文件夹" else "文稿",
    val tags: Set<OmniFileTag> = emptySet(),
    val originalPath: String? = null,
    val appPackageName: String? = null,
    val appDisplayName: String? = null,
    val isOrphanAppFolder: Boolean = false
) {
    val isImage: Boolean
        get() = !isDirectory && extension in IMAGE_EXTENSIONS

    val isVideo: Boolean
        get() = !isDirectory && extension in VIDEO_EXTENSIONS

    val isArchive: Boolean
        get() = !isDirectory && extension in ARCHIVE_EXTENSIONS

    val isApkPackage: Boolean
        get() = !isDirectory && extension in APK_EXTENSIONS

    companion object {
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
        val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "avi")
        val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz")
        val APK_EXTENSIONS = setOf("apk", "apks", "apkm", "xapk")
    }
}

data class OmniFileClipboard(
    val paths: List<String>,
    val isMove: Boolean
)

@Serializable
data class OmniFavoriteFolder(
    val path: String,
    val label: String
)

@Serializable
data class OmniFilesConfig(
    val viewMode: OmniFileViewMode = OmniFileViewMode.ICONS,
    val sortBy: OmniFileSortBy = OmniFileSortBy.NAME,
    val sortAscending: Boolean = true,
    val showHidden: Boolean = false,
    val favoritesExpanded: Boolean = true,
    val devicesExpanded: Boolean = true,
    val locationsExpanded: Boolean = true,
    val tagsExpanded: Boolean = true,
    val fileTags: Map<String, Set<String>> = emptyMap(),
    val trashOriginPaths: Map<String, String> = emptyMap(),
    val customFavorites: List<OmniFavoriteFolder> = emptyList()
)

data class OmniStorageSummary(
    val totalBytes: Long = 0L,
    val availableBytes: Long = 0L,
    val usedBytes: Long = 0L
)

enum class OmniTransferOperation(val label: String) {
    COPY("正在复制"),
    MOVE("正在移动"),
    EXTRACT("正在解压"),
    COMPRESS("正在压缩")
}

data class OmniTransferProgress(
    val id: Long,
    val operation: OmniTransferOperation,
    val currentItemName: String,
    val processedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val completedItems: Int = 0,
    val totalItems: Int = 1,
    val bytesPerSecond: Long = 0L,
    val indeterminate: Boolean = false
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (processedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            totalItems > 0 -> (completedItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

enum class OmniConflictAction {
    REPLACE_OR_MERGE,
    KEEP_BOTH,
    SKIP,
    CANCEL
}

data class OmniConflictDecision(
    val action: OmniConflictAction,
    val applyToAll: Boolean = false
)

data class OmniFileConflictRequest(
    val itemName: String,
    val sourcePath: String,
    val targetPath: String,
    val sourceIsDirectory: Boolean,
    val targetIsDirectory: Boolean,
    val sourceSizeBytes: Long = 0L,
    val targetSizeBytes: Long = 0L,
    val sourceModifiedMs: Long = 0L,
    val targetModifiedMs: Long = 0L,
    val remainingCount: Int = 0
) {
    val isFolderMerge: Boolean
        get() = sourceIsDirectory && targetIsDirectory
}

// Virtual paths keep selection, drag-and-drop and clipboard identities distinct from Quest paths.
internal const val PHONE_PREFIX = "/@phone/"
internal fun String.onPhone() = startsWith(PHONE_PREFIX)
internal fun String.phoneId() = removePrefix(PHONE_PREFIX).substringBefore('/')
internal fun String.remotePath() = removePrefix(PHONE_PREFIX + phoneId())
internal fun String.criticalPhoneFolder() = onPhone() && remotePath().lowercase() in setOf(
    "/sdcard/android","/sdcard/dcim","/sdcard/download","/sdcard/pictures","/sdcard/music",
    "/sdcard/movies","/sdcard/documents","/sdcard/alarms","/sdcard/notifications","/sdcard/ringtones")
internal fun OmniFileClipboard.validFor(id: String?) = paths.all { !it.onPhone() || it.phoneId()==id }
internal fun OmniFileClipboard.afterPaste(completed: Set<String>): OmniFileClipboard? =
    if (!isMove) this else copy(paths=paths.filterNot { it in completed }).takeIf { it.paths.isNotEmpty() }
