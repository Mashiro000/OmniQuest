package com.omniquest.core.system

import com.omniquest.core.database.DownloadRecordEntity
import com.omniquest.core.database.OmniDatabase
import com.omniquest.core.model.DownloadStatus
import com.omniquest.core.model.DownloadTaskItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadManagerService(
    private val httpClient: OkHttpClient,
    private val db: OmniDatabase,
    private val installer: AppInventoryAndInstallerService,
    private val archiveService: ArchiveService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningJobs = ConcurrentHashMap<String, Job>()

    private val _tasks = MutableStateFlow<List<DownloadTaskItem>>(emptyList())
    val tasks: StateFlow<List<DownloadTaskItem>> = _tasks.asStateFlow()

    private val updates = Channel<DownloadTaskItem>(Channel.UNLIMITED)

    init {
        scope.launch {
            val previous = db.downloadRecordDao().observeAll().first().map { item ->
                val saved = runCatching { DownloadStatus.valueOf(item.status) }.getOrDefault(DownloadStatus.FAILED)
                DownloadTaskItem(
                    id = item.id,
                    title = item.title,
                    url = item.url,
                    destinationPath = item.destinationPath,
                    priority = item.priority,
                    downloadedBytes = item.downloadedBytes,
                    totalBytes = item.totalBytes,
                    status = if (saved in setOf(DownloadStatus.RUNNING, DownloadStatus.QUEUED)) DownloadStatus.PAUSED else saved,
                    autoExtract = item.autoExtract,
                    autoInstall = item.autoInstall,
                    expectedSha256 = item.expectedSha256,
                    errorMessage = item.errorMessage,
                    createdAtMs = item.createdAtMs
                )
            }
            synchronized(this@DownloadManagerService) {
                _tasks.value = (_tasks.value + previous).distinctBy { it.id }
            }
            for (task in updates) persist(task)
        }
    }

    @Volatile
    var speedLimitBytesPerSec: Long = 0L // 0 = unlimited

    @Synchronized
    fun enqueue(
        url: String,
        destDir: File,
        title: String? = null,
        priority: Int = 0,
        autoExtract: Boolean = false,
        autoInstall: Boolean = false,
        expectedSha256: String? = null
    ): DownloadTaskItem {
        val parsed = requireNotNull(url.toHttpUrlOrNull()) { "下载地址必须是 HTTP 或 HTTPS URL" }
        require(expectedSha256 == null || expectedSha256.matches(Regex("[a-fA-F0-9]{64}"))) {
            "SHA-256 必须是 64 位十六进制字符串"
        }
        check(destDir.isDirectory || destDir.mkdirs()) { "无法创建下载目录" }
        val fileName = title?.takeIf(String::isNotBlank)
            ?: parsed.pathSegments.lastOrNull()?.takeIf(String::isNotBlank)
            ?: "download_${System.currentTimeMillis()}.bin"
        require(fileName !in setOf(".", "..") && fileName.none { it == '/' || it == '\\' || it.isISOControl() }) {
            "下载文件名无效"
        }
        val dst = File(destDir.canonicalFile, fileName)
        require(!dst.exists()) { "同名文件已存在" }
        require(_tasks.value.none {
            it.destinationPath == dst.path && it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED)
        }) { "已有同名下载任务" }
        val task = DownloadTaskItem(
            id = UUID.randomUUID().toString(),
            title = fileName,
            url = url,
            destinationPath = dst.absolutePath,
            priority = priority,
            status = DownloadStatus.QUEUED,
            autoExtract = autoExtract,
            autoInstall = autoInstall,
            expectedSha256 = expectedSha256
        )
        upsertTask(task)
        startTask(task.id)
        return task
    }

    @Synchronized
    fun startTask(id: String) {
        val current = _tasks.value.firstOrNull { it.id == id } ?: return
        if (current.status !in setOf(DownloadStatus.QUEUED, DownloadStatus.PAUSED, DownloadStatus.FAILED)) return
        if (runningJobs.containsKey(id)) return
        val job = scope.launch(start = CoroutineStart.LAZY) { runDownloadLoop(current) }
        runningJobs[id] = job
        job.invokeOnCompletion { runningJobs.remove(id, job) }
        job.start()
    }

    @Synchronized
    fun pauseTask(id: String) {
        val job = runningJobs[id] ?: return
        val active = _tasks.value.firstOrNull { it.id == id } ?: return
        if (active.status != DownloadStatus.RUNNING) return
        updateTask(id) { it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L) }
        job.cancel()
    }

    @Synchronized
    fun cancelTask(id: String) {
        val item = _tasks.value.firstOrNull { it.id == id } ?: return
        if (item.status in setOf(DownloadStatus.COMPLETED, DownloadStatus.CANCELLED)) return
        updateTask(id) { it.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L) }
        val job = runningJobs[id]
        if (job == null) partialFile(item).delete()
        else {
            job.invokeOnCompletion { partialFile(item).delete() }
            job.cancel()
        }
    }

    private fun partialFile(item: DownloadTaskItem): File =
        File(File(item.destinationPath).parentFile, ".omniquest-${item.id}.part")

    private suspend fun runDownloadLoop(initial: DownloadTaskItem) {
        var attempt = 0
        val maxRetries = 2
        while (attempt <= maxRetries) {
            try {
                updateTask(initial.id) { it.copy(status = DownloadStatus.RUNNING, errorMessage = null, retryCount = attempt) }
                val file = File(initial.destinationPath)
                val partial = partialFile(initial)
                val existingBytes = if (partial.exists()) partial.length() else 0L

                val reqBuilder = Request.Builder().url(initial.url).header("Accept-Encoding", "identity")
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IllegalStateException("HTTP ${resp.code} ${resp.message}")
                    }
                    val body = resp.body ?: throw IllegalStateException("空响应体")
                    val append = resp.code == 206
                    val expectedTotal = if (append) {
                        val range = resp.header("Content-Range").orEmpty()
                        val match = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(range)
                            ?: error("下载服务器返回无效续传范围")
                        val (start, end, total) = match.destructured
                        check(start.toLong() == existingBytes && end.toLong() == total.toLong() - 1) {
                            "下载服务器返回不匹配的续传范围"
                        }
                        total.toLong()
                    } else body.contentLength()
                    val total = expectedTotal

                    RandomAccessFile(partial, "rw").use { raf ->
                        if (append) raf.seek(existingBytes) else raf.setLength(0L)
                        var downloaded = if (append) existingBytes else 0L
                        val buf = ByteArray(32 * 1024)
                        var windowBytes = 0L
                        var windowStart = System.currentTimeMillis()
                        val input = body.byteStream()
                        var read: Int
                        while (input.read(buf).also { read = it } != -1) {
                            currentCoroutineContext().ensureActive()
                            raf.write(buf, 0, read)
                            downloaded += read
                            windowBytes += read
                            val now = System.currentTimeMillis()
                            val elapsed = now - windowStart
                            if (speedLimitBytesPerSec > 0 && windowBytes > speedLimitBytesPerSec / 4) {
                                val targetMs = (windowBytes * 1000L) / speedLimitBytesPerSec
                                if (targetMs > elapsed) delay(targetMs - elapsed)
                            }
                            if (elapsed >= 500L) {
                                val speed = (windowBytes * 1000L) / elapsed.coerceAtLeast(1L)
                                updateTask(initial.id) {
                                    it.copy(downloadedBytes = downloaded, totalBytes = total, speedBytesPerSec = speed)
                                }
                                windowBytes = 0L
                                windowStart = now
                            }
                        }
                        check(total < 0 || downloaded == total) { "下载长度与响应不一致" }
                        updateTask(initial.id) {
                            it.copy(downloadedBytes = downloaded, totalBytes = if (total > 0) total else downloaded, speedBytesPerSec = 0L)
                        }
                    }
                }

                val expectedSha = initial.expectedSha256
                if (expectedSha != null && !sha256(partial).equals(expectedSha, ignoreCase = true)) {
                    partial.delete()
                    error("下载文件 SHA-256 不匹配")
                }
                currentCoroutineContext().ensureActive()
                synchronized(this) {
                    if (_tasks.value.firstOrNull { it.id == initial.id }?.status != DownloadStatus.RUNNING) return
                    Files.move(partial.toPath(), file.toPath())
                    updateTask(initial.id) { it.copy(status = DownloadStatus.COMPLETED, speedBytesPerSec = 0L) }
                }
                val finished = _tasks.value.firstOrNull { it.id == initial.id }
                if (finished != null) {
                    if (finished.autoExtract && file.extension.lowercase() in setOf("zip", "rar", "7z")) {
                        val outDir = File(file.parentFile, file.nameWithoutExtension)
                        runCatching { archiveService.extractArchive(file, outDir) }
                    }
                    if (finished.autoInstall && file.extension.lowercase() in setOf("apk", "apks", "xapk", "zip")) {
                        runCatching { installer.enqueueInstall(file.absolutePath) }
                    }
                }
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                attempt++
                if (attempt > maxRetries) {
                    updateTask(initial.id) {
                        it.copy(status = DownloadStatus.FAILED, speedBytesPerSec = 0L, errorMessage = e.message)
                    }
                        return
                }
                delay(1500L)
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            var count = input.read(buffer)
            while (count >= 0) {
                digest.update(buffer, 0, count)
                count = input.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Synchronized
    private fun upsertTask(task: DownloadTaskItem) {
        _tasks.value = listOf(task) + _tasks.value.filterNot { it.id == task.id }
        updates.trySend(task)
    }

    @Synchronized
    private fun updateTask(id: String, transform: (DownloadTaskItem) -> DownloadTaskItem) {
        var updated: DownloadTaskItem? = null
        _tasks.value = _tasks.value.map {
            if (it.id == id) {
                transform(it).also { u -> updated = u }
            } else it
        }
        updated?.let { updates.trySend(it) }
    }

    private suspend fun persist(t: DownloadTaskItem) {
        db.downloadRecordDao().upsert(
            DownloadRecordEntity(
                id = t.id,
                title = t.title,
                url = t.url,
                destinationPath = t.destinationPath,
                priority = t.priority,
                downloadedBytes = t.downloadedBytes,
                totalBytes = t.totalBytes,
                status = t.status.name,
                autoExtract = t.autoExtract,
                autoInstall = t.autoInstall,
                expectedSha256 = t.expectedSha256,
                errorMessage = t.errorMessage,
                createdAtMs = t.createdAtMs
            )
        )
    }
}
