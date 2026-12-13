package com.omniquest.app.accessibility

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 无障碍管理器日志持久化与实时流（保留最近 3 天，按日分文件，缩短完整组件名便于阅读）。
 */
internal class AccessibilityLogStore(private val context: Context) {
    private val lock = Any()
    private val seq = AtomicLong(1L)
    private val fileDateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val displayDateFmt = SimpleDateFormat("M月d日", Locale.getDefault())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val _logs = MutableStateFlow<List<AccessibilityLogItem>>(emptyList())
    val logs: StateFlow<List<AccessibilityLogItem>> = _logs.asStateFlow()

    init {
        reloadFromDisk()
    }

    fun log(category: String, message: String, level: AccessibilityLogLevel = AccessibilityLogLevel.INFO) {
        val now = System.currentTimeMillis()
        val shortMsg = shortenComponents(message)
        val timeText = synchronized(lock) { timeFmt.format(Date(now)) }
        val dateLabel = synchronized(lock) { displayDateFmt.format(Date(now)) }
        val fileDate = synchronized(lock) { fileDateFmt.format(Date(now)) }

        val item = AccessibilityLogItem(
            id = seq.getAndIncrement(),
            timestampMs = now,
            timeText = timeText,
            dateLabel = dateLabel,
            category = category,
            message = shortMsg,
            level = level
        )

        Log.d(TAG, "[$category] $shortMsg")

        synchronized(lock) {
            runCatching {
                val dir = logDir()
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, "$fileDate.log")
                val line = "$now|${level.name}|$category|$shortMsg\n"
                file.appendText(line, Charsets.UTF_8)
                pruneOldFiles(dir)
            }
            val current = _logs.value
            val updated = if (current.size >= MAX_MEMORY_ENTRIES) {
                current.drop(current.size - MAX_MEMORY_ENTRIES + 1) + item
            } else {
                current + item
            }
            _logs.value = updated
        }
    }

    fun reloadFromDisk() {
        synchronized(lock) {
            val dir = logDir()
            if (!dir.exists()) {
                _logs.value = emptyList()
                return
            }
            val loaded = ArrayList<AccessibilityLogItem>()
            for (daysAgo in (MAX_LOG_DAYS - 1) downTo 0) {
                val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
                val fileDate = fileDateFmt.format(cal.time)
                val file = File(dir, "$fileDate.log")
                if (!file.exists()) continue
                runCatching {
                    file.readLines(Charsets.UTF_8).forEach { line ->
                        parseLine(line)?.let(loaded::add)
                    }
                }
            }
            _logs.value = loaded.takeLast(MAX_MEMORY_ENTRIES)
        }
    }

    fun clear() {
        synchronized(lock) {
            runCatching {
                logDir().listFiles()?.forEach { it.delete() }
            }
            _logs.value = emptyList()
        }
    }

    fun exportPlainText(): String {
        val snapshot = _logs.value
        if (snapshot.isEmpty()) return ""
        val sb = StringBuilder()
        var lastDate = ""
        snapshot.forEach { item ->
            if (item.dateLabel != lastDate) {
                lastDate = item.dateLabel
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append("──── ").append(lastDate).append(" ────\n")
            }
            sb.append(item.timeText)
                .append("  [")
                .append(item.category)
                .append("] ")
                .append(item.message)
                .append('\n')
        }
        return sb.toString()
    }

    private fun parseLine(line: String): AccessibilityLogItem? {
        if (line.isBlank()) return null
        val parts = line.split('|', limit = 4)
        if (parts.size < 4) return null
        val ts = parts[0].toLongOrNull() ?: return null
        val level = runCatching { AccessibilityLogLevel.valueOf(parts[1]) }
            .getOrDefault(AccessibilityLogLevel.INFO)
        val category = parts[2]
        val msg = parts[3]
        return AccessibilityLogItem(
            id = seq.getAndIncrement(),
            timestampMs = ts,
            timeText = timeFmt.format(Date(ts)),
            dateLabel = displayDateFmt.format(Date(ts)),
            category = category,
            message = msg,
            level = level
        )
    }

    private fun logDir(): File = File(context.filesDir, "accessibility_manager_logs")

    private fun pruneOldFiles(dir: File) {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -MAX_LOG_DAYS) }
        val cutoff = fileDateFmt.format(cal.time) + ".log"
        dir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".log") && file.name < cutoff) {
                file.delete()
            }
        }
    }

    private fun shortenComponents(text: String): String {
        if (!text.contains('/')) return text
        return FULL_COMPONENT_REGEX.replace(text) { m ->
            val pkg = m.groupValues[1]
            val cls = m.groupValues[2]
            val lastDot = cls.lastIndexOf('.')
            if (lastDot >= 0) "$pkg/.${cls.substring(lastDot + 1)}" else "$pkg/$cls"
        }
    }

    companion object {
        private const val TAG = "OmniA11yMgr"
        private const val MAX_LOG_DAYS = 3
        private const val MAX_MEMORY_ENTRIES = 600
        private val FULL_COMPONENT_REGEX = Regex(
            "([a-zA-Z_][a-zA-Z0-9_]*(?:\\.[a-zA-Z_][a-zA-Z0-9_]*)+)/([a-zA-Z_][a-zA-Z0-9_]*(?:\\.[a-zA-Z_][a-zA-Z0-9_\$]*)+)"
        )
    }
}
