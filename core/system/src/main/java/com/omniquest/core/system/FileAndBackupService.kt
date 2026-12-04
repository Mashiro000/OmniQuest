package com.omniquest.core.system

import android.content.Context
import android.os.Environment
import android.webkit.MimeTypeMap
import com.github.junrar.Junrar
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.omniquest.core.adb.QuestCommandGateway
import com.omniquest.core.database.BackupRecordEntity
import com.omniquest.core.database.OmniDatabase
import com.omniquest.core.model.BackupRecord
import com.omniquest.core.model.FileItem
import com.omniquest.core.model.InstalledAppInfo
import com.omniquest.core.model.NetworkStorageBookmark
import com.omniquest.core.model.NetworkStorageProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.net.ftp.FTPClient
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.omniquest.core.database.toModel
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ArchiveService {
    suspend fun extractArchive(archiveFile: File, destDir: File) = withContext(Dispatchers.IO) {
        destDir.mkdirs()
        when (archiveFile.extension.lowercase()) {
            "zip", "apks", "xapk" -> extractZip(archiveFile, destDir)
            "rar" -> Junrar.extract(archiveFile, destDir)
            "7z" -> extract7z(archiveFile, destDir)
            else -> throw IllegalArgumentException("不支持的压缩格式: ${archiveFile.extension}")
        }
    }

    suspend fun compressToZip(sources: List<File>, outputZip: File) = withContext(Dispatchers.IO) {
        outputZip.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
            for (src in sources) {
                addFileToZip(zos, src, src.name)
            }
        }
    }

    private fun addFileToZip(zos: ZipOutputStream, file: File, entryName: String) {
        if (file.isDirectory) {
            file.listFiles()?.forEach { child ->
                addFileToZip(zos, child, "$entryName/${child.name}")
            }
        } else {
            zos.putNextEntry(ZipEntry(entryName))
            FileInputStream(file).use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }

    private fun archiveOutput(destination: File, entryName: String): File {
        val root = destination.canonicalFile.toPath()
        val target = File(destination, entryName).canonicalFile
        require(entryName.isNotBlank() && !File(entryName).isAbsolute &&
            target.toPath() != root && target.toPath().startsWith(root)
        ) { "压缩包条目超出解压目录" }
        return target
    }

    private fun extractZip(zipFile: File, destDir: File) {
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = archiveOutput(destDir, entry.name)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    java.nio.file.Files.newOutputStream(outFile.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { zis.copyTo(it) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun extract7z(sevenZFile: File, destDir: File) {
        SevenZFile.builder().setFile(sevenZFile).get().use { sz ->
            var entry = sz.nextEntry
            while (entry != null) {
                val outFile = archiveOutput(destDir, entry.name)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    java.nio.file.Files.newOutputStream(outFile.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { fos ->
                        val buf = ByteArray(32 * 1024)
                        var n: Int
                        while (sz.read(buf).also { n = it } > 0) fos.write(buf, 0, n)
                    }
                }
                entry = sz.nextEntry
            }
        }
    }
}

class FileAndBackupService(
    private val context: Context,
    private val gateway: QuestCommandGateway,
    private val db: OmniDatabase,
    private val archiveService: ArchiveService,
    private val httpClient: OkHttpClient
) {
    suspend fun listDirectory(path: String, showHidden: Boolean = false): List<FileItem> = withContext(Dispatchers.IO) {
        val dir = File(path)
        val localFiles = dir.listFiles()
        if (localFiles != null) {
            return@withContext localFiles
                .filter { showHidden || !it.name.startsWith(".") }
                .map { f ->
                    FileItem(
                        name = f.name,
                        path = f.absolutePath,
                        isDirectory = f.isDirectory,
                        sizeBytes = if (f.isFile) f.length() else 0L,
                        lastModifiedMs = f.lastModified(),
                        isHidden = f.name.startsWith("."),
                        mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()).orEmpty()
                    )
                }
                .sortedWith(compareByDescending<FileItem> { it.isDirectory }.thenBy { it.name.lowercase() })
        }

        // Fallback to ADB for Android/data & Android/obb on Android 14
        if (gateway.isConnected) {
            val raw = gateway.runShell("ls -la '${path.replace("'", "")}'", "FILES").getOrDefault("")
            return@withContext raw.lineSequence()
                .drop(1)
                .mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"), limit = 8)
                    if (parts.size < 8) return@mapNotNull null
                    val name = parts[7]
                    if (name == "." || name == "..") return@mapNotNull null
                    if (!showHidden && name.startsWith(".")) return@mapNotNull null
                    val isDir = parts[0].startsWith("d")
                    val size = parts[4].toLongOrNull() ?: 0L
                    FileItem(
                        name = name,
                        path = "${path.trimEnd('/')}/$name",
                        isDirectory = isDir,
                        sizeBytes = size,
                        lastModifiedMs = System.currentTimeMillis(),
                        isHidden = name.startsWith("."),
                        viaAdb = true
                    )
                }
                .sortedWith(compareByDescending<FileItem> { it.isDirectory }.thenBy { it.name.lowercase() })
                .toList()
        }
        emptyList()
    }

    suspend fun findLargeFiles(rootPath: String, minBytes: Long = 50L * 1024 * 1024): List<FileItem> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<FileItem>()
            File(rootPath).walkTopDown().maxDepth(6).forEach { f ->
                if (f.isFile && f.length() >= minBytes) {
                    result += FileItem(f.name, f.absolutePath, false, f.length(), f.lastModified())
                }
            }
            result.sortedByDescending { it.sizeBytes }.take(50)
        }

    suspend fun findDuplicateFiles(rootPath: String): List<List<FileItem>> = withContext(Dispatchers.IO) {
        val bySize = mutableMapOf<Long, MutableList<File>>()
        File(rootPath).walkTopDown().maxDepth(5).forEach { f ->
            if (f.isFile && f.length() > 1024 * 64) {
                bySize.getOrPut(f.length()) { mutableListOf() }.add(f)
            }
        }
        val dupGroups = mutableListOf<List<FileItem>>()
        for ((_, candidates) in bySize) {
            if (candidates.size < 2) continue
            val byHash = candidates.mapNotNull { file ->
                runCatching { sha256(file) to file }.getOrNull()
            }.groupBy({ it.first }, { it.second })
            for ((_, same) in byHash) {
                if (same.size >= 2) {
                    dupGroups += same.map { FileItem(it.name, it.absolutePath, false, it.length(), it.lastModified()) }
                }
            }
        }
        dupGroups.take(30)
    }

    suspend fun testNetworkBookmark(bookmark: NetworkStorageBookmark): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            when (bookmark.protocol) {
                NetworkStorageProtocol.SMB -> {
                    SMBClient().use { client ->
                        client.connect(bookmark.host, bookmark.port).use { conn ->
                            val auth = AuthenticationContext(bookmark.username, bookmark.password.toCharArray(), "")
                            conn.authenticate(auth).use { session ->
                                val share = session.connectShare(bookmark.shareOrPath.trim('/')) as DiskShare
                                share.list("").map { it.fileName }.filter { it != "." && it != ".." }.take(50)
                            }
                        }
                    }
                }
                NetworkStorageProtocol.FTP -> {
                    val ftp = FTPClient()
                    ftp.connectTimeout = 5000
                    ftp.connect(bookmark.host, bookmark.port)
                    ftp.login(bookmark.username.ifBlank { "anonymous" }, bookmark.password)
                    ftp.enterLocalPassiveMode()
                    val names = ftp.listFiles(bookmark.shareOrPath.ifBlank { "/" }).map { it.name }.take(50)
                    runCatching { ftp.logout(); ftp.disconnect() }
                    names
                }
                NetworkStorageProtocol.WEBDAV -> {
                    val url = "http://${bookmark.host}:${bookmark.port}/${bookmark.shareOrPath.trimStart('/')}"
                    val reqBuilder = Request.Builder().url(url).method("PROPFIND", null).header("Depth", "1")
                    if (bookmark.username.isNotBlank()) {
                        reqBuilder.header("Authorization", Credentials.basic(bookmark.username, bookmark.password))
                    }
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        require(resp.isSuccessful || resp.code == 207) { "WebDAV HTTP ${resp.code}" }
                        val body = resp.body?.string().orEmpty()
                        Regex("""<[^>]*href[^>]*>([^<]+)</[^>]*href>""").findAll(body)
                            .map { it.groupValues[1] }.take(50).toList()
                    }
                }
            }
        }
    }

    suspend fun backupApp(app: InstalledAppInfo, includeObb: Boolean = true, compress: Boolean = true): Result<BackupRecord> =
        withContext(Dispatchers.IO) {
            runCatching {
                val id = UUID.randomUUID().toString()
                val baseDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "OmniQuest/Backups/${app.packageName}_${System.currentTimeMillis()}")
                baseDir.mkdirs()

                var backedUpApk = false
                val srcApk = File(app.sourceApkPath)
                if (srcApk.exists()) {
                    srcApk.copyTo(File(baseDir, "base.apk"))
                    val info = context.packageManager.getApplicationInfo(app.packageName, 0)
                    info.splitSourceDirs.orEmpty().forEachIndexed { index, splitPath ->
                        File(splitPath).copyTo(File(baseDir, "split_${index}.apk"))
                    }
                    backedUpApk = true
                }

                var backedUpObb = false
                if (includeObb) {
                    val obbDir = File(Environment.getExternalStorageDirectory(), "Android/obb/${app.packageName}")
                    if (obbDir.exists() && obbDir.listFiles()?.isNotEmpty() == true) {
                        backedUpObb = obbDir.copyRecursively(File(baseDir, "obb"))
                    } else if (gateway.isConnected) {
                        val obbTarget = File(baseDir, "obb").apply { mkdirs() }
                        val res = gateway.runShell("cp -r '/sdcard/Android/obb/${app.packageName}/.' '${obbTarget.absolutePath}/' 2>/dev/null && echo OK", "BACKUP")
                        if (res.getOrDefault("").contains("OK") && obbTarget.listFiles()?.isNotEmpty() == true) {
                            backedUpObb = true
                        }
                    }
                }

                // Export bound optimization profiles if any
                val profileDao = db.optimizationProfileDao()
                val profiles = (profileDao.findByPackage(app.packageName) +
                    listOfNotNull(app.boundProfileId?.let { profileDao.findById(it) })).distinctBy { it.id }
                val backedUpProfile = profiles.isNotEmpty()
                if (backedUpProfile) {
                    File(baseDir, "profiles.json").writeText(Json.encodeToString(profiles.map { it.toModel() }))
                }

                require(backedUpApk || backedUpObb || backedUpProfile) { "没有可读取的备份内容" }
                var finalPath = baseDir.absolutePath
                var finalSize = baseDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                if (compress) {
                    val zipOut = File(baseDir.parentFile, "${baseDir.name}.zip")
                    archiveService.compressToZip(baseDir.listFiles()?.toList().orEmpty(), zipOut)
                    baseDir.deleteRecursively()
                    finalPath = zipOut.absolutePath
                    finalSize = zipOut.length()
                }

                val sha = if (compress) sha256(File(finalPath)) else ""
                val record = BackupRecord(
                    id = id,
                    packageName = app.packageName,
                    appLabel = app.effectiveLabel,
                    versionName = app.versionName,
                    backupDirPath = finalPath,
                    totalSizeBytes = finalSize,
                    sha256 = sha,
                    backedUpApk = backedUpApk,
                    backedUpObb = backedUpObb,
                    backedUpExternalData = false,
                    backedUpProfile = backedUpProfile,
                    privateDataSandboxBlocked = true
                )
                db.backupRecordDao().upsert(
                    BackupRecordEntity(
                        id = record.id,
                        packageName = record.packageName,
                        appLabel = record.appLabel,
                        versionName = record.versionName,
                        backupDirPath = record.backupDirPath,
                        createdAtMs = record.createdAtMs,
                        totalSizeBytes = record.totalSizeBytes,
                        sha256 = record.sha256,
                        backedUpApk = record.backedUpApk,
                        backedUpObb = record.backedUpObb,
                        backedUpExternalData = record.backedUpExternalData,
                        backedUpProfile = record.backedUpProfile
                    )
                )
                record
            }
        }

    suspend fun verifiedBackupArchive(record: BackupRecord): File = withContext(Dispatchers.IO) {
        val file = File(record.backupDirPath).canonicalFile
        val root = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "OmniQuest/Backups").canonicalFile
        require(file.toPath().startsWith(root.toPath()) && file.isFile && file.extension.equals("zip", true)) {
            "找不到本地压缩备份"
        }
        require(record.backedUpApk && record.sha256.length == 64) { "此备份没有可校验的 APK 归档" }
        check(sha256(file).equals(record.sha256, ignoreCase = true)) { "备份校验失败，文件可能已经变化" }
        file
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            var bytesRead = input.read(buffer)
            while (bytesRead > 0) {
                digest.update(buffer, 0, bytesRead)
                bytesRead = input.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
