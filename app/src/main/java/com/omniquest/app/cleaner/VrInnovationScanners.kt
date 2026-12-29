package com.omniquest.app.cleaner

import android.app.usage.UsageStatsManager
import android.content.Context
import android.media.MediaMetadataRetriever
import com.omniquest.app.ui.cleaner.LargeFileUi
import com.omniquest.app.ui.cleaner.QuestMediaUi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun shortRecording(durationMs: Long?) = durationMs != null && durationMs in 1L..4999L

internal fun idleLargeGame(bytes: Long, lastUsed: Long?, now: Long) =
    bytes > 2L * 1024 * 1024 * 1024 && lastUsed != null && lastUsed > 0 && now - lastUsed > 60L * 86400000

internal fun lastGameUses(context: Context, now: Long): Map<String, Long> = runCatching {
    context.getSystemService(UsageStatsManager::class.java)
        ?.queryAndAggregateUsageStats(now - 365L * 86400000, now)
        ?.mapValues { it.value.lastTimeUsed }.orEmpty()
}.getOrDefault(emptyMap())

internal data class Recording(val durationMs: Long, val details: String)

internal fun recording(file: File): Recording? = runCatching {
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(file.absolutePath)
        fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull()?.takeIf { it > 0 }
        val ms = number(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: return null
        val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val size = if (w != null && h != null) "${w}×$h" else "录屏"
        Recording(ms, "$size · 约 %.1f Mbps".format(file.length() * 0.008 / ms))
    } finally {
        reader.release()
    }
}.getOrNull()

/** Keep paths and stat values only. Codec inspection runs on demand outside unified scan. */
class VrFileIndex internal constructor() {
    private val large = linkedMapOf<String, LargeFileUi>()
    private val media = linkedMapOf<String, QuestMediaUi>()
    private val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    private val now = System.currentTimeMillis()
    val largeFiles get() = large.values.sortedByDescending { it.sizeBytes }
    val questMedia get() = media.values.sortedByDescending { it.sizeBytes }

    internal fun withoutPaths(paths: Set<String>): VrFileIndex = VrFileIndex().also { next ->
        next.large.putAll(large.filterKeys { it !in paths })
        next.media.putAll(media.filterKeys { it !in paths })
    }

    internal fun add(path: String, size: Long, modifiedMs: Long) {
        if (size <= 0) return
        val file = File(path)
        val ext = file.extension.lowercase()
        val video = ext in videos
        val personal = (video || ext in images) && mediaDir.containsMatchIn(path)
        if (!personal && size < 50L * 1024 * 1024) return
        val stamp = date.format(Date(modifiedMs))
        if (personal) media[path] = QuestMediaUi("qm_$path", file.name, path, video, null,
            if (video) "Quest 录屏" else "Quest 截图", size, stamp, mediaAgeBucket(now - modifiedMs))
        if (size >= 50L * 1024 * 1024) {
            val category = when (ext) {
                in videos -> "视频"
                "apk", "xapk", "apks", "apkm" -> "安装包"
                "obb", "pak", "bundle" -> "游戏资源"
                "zip", "rar", "7z", "tar", "gz" -> "压缩包"
                else -> "其他"
            }
            large[path] = LargeFileUi("lf_$path", file.name, path, size, category,
                file.parentFile?.name.orEmpty(), stamp, "只读分析")
        }
    }

    private companion object {
        val videos = setOf("mp4", "mkv", "mov", "webm", "avi")
        val images = setOf("jpg", "jpeg", "png", "webp", "heic", "gif")
        val mediaDir = Regex("/(Oculus|Recordings|Screenshots|ScreenRecordings|VideoShots|Screen Recordings)/", RegexOption.IGNORE_CASE)
    }
}

internal fun QuestMediaUi.inspectRecording(): QuestMediaUi {
    if (!isVideo) return this
    val clip = recording(File(path)) ?: return this
    val sec = clip.durationMs / 1000
    return copy(durationText = "%02d:%02d".format(sec / 60, sec % 60),
        resolution = clip.details, shortClip = shortRecording(clip.durationMs))
}

internal fun accountStorage(used: Long, categories: List<Long>): List<Long> {
    var left = used.coerceAtLeast(0)
    return categories.map { bytes ->
        bytes.coerceIn(0, left).also { left -= it }
    } + left
}
