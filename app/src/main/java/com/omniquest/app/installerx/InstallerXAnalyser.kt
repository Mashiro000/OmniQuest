package com.omniquest.app.installerx

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.res.AssetManager
import org.xmlpull.v1.XmlPullParser
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

class InstallerXAnalyser(
    private val context: Context,
    private val store: InstallerXStore
) {
    private val pm: PackageManager = context.packageManager

    suspend fun analyzeUris(
        uris: List<Uri>,
        callerPackageName: String?,
        config: InstallerXConfig
    ): Result<AnalysisResult> = analyze(callerPackageName, config) { workDir ->
        uris.mapIndexed { index, uri -> materializeUri(uri, workDir, index) }
    }

    suspend fun analyzePaths(
        paths: List<String>,
        callerPackageName: String?,
        config: InstallerXConfig
    ): Result<AnalysisResult> = analyze(callerPackageName, config) { workDir ->
        paths.mapIndexed { index, path ->
            val file = File(path).canonicalFile
            require(file.isFile && file.canRead()) { "无法读取文件：$path" }
            snapshotFile(file, workDir, index)
        }
    }

    private suspend fun analyze(
        callerPackageName: String?,
        config: InstallerXConfig,
        materialize: (File) -> List<MaterializedSource>
    ): Result<AnalysisResult> = withContext(Dispatchers.IO) {
        val sessionId = UUID.randomUUID().toString()
        val workDir = File(context.cacheDir, "installerx_work/$sessionId")
        try {
            check(workDir.mkdirs()) { "无法创建安装缓存" }
            val sources = materialize(workDir)
            require(sources.isNotEmpty()) { "未提供任何安装包文件" }
            val loose = sources.filter { it.displayName.substringAfterLast('.').lowercase(Locale.ROOT) in setOf("apk", "dm") }
            val archives = sources - loose.toSet()
            val result = if (sources.size == 1 || archives.isEmpty()) {
                analyzeMaterialized(sessionId, sources, workDir, callerPackageName, config)
            } else {
                val groups = listOf(loose).filter { it.isNotEmpty() } + archives.map { listOf(it) }
                val results = groups.mapIndexed { index, group ->
                    val directory = File(workDir, index.toString()).apply { mkdir() }
                    analyzeMaterialized(sessionId, group, directory, callerPackageName, config)
                }
                val allPackages = results.flatMap { it.packages }
                val packages = allPackages.distinctBy { it.packageName }
                AnalysisResult(sessionId, InstallerXPackageFormat.BATCH_APK, packages,
                    "${sources.size} 个安装包文件", workDir.absolutePath, callerPackageName,
                    results.flatMap { it.warnings } + if (packages.size != allPackages.size)
                        listOf("重复包名仅保留首个安装包") else emptyList())
            }
            Result.success(result)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            workDir.deleteRecursively()
            throw cancelled
        } catch (failure: Exception) {
            workDir.deleteRecursively()
            Result.failure(failure)
        }
    }

    private data class MaterializedSource(
        val file: File,
        val displayName: String,
        val originalPath: String?
    )

    private fun snapshotFile(file: File, workDir: File, index: Int): MaterializedSource {
        val copy = File(workDir, "$index-${file.name}")
        file.copyTo(copy)
        return MaterializedSource(copy, file.name, file.absolutePath)
    }

    private fun materializeUri(uri: Uri, workDir: File, index: Int): MaterializedSource {
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val f = File(uri.path!!)
            if (f.exists() && f.canRead()) {
                return snapshotFile(f, workDir, index)
            }
        }
        val displayName = queryDisplayName(uri) ?: "package_$index.apk"
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
        val dest = File(workDir, "${index}_$safeName")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
        } ?: error("无法读取文件流：$displayName")

        return MaterializedSource(dest, displayName, null)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun analyzeMaterialized(
        sessionId: String,
        sources: List<MaterializedSource>,
        workDir: File,
        callerPackageName: String?,
        config: InstallerXConfig
    ): AnalysisResult {
        val prefs = store.preferences.value
        val warnings = mutableListOf<String>()

        // Check if multiple APK/DM files were passed together
        if (sources.size > 1) {
            val apkFiles = sources.filter { it.displayName.lowercase().endsWith(".apk") }
            val dmFiles = sources.filter { it.displayName.lowercase().endsWith(".dm") }
            if (apkFiles.isNotEmpty()) {
                val grouped = groupApksIntoPackages(
                    apkSources = apkFiles.map { ExtractedItem(it.file, it.displayName, it.originalPath) },
                    dmSources = dmFiles.map { ExtractedItem(it.file, it.displayName, it.originalPath) },
                    obbSources = emptyList(),
                    format = if (dmFiles.isNotEmpty() && apkFiles.size == 1) InstallerXPackageFormat.DM_BUNDLE else InstallerXPackageFormat.BATCH_APK,
                    prefs = prefs,
                    config = config
                )
                return AnalysisResult(
                    sessionId = sessionId,
                    format = if (grouped.size > 1) InstallerXPackageFormat.BATCH_APK else grouped.firstOrNull()?.format ?: InstallerXPackageFormat.APK,
                    packages = grouped,
                    sourceDisplayName = "${sources.size} 个安装包文件",
                    tempWorkDir = workDir.absolutePath,
                    callerPackageName = callerPackageName,
                    warnings = warnings
                )
            }
        }

        val primary = sources.first()
        val lower = primary.displayName.lowercase(Locale.ROOT)
        val detectedFormat = detectFormat(primary.file, lower)

        return when (detectedFormat) {
            InstallerXPackageFormat.APK -> {
                val pkg = analyzeSingleApk(
                    apkFile = primary.file,
                    displayName = primary.displayName,
                    originalPaths = listOfNotNull(primary.originalPath),
                    format = InstallerXPackageFormat.APK,
                    prefs = prefs
                )
                AnalysisResult(
                    sessionId = sessionId,
                    format = InstallerXPackageFormat.APK,
                    packages = listOf(pkg),
                    sourceDisplayName = primary.displayName,
                    tempWorkDir = workDir.absolutePath,
                    callerPackageName = callerPackageName,
                    warnings = warnings
                )
            }

            InstallerXPackageFormat.APKS,
            InstallerXPackageFormat.APKM,
            InstallerXPackageFormat.XAPK,
            InstallerXPackageFormat.ZIP_APKS -> {
                val extractDir = File(workDir, "extracted").apply { mkdirs() }
                val apks = mutableListOf<ExtractedItem>()
                val dms = mutableListOf<ExtractedItem>()
                val obbs = mutableListOf<ObbExtractedItem>()

                ZipFile(primary.file).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val name = entry.name
                        val lowerName = name.lowercase(Locale.ROOT)
                        when {
                            lowerName.endsWith(".apk") -> {
                                val outFile = safeExtractEntry(zip, entry, extractDir)
                                apks.add(ExtractedItem(outFile, name, primary.originalPath))
                            }
                            lowerName.endsWith(".dm") -> {
                                val outFile = safeExtractEntry(zip, entry, extractDir)
                                dms.add(ExtractedItem(outFile, name, primary.originalPath))
                            }
                            lowerName.endsWith(".obb") -> {
                                val outFile = safeExtractEntry(zip, entry, extractDir)
                                val relTarget = normalizeObbRelativePath(name)
                                obbs.add(ObbExtractedItem(outFile, name, relTarget))
                            }
                        }
                    }
                }

                require(apks.isNotEmpty()) { "压缩包内未找到任何 APK 文件：${primary.displayName}" }
                val grouped = groupApksIntoPackages(
                    apkSources = apks,
                    dmSources = dms,
                    obbSources = obbs,
                    format = detectedFormat,
                    prefs = prefs,
                    config = config
                )
                AnalysisResult(
                    sessionId = sessionId,
                    format = if (grouped.size > 1) InstallerXPackageFormat.BATCH_APK else detectedFormat,
                    packages = grouped,
                    sourceDisplayName = primary.displayName,
                    tempWorkDir = workDir.absolutePath,
                    callerPackageName = callerPackageName,
                    warnings = warnings
                )
            }

            else -> error("不支持的安装包格式：${primary.displayName}")
        }
    }

    private data class ExtractedItem(
        val file: File,
        val entryName: String,
        val originalSourcePath: String?
    )

    private data class ObbExtractedItem(
        val file: File,
        val entryName: String,
        val obbTargetRelativePath: String
    )

    private fun safeExtractEntry(zip: ZipFile, entry: java.util.zip.ZipEntry, extractDir: File): File {
        val cleanName = entry.name.replace('\\', '/').trimStart('/')
        val outFile = File(extractDir, cleanName).canonicalFile
        require(outFile.path.startsWith(extractDir.canonicalPath + File.separator)) { "非法压缩包路径：${entry.name}" }
        outFile.parentFile?.mkdirs()
        zip.getInputStream(entry).use { input ->
            FileOutputStream(outFile).use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
        }
        return outFile
    }

    private fun normalizeObbRelativePath(entryName: String): String {
        val norm = entryName.replace('\\', '/').trimStart('/')
        val idx = norm.indexOf("Android/obb/", ignoreCase = true)
        return if (idx >= 0) norm.substring(idx + "Android/obb/".length) else norm.substringAfterLast('/')
    }

    private fun detectFormat(file: File, lowerName: String): InstallerXPackageFormat {
        if (lowerName.endsWith(".apks")) return InstallerXPackageFormat.APKS
        if (lowerName.endsWith(".apkm")) return InstallerXPackageFormat.APKM
        if (lowerName.endsWith(".xapk")) return InstallerXPackageFormat.XAPK
        if (lowerName.endsWith(".apk")) return InstallerXPackageFormat.APK

        return runCatching {
            ZipFile(file).use { zip ->
                val names = zip.entries().asSequence().map { it.name.lowercase(Locale.ROOT) }.toList()
                when {
                    "androidmanifest.xml" in names && names.none { it.endsWith(".apk") } -> InstallerXPackageFormat.APK
                    "manifest.json" in names && names.any { it.endsWith(".apk") } -> InstallerXPackageFormat.XAPK
                    "info.json" in names && names.any { it.endsWith(".apk") } -> InstallerXPackageFormat.APKM
                    names.any { it.endsWith(".apk") } -> InstallerXPackageFormat.ZIP_APKS
                    else -> InstallerXPackageFormat.UNKNOWN
                }
            }
        }.getOrDefault(if (lowerName.endsWith(".zip")) InstallerXPackageFormat.ZIP_APKS else InstallerXPackageFormat.UNKNOWN)
    }

    private fun groupApksIntoPackages(
        apkSources: List<ExtractedItem>,
        dmSources: List<ExtractedItem>,
        obbSources: List<ObbExtractedItem>,
        format: InstallerXPackageFormat,
        prefs: InstallerXPreferences,
        config: InstallerXConfig
    ): List<AnalyzedPackage> {
        val parsed = apkSources.map { item -> item to readManifest(item.file) }
        val byPackage = parsed.groupBy { it.second.packageName }
        return byPackage.map { (pkgName, candidates) ->
            val base = candidates.filter { it.second.splitName == null }.maxByOrNull { it.second.versionCode }
                ?: error("缺少主 APK：$pkgName")
            val items = listOf(base) + candidates.filter {
                it.second.splitName != null && it.second.versionCode == base.second.versionCode
            }.distinctBy { it.second.splitName }
            val baseInfo = getArchivePackageInfo(base.first.file) ?: error("无法解析主 APK：$pkgName")
            val classifications = items.map { (_, manifest) -> classifySplit(manifest.splitName.orEmpty(), manifest.splitName == null) }
            val abi = Build.SUPPORTED_ABIS.firstOrNull { available -> classifications.any { it.abiTag == available } }
            val density = classifications.mapNotNull { it.densityTag }.filter { it in DENSITY_DPI }
                .minByOrNull { kotlin.math.abs(DENSITY_DPI.getValue(it) - context.resources.displayMetrics.densityDpi) }
            val splits = mutableListOf<SplitEntry>()

            items.forEachIndexed { idx, (item, _) ->
                val classification = classifications[idx]
                val optimal = isSplitOptimal(classification, abi, density)
                splits.add(
                    SplitEntry(
                        id = "${pkgName}_apk_$idx",
                        entryName = item.entryName,
                        displayName = item.entryName.substringAfterLast('/'),
                        kind = classification.kind,
                        sizeBytes = item.file.length(),
                        localFilePath = item.file.absolutePath,
                        abiTag = classification.abiTag,
                        densityTag = classification.densityTag,
                        langTag = classification.langTag,
                        isOptimal = optimal,
                        selected = config.splitChooseAll || optimal
                    )
                )
            }

            val matchingDm = dmSources.filter { dm ->
                items.any { (apk, _) ->
                    apk.entryName.substringAfterLast('/').substringBeforeLast('.') ==
                        dm.entryName.substringAfterLast('/').substringBeforeLast('.')
                }
            }
            matchingDm.forEachIndexed { idx, dm ->
                splits.add(
                    SplitEntry(
                        id = "${pkgName}_dm_$idx",
                        entryName = dm.entryName,
                        displayName = dm.entryName.substringAfterLast('/'),
                        kind = SplitKind.DM,
                        sizeBytes = dm.file.length(),
                        localFilePath = dm.file.absolutePath,
                        isOptimal = true,
                        selected = true
                    )
                )
            }

            // Attach matching .obb files
            obbSources.filter { obb ->
                val parts = obb.obbTargetRelativePath.split('/')
                val file = parts.last()
                parts.size <= 2 && (parts.size == 1 || parts.first() == pkgName) &&
                    file.matches(Regex("(main|patch)\\.[0-9]+\\.${Regex.escape(pkgName)}\\.obb"))
            }.forEachIndexed { idx, obb ->
                    val targetRel = "$pkgName/${obb.obbTargetRelativePath.substringAfterLast('/')}"
                    splits.add(
                        SplitEntry(
                            id = "${pkgName}_obb_$idx",
                            entryName = obb.entryName,
                            displayName = obb.entryName.substringAfterLast('/'),
                            kind = SplitKind.OBB,
                            sizeBytes = obb.file.length(),
                            localFilePath = obb.file.absolutePath,
                            isOptimal = true,
                            selected = true,
                            obbTargetRelativePath = targetRel
                        )
                    )
                }

            val abis = splits.mapNotNull { it.abiTag }.distinct().ifEmpty { extractAbisFromApk(base.first.file) }
            buildAnalyzedPackage(
                pkgInfo = baseInfo,
                baseApkFile = base.first.file,
                format = format,
                splits = splits,
                sourcePaths = (items.mapNotNull { it.first.originalSourcePath } + matchingDm.mapNotNull { it.originalSourcePath }).distinct(),
                declaredAbis = abis,
                prefs = prefs
            )
        }
    }

    private fun analyzeSingleApk(
        apkFile: File,
        displayName: String,
        originalPaths: List<String>,
        format: InstallerXPackageFormat,
        prefs: InstallerXPreferences
    ): AnalyzedPackage {
        val info = getArchivePackageInfo(apkFile) ?: error("无法解析 APK 文件：$displayName")
        val split = SplitEntry(
            id = "${info.packageName}_base",
            entryName = displayName,
            displayName = displayName,
            kind = SplitKind.BASE,
            sizeBytes = apkFile.length(),
            localFilePath = apkFile.absolutePath,
            isOptimal = true,
            selected = true
        )
        return buildAnalyzedPackage(
            pkgInfo = info,
            baseApkFile = apkFile,
            format = format,
            splits = listOf(split),
            sourcePaths = originalPaths,
            declaredAbis = extractAbisFromApk(apkFile),
            prefs = prefs
        )
    }

    private fun buildAnalyzedPackage(
        pkgInfo: PackageInfo,
        baseApkFile: File,
        format: InstallerXPackageFormat,
        splits: List<SplitEntry>,
        sourcePaths: List<String>,
        declaredAbis: List<String>,
        prefs: InstallerXPreferences
    ): AnalyzedPackage {
        val appInfo = pkgInfo.applicationInfo?.apply {
            sourceDir = baseApkFile.absolutePath
            publicSourceDir = baseApkFile.absolutePath
        }
        val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }
            ?.takeIf { it.isNotBlank() } ?: pkgInfo.packageName
        val iconBitmap: Bitmap? = appInfo?.let {
            runCatching { pm.getApplicationIcon(it).toBitmap(128, 128) }.getOrNull()
        }
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
        else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()

        val reqPerms = pkgInfo.requestedPermissions?.toList().orEmpty()
        val installed = queryInstalledSnapshot(pkgInfo.packageName, prefs.verifySignature)
        val newPerms = if (installed != null) reqPerms.filterNot { it in installed.requestedPermissions } else reqPerms

        val apkSig = if (prefs.verifySignature) extractSignatureSha256(pkgInfo) else null
        val sigStatus = when {
            !prefs.verifySignature -> SignatureMatchStatus.UNCHECKED
            apkSig == null -> SignatureMatchStatus.UNKNOWN_APK_SIG
            installed == null -> SignatureMatchStatus.NEW_INSTALL
            installed.signatureSha256 == null -> SignatureMatchStatus.UNKNOWN_APK_SIG
            installed.signatureSha256.equals(apkSig, ignoreCase = true) -> SignatureMatchStatus.MATCH
            else -> SignatureMatchStatus.MISMATCH
        }

        val sharedUid = pkgInfo.sharedUserId?.takeIf { it.isNotBlank() }
        val pkgBlacklisted = pkgInfo.packageName in prefs.packageBlacklist
        val uidBlacklisted = sharedUid != null && sharedUid in prefs.sharedUidBlacklist
        val blacklistReason = when {
            pkgBlacklisted -> "包名 ${pkgInfo.packageName} 在黑名单中"
            uidBlacklisted -> "SharedUID $sharedUid 在黑名单中"
            else -> null
        }

        return AnalyzedPackage(
            packageName = pkgInfo.packageName,
            label = label,
            versionName = pkgInfo.versionName.orEmpty().ifBlank { "1.0" },
            versionCode = versionCode,
            minSdk = appInfo?.minSdkVersion ?: 0,
            targetSdk = appInfo?.targetSdkVersion ?: 0,
            sharedUserId = sharedUid,
            format = format,
            totalSizeBytes = splits.sumOf { it.sizeBytes },
            sourcePaths = sourcePaths,
            iconBitmap = iconBitmap,
            declaredAbis = declaredAbis,
            requestedPermissions = reqPerms,
            newPermissions = newPerms,
            splits = splits,
            apkSignatureSha256 = apkSig,
            installedSnapshot = installed,
            signatureStatus = sigStatus,
            isBlacklisted = pkgBlacklisted || uidBlacklisted,
            blacklistReason = blacklistReason
        )
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(apkFile: File): PackageInfo? {
        val flags = PackageManager.GET_PERMISSIONS or
            PackageManager.GET_META_DATA or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun queryInstalledSnapshot(packageName: String, includeSig: Boolean): InstalledVersionSnapshot? {
        val flags = PackageManager.GET_PERMISSIONS or
            (if (!includeSig) 0 else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(packageName, flags)
            }
        }.getOrNull() ?: return null

        val appInfo = info.applicationInfo
        val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() } ?: packageName
        val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        val granted = info.requestedPermissions?.mapIndexedNotNull { idx, perm ->
            val f = info.requestedPermissionsFlags?.getOrNull(idx) ?: 0
            if ((f and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0) perm else null
        }?.toSet().orEmpty()

        return InstalledVersionSnapshot(
            packageName = packageName,
            label = label,
            versionName = info.versionName.orEmpty(),
            versionCode = vCode,
            minSdk = appInfo?.minSdkVersion ?: 0,
            targetSdk = appInfo?.targetSdkVersion ?: 0,
            signatureSha256 = if (includeSig) extractSignatureSha256(info) else null,
            grantedPermissions = granted,
            requestedPermissions = info.requestedPermissions.orEmpty().toSet()
        )
    }

    @Suppress("DEPRECATION")
    private fun extractSignatureSha256(info: PackageInfo): String? {
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let { si ->
                if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        val first = sigs?.firstOrNull() ?: return null
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256").digest(first.toByteArray())
            digest.joinToString(":") { "%02X".format(it) }
        }.getOrNull()
    }

    private fun extractAbisFromApk(apkFile: File): List<String> = runCatching {
        ZipFile(apkFile).use { zip ->
            zip.entries().asSequence()
                .map { it.name }
                .filter { it.startsWith("lib/") && it.endsWith(".so") }
                .mapNotNull { it.split('/').getOrNull(1) }
                .distinct()
                .toList()
        }
    }.getOrDefault(emptyList())

    private data class ApkManifest(val packageName: String, val splitName: String?, val versionCode: Long)

    private fun readManifest(apk: File): ApkManifest {
        return try {
            val constructor = AssetManager::class.java.getDeclaredConstructor().apply { isAccessible = true }
            constructor.newInstance().use { assets ->
                val addAssetPath = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
                val cookie = addAssetPath.invoke(assets, apk.absolutePath) as Int
                require(cookie != 0) { "无法打开 APK 资源" }
                assets.openXmlResourceParser(cookie, "AndroidManifest.xml").use { parser ->
                    while (parser.eventType != XmlPullParser.START_TAG && parser.eventType != XmlPullParser.END_DOCUMENT) {
                        parser.next()
                    }
                    require(parser.name == "manifest") { "缺少 APK 清单" }
                    val pkg = requireNotNull(parser.getAttributeValue(null, "package"))
                    val split = parser.getAttributeValue(null, "split")?.takeIf { it.isNotBlank() }
                    val android = "http://schemas.android.com/apk/res/android"
                    val low = parser.getAttributeIntValue(android, "versionCode", 0).toLong() and 0xffffffffL
                    val high = parser.getAttributeIntValue(android, "versionCodeMajor", 0).toLong()
                    ApkManifest(pkg, split, (high shl 32) or low)
                }
            }
        } catch (failure: Exception) {
            throw IllegalArgumentException("无法读取 APK 分包清单：${apk.name}", failure)
        }
    }

    private data class SplitClassification(
        val kind: SplitKind,
        val abiTag: String? = null,
        val densityTag: String? = null,
        val langTag: String? = null
    )

    private fun classifySplit(entryName: String, isBase: Boolean): SplitClassification {
        if (isBase) return SplitClassification(SplitKind.BASE)
        val name = entryName.substringAfterLast('/').lowercase(Locale.ROOT).removeSuffix(".apk")
        val abiMatch = KNOWN_ABIS.firstOrNull { abi ->
            name.contains(abi.replace('-', '_')) || name.contains(abi)
        }
        if (abiMatch != null) return SplitClassification(SplitKind.ABI, abiTag = abiMatch)

        val dpiMatch = KNOWN_DENSITIES.firstOrNull { name.endsWith(".$it") || name.contains("_$it") || name == it }
        if (dpiMatch != null) return SplitClassification(SplitKind.DENSITY, densityTag = dpiMatch)

        val token = name.substringAfterLast('.').substringAfterLast('_')
        if (token.length in 2..3 && token.all { it in 'a'..'z' }) {
            return SplitClassification(SplitKind.LANGUAGE, langTag = token)
        }
        if (name.contains("feature") || name.contains("dynamic")) {
            return SplitClassification(SplitKind.FEATURE)
        }
        return SplitClassification(SplitKind.OTHER)
    }

    private fun isSplitOptimal(c: SplitClassification, abi: String?, density: String?): Boolean = when (c.kind) {
        SplitKind.BASE, SplitKind.DM, SplitKind.OBB, SplitKind.FEATURE, SplitKind.OTHER -> true
        SplitKind.ABI -> c.abiTag == abi
        SplitKind.DENSITY -> c.densityTag == density || c.densityTag in setOf("nodpi", "anydpi")
        SplitKind.LANGUAGE -> c.langTag in setOf(Locale.getDefault().language.lowercase(Locale.ROOT), "en", "zh")
    }

    fun cleanupWorkDir(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching { File(path).deleteRecursively() }
    }

    companion object {
        private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86")
        private val DENSITY_DPI = mapOf("ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240,
            "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640)
        private val KNOWN_DENSITIES = DENSITY_DPI.keys + setOf("nodpi", "anydpi")
    }
}
