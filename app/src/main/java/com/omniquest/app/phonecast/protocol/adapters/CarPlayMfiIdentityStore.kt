package com.omniquest.app.phonecast.protocol.adapters

import android.content.Context
import android.net.Uri
import android.util.Log
import com.shilapi.xcertplay.mfi.LocalMfiAuthenticationClient
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 管理 CarPlay 本地离线 MFi 身份凭证（noBackupFilesDir/offline-mfi/{identity.pk8, certificate.p7b}）。
 *
 * 上游 DiPlay 开源仓库不包含任何私有 Apple MFi 密钥；用户可通过本工具：
 * 1) 在 Quest 上直接选择 DiPlay 官方独立 APK 或 ZIP 压缩包自动提取；
 * 2) 分别导入 identity.pk8 与 certificate.p7b；
 * 3) 或在本地构建时通过 assets/offline-mfi/ 注入。
 */
object CarPlayMfiIdentityStore {
    private const val TAG = "CarPlayMfiIdentityStore"
    const val KEY_FILE = "identity.pk8"
    const val CERT_FILE = "certificate.p7b"

    data class IdentityStatus(
        val ready: Boolean,
        val hasKey: Boolean,
        val hasCert: Boolean,
        val summary: String
    )

    fun directory(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, LocalMfiAuthenticationClient.DIRECTORY)

    private fun stagingDirectory(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, "offline-mfi-pending")

    fun inspect(context: Context): IdentityStatus {
        val dir = directory(context)
        val pending = stagingDirectory(context)
        val keyFile = File(dir, KEY_FILE)
        val certFile = File(dir, CERT_FILE)
        if (keyFile.isFile && certFile.isFile) {
            return runCatching {
                LocalMfiAuthenticationClient.load(dir)
                IdentityStatus(
                    ready = true,
                    hasKey = true,
                    hasCert = true,
                    summary = "本地离线 MFi 凭证已就绪（identity.pk8 + certificate.p7b 校验通过）"
                )
            }.getOrElse { err ->
                IdentityStatus(
                    ready = false,
                    hasKey = true,
                    hasCert = true,
                    summary = "本地 MFi 凭证校验失败：${err.message ?: "密钥与证书不匹配"}"
                )
            }
        }
        val pendingKey = File(pending, KEY_FILE).isFile
        val pendingCert = File(pending, CERT_FILE).isFile
        return when {
            pendingKey && !pendingCert -> IdentityStatus(
                ready = false,
                hasKey = true,
                hasCert = false,
                summary = "已导入 identity.pk8，还缺少 certificate.p7b"
            )
            !pendingKey && pendingCert -> IdentityStatus(
                ready = false,
                hasKey = false,
                hasCert = true,
                summary = "已导入 certificate.p7b，还缺少 identity.pk8"
            )
            else -> IdentityStatus(
                ready = false,
                hasKey = false,
                hasCert = false,
                summary = "未导入本地 MFi 凭证（请导入 DiPlay APK/ZIP 或分别导入 .pk8 与 .p7b）"
            )
        }
    }

    fun isReady(context: Context): Boolean = inspect(context).ready

    /**
     * 若 APK 自身 assets/offline-mfi/ 已在本地构建时注入，则自动解包到 noBackupFilesDir/offline-mfi。
     */
    fun ensureFromAssetsIfPresent(context: Context): Boolean {
        if (isReady(context)) return true
        val appCtx = context.applicationContext
        return runCatching {
            val keyBytes = appCtx.assets.open("offline-mfi/$KEY_FILE").use { it.readBytes() }
            val certBytes = appCtx.assets.open("offline-mfi/$CERT_FILE").use { it.readBytes() }
            installValidated(appCtx, keyBytes, certBytes)
            Log.i(TAG, "Installed offline MFi identity from bundled assets")
            true
        }.getOrElse { false }
    }

    /**
     * 从 DiPlay APK 或 ZIP 压缩包中自动提取 identity.pk8 和 certificate.p7b 并校验安装。
     */
    fun importFromArchiveUri(context: Context, uri: Uri): Result<String> = runCatching {
        val appCtx = context.applicationContext
        var keyBytes: ByteArray? = null
        var certBytes: ByteArray? = null

        appCtx.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val lower = entry.name.lowercase()
                    if (!entry.isDirectory) {
                        when {
                            lower.endsWith("/$KEY_FILE") || lower == KEY_FILE -> keyBytes = zis.readBytes()
                            lower.endsWith("/$CERT_FILE") || lower == CERT_FILE -> certBytes = zis.readBytes()
                        }
                    }
                    zis.closeEntry()
                    if (keyBytes != null && certBytes != null) break
                }
            }
        } ?: error("无法读取所选文件")

        val key = keyBytes ?: error("压缩包/APK 中未找到 $KEY_FILE（请确认选择的是 DiPlay 独立发行版 APK 或包含离线凭证的 ZIP）")
        val cert = certBytes ?: error("压缩包/APK 中未找到 $CERT_FILE")
        installValidated(appCtx, key, cert)
        "导入成功！CarPlay 本地 MFi 凭证校验通过"
    }

    /**
     * 导入单个 identity.pk8 或 certificate.p7b 文件；两个都齐全后自动校验并生效。
     */
    fun importSingleFileUri(context: Context, uri: Uri, targetName: String): Result<String> = runCatching {
        require(targetName == KEY_FILE || targetName == CERT_FILE) { "不支持的文件名：$targetName" }
        val appCtx = context.applicationContext
        val bytes = appCtx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("无法读取所选文件")
        require(bytes.isNotEmpty() && bytes.size <= 16 * 1024) { "文件大小异常（${bytes.size} 字节）" }

        val pending = stagingDirectory(appCtx)
        if (!pending.exists()) pending.mkdirs()
        File(pending, targetName).writeBytes(bytes)

        val keyFile = File(pending, KEY_FILE)
        val certFile = File(pending, CERT_FILE)
        if (keyFile.isFile && certFile.isFile) {
            installValidated(appCtx, keyFile.readBytes(), certFile.readBytes())
            pending.deleteRecursively()
            "两个凭证文件均已就绪并校验通过！"
        } else {
            val missing = if (!keyFile.isFile) KEY_FILE else CERT_FILE
            "已导入 $targetName，请继续导入 $missing"
        }
    }

    fun clear(context: Context) {
        directory(context).deleteRecursively()
        stagingDirectory(context).deleteRecursively()
    }

    private fun installValidated(context: Context, keyBytes: ByteArray, certBytes: ByteArray) {
        val staging = File(context.noBackupFilesDir, "offline-mfi-staging")
        staging.deleteRecursively()
        check(staging.mkdirs()) { "无法创建临时校验目录" }
        staging.setReadable(false, false); staging.setReadable(true, true)
        staging.setExecutable(false, false); staging.setExecutable(true, true)
        try {
            val keyFile = File(staging, KEY_FILE)
            keyFile.writeBytes(keyBytes)
            keyFile.setReadable(false, false); keyFile.setReadable(true, true)
            keyFile.setWritable(false, false); keyFile.setWritable(true, true)

            val certFile = File(staging, CERT_FILE)
            certFile.writeBytes(certBytes)
            certFile.setReadable(false, false); certFile.setReadable(true, true)
            certFile.setWritable(false, false); certFile.setWritable(true, true)

            // 严格使用 DiPlay 原生 LocalMfiAuthenticationClient 进行 P-256 签名自检
            LocalMfiAuthenticationClient.load(staging)

            val target = directory(context)
            target.deleteRecursively()
            check(staging.renameTo(target)) { "无法写入应用私有凭证目录" }
            LocalMfiAuthenticationClient.load(target)
        } finally {
            staging.deleteRecursively()
        }
    }
}
