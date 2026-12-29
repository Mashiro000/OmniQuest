package com.omniquest.app.cleaner

import android.content.Context
import com.omniquest.app.ui.cleaner.CleanHistoryUi
import com.omniquest.app.ui.cleaner.CleanerSettingsUi
import com.omniquest.app.ui.cleaner.IgnoreEntryUi
import com.omniquest.app.ui.cleaner.TrashEntryUi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 清理历史、用户忽略名单、可选回收站元数据与自动化设置的本地持久化存储。
 */
class CleanerHistoryStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val rootDir = File(context.filesDir, "cleaner_store").apply { mkdirs() }
    val trashStorageDir = File(context.filesDir, "cleaner_trash_bin").apply { mkdirs() }

    private val historyFile = File(rootDir, "history.json")
    private val ignoreFile = File(rootDir, "ignore.json")
    private val trashMetaFile = File(rootDir, "trash_meta.json")
    private val settingsFile = File(rootDir, "settings.json")

    @Serializable
    data class PersistedHistory(
        val id: String,
        val timestamp: String,
        val deletedCount: Int,
        val deletedBytes: Long,
        val freeSpaceDeltaBytes: Long,
        val categories: List<String>,
        val appsAffected: Int,
        val skippedCount: Int,
        val failedCount: Int,
        val failureReason: String? = null
    )

    @Serializable
    data class PersistedIgnore(
        val id: String,
        val scopeType: String,
        val targetName: String,
        val targetPathOrId: String,
        val addedAt: String
    )

    @Serializable
    data class PersistedTrash(
        val id: String,
        val name: String,
        val originalPath: String,
        val storedPath: String,
        val sizeBytes: Long,
        val deletedAtMs: Long,
        val retentionDays: Int
    )

    @Serializable
    data class PersistedSettings(
        val scheduledScanEnabled: Boolean = false,
        val scanIntervalIndex: Int = 1,
        val lowSpaceAlertEnabled: Boolean = true,
        val lowSpaceThresholdGb: Float = 10f,
        val junkThresholdAlertEnabled: Boolean = true,
        val junkThresholdGb: Float = 2f,
        val autoUpdateRulesEnabled: Boolean = true,
        val autoAiAnalyzeEnabled: Boolean = false,
        val autoSafeCacheMaintenance: Boolean = false,
        val vrGamingDndEnabled: Boolean = true,
        val useRecycleBin: Boolean = false,
        val trashRetentionIndex: Int = 1,
        val cacheRetentionHours: Int = 0,
        val logRetentionIndex: Int = 1
    )

    fun loadHistory(): List<CleanHistoryUi> = runCatching {
        if (!historyFile.exists()) return emptyList()
        json.decodeFromString<List<PersistedHistory>>(historyFile.readText()).map {
            CleanHistoryUi(
                id = it.id,
                timestamp = it.timestamp,
                deletedCount = it.deletedCount,
                deletedBytes = it.deletedBytes,
                freeSpaceDeltaBytes = it.freeSpaceDeltaBytes,
                categories = it.categories,
                appsAffected = it.appsAffected,
                skippedCount = it.skippedCount,
                failedCount = it.failedCount,
                failureReason = it.failureReason
            )
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun appendHistory(record: CleanHistoryUi) {
        val current = if (!historyFile.exists()) emptyList()
        else json.decodeFromString<List<PersistedHistory>>(historyFile.readText())
        val updated = (listOf(
            PersistedHistory(
                id = record.id,
                timestamp = record.timestamp,
                deletedCount = record.deletedCount,
                deletedBytes = record.deletedBytes,
                freeSpaceDeltaBytes = record.freeSpaceDeltaBytes,
                categories = record.categories,
                appsAffected = record.appsAffected,
                skippedCount = record.skippedCount,
                failedCount = record.failedCount,
                failureReason = record.failureReason
            )
        ) + current.filterNot { it.id == record.id }).take(100)
        writeCleanerIndex(historyFile, json.encodeToString(updated))
    }

    fun loadIgnoreEntries(): List<IgnoreEntryUi> = runCatching { checkedIgnoreEntries() }
        .getOrElse { CleanerSafetyEngine.builtInMandatoryProtections() }

    @Synchronized
    internal fun checkedIgnoreEntries(): List<IgnoreEntryUi> {
        val userEntries = run {
            if (!ignoreFile.exists()) emptyList()
            else json.decodeFromString<List<PersistedIgnore>>(ignoreFile.readText()).map {
                IgnoreEntryUi(
                    id = it.id,
                    scopeType = it.scopeType,
                    targetName = it.targetName,
                    targetPathOrId = it.targetPathOrId,
                    isBuiltInMandatory = false,
                    addedAt = it.addedAt
                )
            }
        }
        return CleanerSafetyEngine.builtInMandatoryProtections() + userEntries
    }

    @Synchronized
    fun addIgnore(scopeType: String, targetName: String, targetPathOrId: String): List<IgnoreEntryUi> {
        val current = runCatching {
            if (!ignoreFile.exists()) emptyList()
            else json.decodeFromString<List<PersistedIgnore>>(ignoreFile.readText())
        }.getOrElse { return loadIgnoreEntries() }
        if (current.none { it.scopeType == scopeType && it.targetPathOrId == targetPathOrId }) {
            val nowText = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val next = listOf(
                PersistedIgnore(
                    id = "ig_${UUID.randomUUID().toString().take(8)}",
                    scopeType = scopeType,
                    targetName = targetName,
                    targetPathOrId = targetPathOrId,
                    addedAt = nowText
                )
            ) + current
            runCatching { writeCleanerIndex(ignoreFile, json.encodeToString(next)) }
        }
        return loadIgnoreEntries()
    }

    @Synchronized
    fun removeIgnore(id: String): List<IgnoreEntryUi> {
        val current = runCatching {
            if (!ignoreFile.exists()) emptyList()
            else json.decodeFromString<List<PersistedIgnore>>(ignoreFile.readText())
        }.getOrElse { return loadIgnoreEntries() }
        val next = current.filterNot { it.id == id }
        runCatching { writeCleanerIndex(ignoreFile, json.encodeToString(next)) }
        return loadIgnoreEntries()
    }

    @Synchronized
    fun loadTrashEntries(): List<TrashEntryUi> {
        val now = System.currentTimeMillis()
        val raw = runCatching { loadRawTrash() }.getOrDefault(emptyList()).filter { validTrashCopy(it) }
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        return raw.map { t ->
            val elapsedDays = ((now - t.deletedAtMs) / (24L * 3600L * 1000L)).toInt().coerceAtLeast(0)
            val remaining = (t.retentionDays - elapsedDays).coerceAtLeast(0)
            TrashEntryUi(
                id = t.id,
                name = t.name,
                originalPath = t.originalPath,
                sizeBytes = t.sizeBytes,
                deletedAt = fmt.format(Date(t.deletedAtMs)),
                expiresInDays = remaining
            )
        }
    }

    // CREATE_NEW avoids overwriting a new download when restoring an older copy.
    private fun copyExclusive(source: File, target: File) {
        require(source.isFile && source.canonicalFile == source && target.canonicalFile == target)
        val before = localIdentity(source) ?: error("无法验证源文件")
        val size = source.length()
        val modified = source.lastModified()
        val output = java.nio.channels.FileChannel.open(target.toPath(), java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.StandardOpenOption.CREATE_NEW)
        val created = localIdentity(target)
        try {
            output.use { channel ->
                check(created != null)
                source.inputStream().use { it.copyTo(java.nio.channels.Channels.newOutputStream(channel)) }
                channel.force(true)
            }
            check(localIdentity(target) == created && target.length() == size && source.length() == size && source.lastModified() == modified &&
                localIdentity(source) == before) { "复制期间源文件变化" }
        } catch (e: Exception) {
            if (created != null && localIdentity(target) == created) target.delete()
            throw e
        }
    }

    @Synchronized
    fun moveFileToTrash(source: File, retentionDays: Int): Result<PersistedTrash> =
        moveChecked(source, retentionDays) { true }

    @Synchronized
    internal fun moveChecked(source: File, retentionDays: Int, allowed: () -> Boolean): Result<PersistedTrash> = runCatching {
        val id = "tr_${UUID.randomUUID()}"
        val dest = File(trashStorageDir, id)
        val old = loadRawTrash()
        val entry = PersistedTrash(id,source.name,source.path,dest.path,source.length(),System.currentTimeMillis(),retentionDays)
        val identity = localIdentity(source)
        val modified = source.lastModified()
        check(identity != null && allowed()) { "目标已变化" }
        // Commit the index before copying. A partial copy is never offered for restore.
        saveRawTrash(listOf(entry) + old)
        try {
            copyExclusive(source,dest)
            check(localIdentity(source) == identity && source.lastModified() == modified &&
                source.length() == entry.sizeBytes && allowed() && source.delete()) { "原文件未移除" }
        } catch (e: Exception) {
            if (!dest.exists() || (localIdentity(source) == identity && dest.delete())) {
                runCatching { saveRawTrash(old) }
            }
            throw e
        }
        entry
    }

    @Synchronized
    fun restoreFromTrash(id: String, root: File = android.os.Environment.getExternalStorageDirectory()): Result<String> = runCatching {
        val all = loadRawTrash()
        val entry = all.firstOrNull { it.id == id } ?: error("回收站记录不存在")
        val stored = File(entry.storedPath)
        val target = File(entry.originalPath)
        require(validTrashCopy(entry)) { "回收站副本缺失或不完整" }
        check(!target.exists()) { "原路径已有同名文件，已保留两个副本" }
        require(target.canonicalFile == target && (target.path.startsWith(root.path+"/") ||
            target.path.startsWith(context.cacheDir.canonicalPath + "/")))
        target.parentFile?.mkdirs()
        check(target.canonicalFile == target)
        copyExclusive(stored,target)
        check(stored.delete()) { "已恢复，回收站副本未移除" }
        saveRawTrash(all.filterNot { it.id == id })
        entry.name
    }

    @Synchronized
    fun emptyTrash(): Long {
        val before = trashStorageDir.usableSpace
        val remaining = loadRawTrash().filter { entry ->
            val f = File(entry.storedPath)
            f.exists() && (!validTrashCopy(entry) || !f.delete())
        }
        saveRawTrash(remaining)
        return (trashStorageDir.usableSpace-before).coerceAtLeast(0L)
    }

    fun loadSettings(): CleanerSettingsUi = runCatching {
        if (!settingsFile.exists()) return CleanerSettingsUi()
        val p = json.decodeFromString<PersistedSettings>(settingsFile.readText())
        CleanerSettingsUi(
            scheduledScanEnabled = p.scheduledScanEnabled,
            scanIntervalIndex = p.scanIntervalIndex,
            lowSpaceAlertEnabled = p.lowSpaceAlertEnabled,
            lowSpaceThresholdGb = p.lowSpaceThresholdGb,
            junkThresholdAlertEnabled = p.junkThresholdAlertEnabled,
            junkThresholdGb = p.junkThresholdGb,
            autoUpdateRulesEnabled = p.autoUpdateRulesEnabled,
            autoAiAnalyzeEnabled = p.autoAiAnalyzeEnabled,
            autoSafeCacheMaintenance = p.autoSafeCacheMaintenance,
            vrGamingDndEnabled = p.vrGamingDndEnabled,
            useRecycleBin = p.useRecycleBin,
            trashRetentionIndex = p.trashRetentionIndex,
            cacheRetentionHours = p.cacheRetentionHours,
            logRetentionIndex = p.logRetentionIndex
        )
    }.getOrDefault(CleanerSettingsUi())

    fun saveSettings(s: CleanerSettingsUi) {
        val p = PersistedSettings(
            scheduledScanEnabled = s.scheduledScanEnabled,
            scanIntervalIndex = s.scanIntervalIndex,
            lowSpaceAlertEnabled = s.lowSpaceAlertEnabled,
            lowSpaceThresholdGb = s.lowSpaceThresholdGb,
            junkThresholdAlertEnabled = s.junkThresholdAlertEnabled,
            junkThresholdGb = s.junkThresholdGb,
            autoUpdateRulesEnabled = s.autoUpdateRulesEnabled,
            autoAiAnalyzeEnabled = s.autoAiAnalyzeEnabled,
            autoSafeCacheMaintenance = s.autoSafeCacheMaintenance,
            vrGamingDndEnabled = s.vrGamingDndEnabled,
            useRecycleBin = s.useRecycleBin,
            trashRetentionIndex = s.trashRetentionIndex,
            cacheRetentionHours = s.cacheRetentionHours,
            logRetentionIndex = s.logRetentionIndex
        )
        runCatching { writeCleanerIndex(settingsFile, json.encodeToString(p)) }
    }

    private fun validTrashCopy(entry: PersistedTrash): Boolean {
        val f = File(entry.storedPath)
        return f.parentFile == trashStorageDir && f.name == entry.id && f.isFile &&
            f.length() == entry.sizeBytes && localIdentity(f) != null
    }

    private fun loadRawTrash(): List<PersistedTrash> =
        if (!trashMetaFile.exists()) emptyList()
        else json.decodeFromString<List<PersistedTrash>>(trashMetaFile.readText())

    private fun saveRawTrash(list: List<PersistedTrash>) =
        writeCleanerIndex(trashMetaFile, json.encodeToString(list))
}

internal fun writeCleanerIndex(file: File, content: String) {
    val temp = File.createTempFile(".${file.name}.", ".pending", file.parentFile)
    try {
        temp.outputStream().use {
            it.write(content.toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
        java.nio.file.Files.move(temp.toPath(), file.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}
